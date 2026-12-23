using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace Cirrova;

/// <summary>Un fichier signalé « en cours d'utilisation » par un PC.</summary>
public sealed record Verrou(string Fichier, string PC, string Utilisateur, DateTime Depuis, DateTime Expire, string Cle)
{
    public bool Valide => Expire > DateTime.UtcNow;
}

/// <summary>Fiche d'un PC dans un bucket : tous les fichiers qu'il utilise en ce moment.</summary>
public sealed record FicheVerrous(string PC, string Utilisateur, string Cle, DateTime MisAJour, DateTime Expire, List<FicheVerrous.Ligne> Fichiers)
{
    public sealed record Ligne(string Fichier, DateTime Depuis);
}

/// <summary>
/// Verrou entre PC. Quand un fichier est ouvert dans Office/LibreOffice ou modifié sur ce PC, l'appli
/// l'inscrit dans la fiche de ce PC (.cirrova/verrous/NOM-DU-PC.json du bucket), renouvelée toutes les 2 minutes.
/// Les autres PC lisent ces fiches (au plus toutes les 30 secondes) : cadenas dans l'Explorateur, et fichier en lecture
/// seule. Le blocage est fait par le rclone de Cirrova, qui lit la liste écrite par EcrireBlocages.
/// Une fiche non renouvelée (PC éteint, plantage) expire après 10 minutes.
/// Limite : deux PC qui ouvrent le même fichier presque en même temps passent tous les deux avant de se voir.
/// Le premier garde alors la main, et l'autre reçoit une alerte.
/// </summary>
public sealed class GestionVerrous
{
    private static readonly TimeSpan Duree = TimeSpan.FromMinutes(10);
    private static readonly TimeSpan Renouvellement = TimeSpan.FromMinutes(2);
    private const int MaxFichiers = 500;

    private readonly Connexion _c;
    private readonly SuiviCache _suivi;
    private readonly Dictionary<string, DateTime> _depuis = new(StringComparer.Ordinal);       // fichier → début d'utilisation
    private readonly Dictionary<string, (string Signature, DateTime Quand)> _publie = new(StringComparer.Ordinal); // bucket → dernière fiche envoyée
    private readonly HashSet<string> _alertes = new(StringComparer.Ordinal);
    private DateTime _derniereLecture = DateTime.MinValue;
    private int _enCours;

    public GestionVerrous(Connexion c, SuiviCache suivi) => (_c, _suivi) = (c, suivi);

    /// <summary>Fichiers utilisés par d'autres PC (verrous valides).</summary>
    public IReadOnlyList<Verrou> Autres { get; private set; } = Array.Empty<Verrou>();
    /// <summary>Fichiers que ce PC signale aux autres.</summary>
    public IReadOnlyCollection<string> Miens => _depuis.Keys.ToList();
    public string? DerniereErreur { get; private set; }

    /// <summary>Message à afficher en bulle (conflit possible).</summary>
    public event Action<string>? Alerte;

    private string DossierLocal => Config.Sous(Path.Combine("verrous", _c.Id));
    private static string Distant(string bucket) => $"cnx:{bucket}/{Montage.DossierInterne}/verrous";
    private static string NomFiche => Partage.NomSur(Environment.MachineName) + ".json";

    /// <summary>Un passage : met à jour la fiche de ce PC si besoin, puis relit celles des autres.</summary>
    public async Task TourAsync(bool verrouActif)
    {
        if (Interlocked.Exchange(ref _enCours, 1) == 1) return;
        try
        {
            var utilises = verrouActif ? _suivi.EnUtilisation.Take(MaxFichiers).ToHashSet(StringComparer.Ordinal) : new();
            var maintenant = DateTime.UtcNow;
            var nouveaux = utilises.Where(f => !_depuis.ContainsKey(f)).ToList();
            foreach (var f in nouveaux) _depuis[f] = maintenant;
            foreach (var f in _depuis.Keys.Where(f => !utilises.Contains(f)).ToList()) _depuis.Remove(f);

            await PublierAsync(maintenant);

            foreach (var f in nouveaux)
                if (Autres.FirstOrDefault(v => v.Fichier == f) is { } autre) Prevenir(autre);

            if (!verrouActif) { Autres = Array.Empty<Verrou>(); EcrireBlocages(); return; }
            EcrireBlocages();   // un fichier que ce PC vient d'ouvrir ou de fermer peut changer la liste
            var periode = TimeSpan.FromSeconds(Math.Max(_c.RafraichissementSecondes, 30));
            if (maintenant - _derniereLecture < periode) return;
            _derniereLecture = maintenant;
            await LireAutresAsync();
            EcrireBlocages();
            foreach (var v in Autres.Where(v => utilises.Contains(v.Fichier))) Prevenir(v);
        }
        catch (Exception e) { DerniereErreur = e.Message; }
        finally { Interlocked.Exchange(ref _enCours, 0); }
    }

    /// <summary>Envoie (ou retire) la fiche de ce PC dans chaque bucket, seulement si elle a changé ou doit être renouvelée.</summary>
    private async Task PublierAsync(DateTime maintenant)
    {
        // Chaque fichier est signalé dans son propre bucket (début du chemin), quel que soit le mode du lecteur.
        var utilises = _depuis.Keys.Select(f => f[..Math.Max(f.IndexOf('/'), 0)]).Where(b => b != "").ToHashSet(StringComparer.Ordinal);
        Partage.Utiliser(_c, utilises);
        foreach (var b in utilises.Union(_publie.Keys).ToList())
        {
            var lignes = _depuis.Where(kv => kv.Key.StartsWith(b + "/", StringComparison.Ordinal))
                .OrderBy(kv => kv.Key, StringComparer.Ordinal)
                .Select(kv => new FicheVerrous.Ligne(kv.Key, kv.Value)).ToList();
            var signature = string.Join("\n", lignes.Select(l => l.Fichier));
            var deja = _publie.TryGetValue(b, out var p);
            if (lignes.Count == 0)
            {
                if (!deja) continue;
                var (code, _) = await Rclone.ExecuterAsync(_c, "deletefile", $"{Distant(b)}/{NomFiche}", "--retries", "1");
                _publie.Remove(b);
                continue;
            }
            if (deja && p.Signature == signature && maintenant - p.Quand < Renouvellement) continue;

            var fiche = new FicheVerrous(Environment.MachineName, Environment.UserName, Presence.SuffixeCle(_c), maintenant, maintenant + Duree, lignes);
            var temp = Path.Combine(Path.GetTempPath(), $"Cirrova-verrous-{_c.Id}-{Partage.NomSur(b)}.json");
            await File.WriteAllTextAsync(temp, JsonSerializer.Serialize(fiche));
            try
            {
                var destination = $"{Distant(b)}/{NomFiche}";
                var (code, err) = await Rclone.EcrireAsync(_c, destination, "copyto", temp, destination, "--retries", "1", "--low-level-retries", "2");
                DerniereErreur = code == 0 ? null : err;
                if (code == 0) _publie[b] = (signature, maintenant);
            }
            finally { try { File.Delete(temp); } catch { } }
        }
    }

    /// <summary>Liste des fichiers en lecture seule sur ce PC, lue en continu par le rclone de Cirrova.</summary>
    public static string FichierBlocages(Connexion c) => Path.Combine(Config.Sous("verrous"), $"{c.Id}.txt");

    private string _blocages = "";

    /// <summary>Vrai si ce PC utilisait le fichier avant l'autre : c'est alors l'autre qui est bloqué.</summary>
    private bool Prioritaire(Verrou v) => _depuis.TryGetValue(v.Fichier, out var moi)
        && (moi < v.Depuis || (moi == v.Depuis && string.CompareOrdinal(Environment.MachineName, v.PC) < 0));

    /// <summary>Une ligne par fichier : expiration (secondes Unix), tabulation, chemin dans le lecteur.</summary>
    private void EcrireBlocages()
    {
        var texte = string.Concat(Autres.Where(v => v.Valide && !Prioritaire(v))
            .Select(v => (v.Expire, Chemin: _c.RelatifLecteur(v.Fichier)?.Replace('\\', '/')))
            .Where(x => x.Chemin != null)
            .Select(x => $"{new DateTimeOffset(x.Expire, TimeSpan.Zero).ToUnixTimeSeconds()}\t{x.Chemin}\n"));
        if (texte == _blocages) return;
        var f = FichierBlocages(_c);
        File.WriteAllText(f + ".nouveau", texte);
        File.Move(f + ".nouveau", f, overwrite: true);   // rclone ne voit jamais une liste à moitié écrite
        _blocages = texte;
    }

    private void Prevenir(Verrou v)
    {
        var cle = $"{v.Fichier}|{v.PC}|{v.Depuis:O}";
        if (!_alertes.Add(cle)) return;
        var nom = v.Fichier[(v.Fichier.LastIndexOf('/') + 1)..];
        Alerte?.Invoke($"« {nom} » est aussi utilisé sur {v.PC} (depuis {v.Depuis.ToLocalTime():HH:mm}).\n" +
            (Prioritaire(v) ? "Ce PC l'a ouvert en premier : il est en lecture seule sur l'autre."
                : "L'autre PC l'a ouvert en premier : il est en lecture seule ici. Enregistre tes changements sous un autre nom."));
    }

    /// <summary>Recopie les fiches des PC (seules celles qui ont changé sont téléchargées) et les lit.</summary>
    private async Task LireAutresAsync()
    {
        var liste = new List<Verrou>();
        foreach (var b in await Partage.BucketsAsync(_c))
        {
            var local = Path.Combine(DossierLocal, Partage.NomSur(b));
            Directory.CreateDirectory(local);
            var (code, err) = await Rclone.ExecuterAsync(_c, "sync", Distant(b), local, "--include", "*.json", "--retries", "1");
            // Aucun verrou dans ce bucket : on oublie les anciens. Autre échec (réseau) : ceux déjà lus restent
            // valables jusqu'à leur expiration, pour ne pas perdre un verrou à la moindre coupure.
            if (code != 0 && err.Contains("not found", StringComparison.OrdinalIgnoreCase))
                foreach (var f in Directory.GetFiles(local)) try { File.Delete(f); } catch { }
            else if (code != 0) DerniereErreur = err;
            foreach (var f in Directory.GetFiles(local, "*.json"))
            {
                try
                {
                    var fiche = JsonSerializer.Deserialize<FicheVerrous>(await File.ReadAllTextAsync(f));
                    if (fiche == null || fiche.Expire <= DateTime.UtcNow ||
                        string.Equals(fiche.PC, Environment.MachineName, StringComparison.OrdinalIgnoreCase)) continue;
                    liste.AddRange(fiche.Fichiers.Select(l => new Verrou(l.Fichier, fiche.PC, fiche.Utilisateur, l.Depuis, fiche.Expire, fiche.Cle)));
                }
                catch (Exception e) when (e is IOException or JsonException) { }
            }
        }
        Autres = liste.OrderBy(v => v.Fichier).ToList();
    }

    /// <summary>Retire la fiche de ce PC (démontage, arrêt de l'appli).</summary>
    public async Task ToutRetirerAsync()
    {
        _depuis.Clear();
        try { await PublierAsync(DateTime.UtcNow); } catch { }
    }
}

/// <summary>
/// Fiche de chaque PC dans le cloud (.cirrova/pc/NOM.json) : version de l'appli, fin de la clé utilisée,
/// dernière activité. Sert à la fenêtre d'état (quels PC, quelle version, quelle clé). Ne bloque jamais rien,
/// que tous les PC aient la même clé ou une clé chacun.
/// </summary>
public static class Presence
{
    public sealed record FichePc(string PC, string Utilisateur, string Version, string Cle, DateTime Vu);

    public static string VersionAppli =>
        typeof(Presence).Assembly.GetName().Version is { } v ? $"{v.Major}.{v.Minor}.{v.Build}" : "?";

    /// <summary>Les 4 derniers caractères de la clé d'accès (jamais la clé secrète) : suffisant pour la reconnaître.</summary>
    public static string SuffixeCle(Connexion c)
    {
        if (!c.EstS3) return "—";
        var cle = Identifiants.Lire(c.Cible)?.CleAcces ?? "";
        return cle.Length >= 4 ? "…" + cle[^4..] : "?";
    }

    private static string Distant(string bucket) => $"cnx:{bucket}/{Montage.DossierInterne}/pc";

    private static readonly System.Collections.Concurrent.ConcurrentDictionary<string, string?> _erreurs = new();

    /// <summary>Pourquoi ce PC n'a pas pu se signaler aux autres (null si tout va bien).</summary>
    public static string? DerniereErreur(Connexion c) => _erreurs.GetValueOrDefault(c.Id);

    /// <summary>Signale ce PC dans chaque bucket partagé de ce lecteur.</summary>
    public static async Task PublierAsync(Connexion c)
    {
        var fiche = new FichePc(Environment.MachineName, Environment.UserName, VersionAppli, SuffixeCle(c), DateTime.UtcNow);
        var temp = Path.Combine(Path.GetTempPath(), $"Cirrova-pc-{c.Id}-{Guid.NewGuid():N}.json");
        await File.WriteAllTextAsync(temp, JsonSerializer.Serialize(fiche));
        try
        {
            var buckets = await Partage.BucketsAsync(c);
            var erreur = buckets.Count == 0 ? Partage.Erreur(c) : null;
            foreach (var b in buckets)
            {
                var destination = $"{Distant(b)}/{Environment.MachineName}.json";
                var (code, err) = await Rclone.EcrireAsync(c, destination, "copyto", temp, destination, "--retries", "1");
                if (code != 0) erreur = Journal.DerniereLigne(err, code);
            }
            _erreurs[c.Id] = erreur;
        }
        catch (Exception e) { _erreurs[c.Id] = e.Message; throw; }
        finally { try { File.Delete(temp); } catch { } }
    }

    /// <summary>PC vus dans les buckets de ce lecteur (la fiche la plus récente de chacun), et l'erreur de lecture s'il y en a une.</summary>
    public static async Task<(List<FichePc> Pc, string? Erreur)> LireAsync(Connexion c)
    {
        var fiches = new List<FichePc>();
        var buckets = await Partage.BucketsAsync(c);
        var erreur = buckets.Count == 0 ? Partage.Erreur(c) : null;
        foreach (var b in buckets)
        {
            var local = Config.Sous(Path.Combine("pc", c.Id, Partage.NomSur(b)));
            var (code, err) = await Rclone.ExecuterAsync(c, "sync", Distant(b), local, "--include", "*.json", "--retries", "1");
            if (code != 0 && !err.Contains("not found", StringComparison.OrdinalIgnoreCase)) erreur = Journal.DerniereLigne(err, code);
            foreach (var f in Directory.GetFiles(local, "*.json"))
            {
                try { if (JsonSerializer.Deserialize<FichePc>(await File.ReadAllTextAsync(f)) is { } p) fiches.Add(p); }
                catch (Exception e) when (e is IOException or JsonException) { }
            }
        }
        return (fiches.GroupBy(p => p.PC, StringComparer.OrdinalIgnoreCase).Select(g => g.MaxBy(p => p.Vu)!)
            .OrderBy(p => p.PC, StringComparer.OrdinalIgnoreCase).ToList(), erreur);
    }
}
