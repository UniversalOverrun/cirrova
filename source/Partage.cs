using System.Collections.Concurrent;

namespace Cirrova;

/// <summary>
/// Buckets par lesquels un lecteur échange avec les autres PC : liste des PC, historique et verrous, dans le dossier
/// interne .cirrova de chaque bucket. Deux PC se retrouvent dès qu'ils ont un bucket en commun, même si l'un montre
/// ce seul bucket et l'autre « (tous les buckets) ». Pour ne pas créer de dossier .cirrova partout, un lecteur à
/// plusieurs buckets se limite à ceux qui en ont déjà un et à ceux où ce PC a travaillé.
/// </summary>
public static class Partage
{
    private static readonly TimeSpan Validite = TimeSpan.FromMinutes(5);
    private static readonly TimeSpan ApresEchec = TimeSpan.FromSeconds(30);

    private sealed class Etat
    {
        public readonly SemaphoreSlim Tour = new(1, 1);
        public List<string> Compte = new();      // buckets affichés par le lecteur
        public List<string> Trouves = new();     // ceux où un .cirrova existe déjà
        public readonly ConcurrentDictionary<string, bool> Utilises = new(StringComparer.Ordinal);
        public DateTime ProchaineRecherche = DateTime.MinValue;
        public string? Erreur;
    }

    private static readonly ConcurrentDictionary<string, Etat> _etats = new();
    // Le réglage du lecteur fait partie de la clé : le changer repart de zéro.
    private static Etat De(Connexion c) => _etats.GetOrAdd($"{c.Id}|{c.Fournisseur}|{c.Endpoint}|{c.Utilisateur}|{c.Bucket}", _ => new Etat());

    /// <summary>Pourquoi les buckets n'ont pas pu être trouvés (null si tout va bien).</summary>
    public static string? Erreur(Connexion c) => De(c).Erreur;

    /// <summary>Tous les buckets montrés par un lecteur à plusieurs buckets (après BucketsAsync).</summary>
    public static IReadOnlyCollection<string> Compte(Connexion c) => De(c).Compte;

    /// <summary>Ce PC utilise des fichiers de ces buckets : il doit y être visible des autres.</summary>
    public static void Utiliser(Connexion c, IEnumerable<string> buckets)
    {
        if (!c.Tous && !c.Multi) return;
        foreach (var b in buckets) De(c).Utilises[b] = true;
    }

    public static async Task<List<string>> BucketsAsync(Connexion c)
    {
        if (!c.Tous && !c.Multi) return c.ListeBuckets;
        var e = De(c);
        await e.Tour.WaitAsync();
        try
        {
            if (DateTime.UtcNow >= e.ProchaineRecherche)
            {
                await ChercherAsync(c, e);
                e.ProchaineRecherche = DateTime.UtcNow + (e.Erreur == null ? Validite : ApresEchec);
            }
            var res = e.Trouves.Concat(e.Utilises.Keys.Where(e.Compte.Contains)).ToHashSet(StringComparer.Ordinal);
            // Personne n'a encore rien partagé : un point de rendez-vous que tous les PC choisissent de la même façon.
            if (res.Count == 0 && e.Compte.Count > 0) res.Add(e.Compte[0]);
            return res.OrderBy(b => b, StringComparer.Ordinal).ToList();
        }
        finally { e.Tour.Release(); }
    }

    private static async Task ChercherAsync(Connexion c, Etat e)
    {
        List<string> compte;
        try { compte = await Corbeille.BucketsAsync(c); }
        catch (InvalidOperationException ex) { e.Erreur = ex.Message; return; }   // on garde les buckets déjà connus

        using var limite = new SemaphoreSlim(4);
        var etats = await Task.WhenAll(compte.Select(async b =>
        {
            await limite.WaitAsync();
            try
            {
                var (code, sortie, err) = await Rclone.ExecuterAvecSortieAsync(c, "lsf", $"cnx:{b}/{Montage.DossierInterne}",
                    "--max-depth", "1", "--retries", "1", "--low-level-retries", "2");
                return (Bucket: b, Lisible: code == 0 || err.Contains("directory not found", StringComparison.OrdinalIgnoreCase),
                    Partage: code == 0 && sortie.Trim() != "", Erreur: err);
            }
            finally { limite.Release(); }
        }));
        // Un bucket illisible un instant (réseau) reste partagé s'il l'était déjà.
        e.Trouves = etats.Where(x => x.Partage || (!x.Lisible && e.Trouves.Contains(x.Bucket))).Select(x => x.Bucket).ToList();
        e.Compte = etats.Where(x => x.Lisible || e.Compte.Contains(x.Bucket)).Select(x => x.Bucket).OrderBy(b => b, StringComparer.Ordinal).ToList();
        e.Erreur = e.Compte.Count > 0 ? null
            : etats.Length == 0 ? "aucun bucket sur ce compte" : Journal.DerniereLigne(etats[0].Erreur, 1);
    }

    /// <summary>Nom de fichier ou de dossier local sans caractère interdit.</summary>
    public static string NomSur(string s) => string.Concat(s.Select(ch => char.IsLetterOrDigit(ch) || ch is '-' or '_' ? ch : '_'));
}
