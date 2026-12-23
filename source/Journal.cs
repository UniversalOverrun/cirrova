using System.Text;
using System.Text.Json;

namespace Cirrova;

public sealed record Evenement(DateTime Date, string PC, string Action, string Fichier, string Detail);

/// <summary>
/// Historique de synchro. Chaque PC garde ses journaux rclone (JSON) et en partage les événements dans le cloud, un
/// fichier par jour et par lecteur : .cirrova/journal/&lt;PC&gt;/&lt;lecteur&gt;_&lt;jour&gt;.log. Chaque bucket ne reçoit que les
/// événements de ses propres fichiers, avec des chemins relatifs au bucket : l'historique est donc lisible par un PC
/// qui montre ce seul bucket comme par un PC qui les montre tous.
/// </summary>
public static class Journal
{
    private const int JoursGardes = 45;

    private static string DossierDistant(string bucket) => $"cnx:{bucket}/{Montage.DossierInterne}/journal";
    private static string Commun(Connexion cfg) => Config.Sous(Path.Combine("journal-commun", cfg.Id));
    private static bool Prefixe(Connexion cfg) => cfg.Tous || cfg.Multi;

    private static readonly SemaphoreSlim _publication = new(1, 1);

    /// <summary>Envoie l'historique de ce PC dans le cloud. Renvoie null si tout va bien, sinon l'erreur.</summary>
    public static async Task<string?> PublierAsync(Connexion cfg)
    {
        // Un seul envoi à la fois : la fenêtre d'historique et le minuteur écrivent les mêmes fichiers.
        await _publication.WaitAsync();
        try
        {
            var depuis = DateTime.UtcNow.Date.AddDays(-JoursGardes);
            var evenements = await Task.Run(() => LireCePc(cfg, depuis.ToLocalTime()));
            if (Prefixe(cfg)) Partage.Utiliser(cfg, evenements.Select(e => Decouper(e.Fichier).Bucket).Where(b => b != "").Distinct());
            var buckets = await Partage.BucketsAsync(cfg);
            if (buckets.Count == 0) return Partage.Erreur(cfg) ?? "aucun bucket trouvé";
            // Journal d'avant la 0.4.4, écrit quand ce lecteur montrait un seul bucket : ses chemins n'ont pas de
            // bucket. S'il n'y en a qu'un de partagé, c'est forcément celui-là.
            if (Prefixe(cfg) && buckets.Count == 1)
            {
                var compte = Partage.Compte(cfg);
                evenements = evenements.Select(e => e.Fichier == "" || e.Action == "Erreur" || compte.Contains(Decouper(e.Fichier).Bucket)
                    ? e : e with { Fichier = $"{buckets[0]}/{e.Fichier}" }).ToList();
            }

            string? erreur = null;
            foreach (var b in buckets)
            {
                var dossier = Config.Sous(Path.Combine("journal-envoi", cfg.Id, Partage.NomSur(b)));
                await Task.Run(() => Preparer(cfg, b, b == buckets[0], evenements, dossier));
                // Rien à partager : surtout ne pas remplacer par du vide ce que le cloud a déjà.
                if (!Directory.EnumerateFiles(dossier).Any()) continue;
                // « sync » limité à ces noms : les journaux entiers envoyés par les versions d'avant 0.4.2, et les jours
                // trop anciens, sont remplacés par les fichiers ci-dessus. Rien d'autre n'est touché.
                var noms = Directory.EnumerateFiles(cfg.DossierJournal, "*.log").Select(f => "/" + Path.GetFileName(f)).Prepend($"/{cfg.Id}_*.log");
                var liste = Path.Combine(Path.GetTempPath(), $"Cirrova-journal-{cfg.Id}.txt");
                await File.WriteAllLinesAsync(liste, noms);
                var destination = $"{DossierDistant(b)}/{Environment.MachineName}";
                var (code, err) = await Rclone.EcrireAsync(cfg, destination, "sync", dossier, destination,
                    "--include-from", liste, "--size-only", "--retries", "2", "--low-level-retries", "3");
                if (code != 0) erreur = DerniereLigne(err, code);
            }
            return erreur;
        }
        finally { _publication.Release(); }
    }

    /// <summary>« bucket/dossier/fichier » → (bucket, dossier/fichier).</summary>
    private static (string Bucket, string Reste) Decouper(string chemin)
    {
        var i = chemin.IndexOf('/');
        return i <= 0 ? ("", chemin) : (chemin[..i], chemin[(i + 1)..]);
    }

    /// <summary>Écrit les événements d'un bucket, un fichier par jour, au format des journaux rclone.</summary>
    private static void Preparer(Connexion cfg, string bucket, bool principal, List<Evenement> evenements, string dossier)
    {
        var jours = new SortedDictionary<string, StringBuilder>(StringComparer.Ordinal);
        foreach (var e in evenements)
        {
            var fichier = e.Fichier;
            if (Prefixe(cfg))
            {
                var (b, reste) = Decouper(fichier);
                if (b == bucket) fichier = reste;
                // Montage du lecteur : utile partout. Le reste, sans bucket reconnu, ne va que dans le premier.
                else if (e.Action != "Lecteur monté" && !(principal && e.Action == "Erreur" && b == "")) continue;
            }
            var jour = $"{cfg.Id}_{e.Date.ToUniversalTime():yyyy-MM-dd}.log";
            if (!jours.TryGetValue(jour, out var texte)) jours[jour] = texte = new StringBuilder();
            texte.Append(JsonSerializer.Serialize(new Dictionary<string, string>
            {
                ["time"] = e.Date.ToString("O"), ["level"] = e.Action == "Erreur" ? "error" : "info", ["msg"] = e.Detail, ["object"] = fichier
            })).Append('\n');
        }
        foreach (var f in Directory.GetFiles(dossier)) if (!jours.ContainsKey(Path.GetFileName(f))) File.Delete(f);
        foreach (var (nom, texte) in jours)
        {
            var f = Path.Combine(dossier, nom);
            var contenu = texte.ToString();
            if (!File.Exists(f) || new FileInfo(f).Length != Encoding.UTF8.GetByteCount(contenu)) File.WriteAllText(f, contenu);
        }
    }

    /// <summary>Recopie l'historique partagé de tous les PC. Renvoie null si tout va bien, sinon l'erreur.</summary>
    public static async Task<string?> RecupererTousAsync(Connexion cfg)
    {
        // Ancienne copie locale (avant 0.4.2), sans dossier par bucket.
        try { Directory.Delete(Path.Combine(Config.Dossier, "journal-partage"), true); } catch (Exception e) when (e is IOException or UnauthorizedAccessException) { }

        var buckets = await Partage.BucketsAsync(cfg);
        if (buckets.Count == 0) return Partage.Erreur(cfg) ?? "aucun bucket trouvé";
        string? erreur = null;
        foreach (var b in buckets)
        {
            var (code, err) = await Rclone.ExecuterAsync(cfg, "sync", DossierDistant(b), Path.Combine(Commun(cfg), Partage.NomSur(b)),
                "--include", "*.log", "--size-only", "--retries", "2");
            if (code != 0 && !err.Contains("directory not found", StringComparison.OrdinalIgnoreCase)) erreur = DerniereLigne(err, code);
        }
        return erreur;
    }

    public static string DerniereLigne(string erreur, int code)
    {
        var l = erreur.Split('\n', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries).LastOrDefault();
        return string.IsNullOrEmpty(l) ? $"rclone a échoué (code {code})" : l;
    }

    /// <summary>Copies locales de l'historique partagé : bucket, PC, fichier.</summary>
    private static async Task<List<(string Bucket, string Pc, string Fichier)>> FichiersPartagesAsync(Connexion cfg)
    {
        var res = new List<(string, string, string)>();
        foreach (var b in await Partage.BucketsAsync(cfg))
        {
            var d = Path.Combine(Commun(cfg), Partage.NomSur(b));
            if (!Directory.Exists(d)) continue;
            foreach (var pc in Directory.EnumerateDirectories(d))
                foreach (var f in Directory.EnumerateFiles(pc, "*.log")) res.Add((b, Path.GetFileName(pc), f));
        }
        return res;
    }

    /// <summary>PC présents dans l'historique partagé récupéré, avec la date de leur dernier journal.</summary>
    public static async Task<List<(string Pc, DateTime Dernier)>> PcPartagesAsync(Connexion cfg) =>
        (await FichiersPartagesAsync(cfg)).GroupBy(x => x.Pc, StringComparer.OrdinalIgnoreCase)
            .Select(g => (g.Key, g.Max(x => File.GetLastWriteTime(x.Fichier))))
            .OrderBy(x => x.Key, StringComparer.OrdinalIgnoreCase).ToList();

    public static async Task<List<Evenement>> LireAsync(Connexion cfg, bool tousLesPc, int jours)
    {
        var depuis = DateTime.Now.AddDays(-jours);
        // Ce PC : toujours ses journaux locaux (à jour à la seconde). Les autres PC : copie du cloud.
        var autres = tousLesPc ? (await FichiersPartagesAsync(cfg))
            .Where(x => !string.Equals(x.Pc, Environment.MachineName, StringComparison.OrdinalIgnoreCase)).ToList() : new();
        return await Task.Run(() =>
        {
            var partages = autres.SelectMany(x => LireFichier(x.Pc, x.Fichier, depuis).Select(e =>
                // Ce lecteur montre un dossier par bucket : même présentation pour les fichiers des autres PC.
                !Prefixe(cfg) || e.Fichier == "" || e.Fichier.StartsWith(x.Bucket + "/", StringComparison.Ordinal) ? e
                    : e with { Fichier = $"{x.Bucket}/{e.Fichier}" })).Distinct();
            return LireCePc(cfg, depuis).Concat(partages).OrderByDescending(e => e.Date).ToList();
        });
    }

    private static List<Evenement> LireCePc(Connexion cfg, DateTime depuis) =>
        Directory.EnumerateFiles(cfg.DossierJournal, "*.log").OrderBy(f => f, StringComparer.Ordinal)
            .SelectMany(f =>
            {
                var reglage = LireReglage(f);
                return LireFichier(Environment.MachineName, f, depuis).Select(e => reglage == null ? e : e with { Fichier = Adapter(cfg, reglage, e.Fichier) });
            }).ToList();

    /// <summary>Note, à côté du journal d'un montage, le réglage du bucket à ce moment : il donne leur sens aux chemins.</summary>
    public static void NoterReglage(Connexion cfg, string journal) => File.WriteAllText(Path.ChangeExtension(journal, ".bucket"), cfg.Bucket.Trim());

    private static Connexion? LireReglage(string journal)
    {
        try { return File.ReadAllText(Path.ChangeExtension(journal, ".bucket")) is { Length: > 0 } b ? new Connexion { Bucket = b } : null; }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException) { return null; }
    }

    /// <summary>Chemin écrit avec un ancien réglage du lecteur → chemin avec le réglage actuel.</summary>
    private static string Adapter(Connexion cfg, Connexion avant, string fichier)
    {
        if (fichier == "" || Prefixe(cfg) == Prefixe(avant)) return fichier;
        if (Prefixe(cfg)) return $"{avant.Bucket}/{fichier}";
        var b = cfg.Bucket.Trim() + "/";
        return fichier.StartsWith(b, StringComparison.Ordinal) ? fichier[b.Length..] : fichier;
    }

    private static IEnumerable<Evenement> LireFichier(string pc, string fichier, DateTime depuis)
    {
        if (File.GetLastWriteTime(fichier) < depuis) yield break;
        foreach (var ligne in LireLignes(fichier))
            if (Analyser(pc, ligne) is { } e && e.Date >= depuis) yield return e;
    }

    private static IEnumerable<string> LireLignes(string fichier)
    {
        // rclone garde le fichier ouvert : lecture partagée.
        using var fs = new FileStream(fichier, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete);
        using var sr = new StreamReader(fs);
        string? l;
        while ((l = sr.ReadLine()) != null) yield return l;
    }

    private static Evenement? Analyser(string pc, string ligne)
    {
        if (!ligne.StartsWith('{')) return null;
        try
        {
            using var doc = JsonDocument.Parse(ligne);
            var r = doc.RootElement;
            var msg = r.TryGetProperty("msg", out var m) ? m.GetString() ?? "" : "";
            var niveau = r.TryGetProperty("level", out var lv) ? lv.GetString() ?? "" : "";
            var objet = r.TryGetProperty("object", out var o) ? o.GetString() ?? "" : "";
            var date = r.TryGetProperty("time", out var t) && t.TryGetDateTime(out var dt) ? dt.ToLocalTime() : DateTime.MinValue;

            // Bruit sans conséquence : Windows (Explorateur, antivirus, indexation) demande parfois
            // si la racine du lecteur est un lien symbolique ; rclone répond « non » mais le journalise en erreur.
            if (msg.StartsWith("symlinks not supported without the --links flag", StringComparison.OrdinalIgnoreCase)) return null;

            string? action =
                niveau.Equals("error", StringComparison.OrdinalIgnoreCase) ? "Erreur" :
                msg.StartsWith("Directory created", StringComparison.Ordinal) ? "Dossier créé" :
                msg.StartsWith("Directory deleted", StringComparison.Ordinal) ? "Dossier supprimé" :
                msg.StartsWith("Directory renamed", StringComparison.Ordinal) ? "Dossier renommé" :
                msg.Contains("upload succeeded", StringComparison.OrdinalIgnoreCase) ? "Envoyé" :
                msg.Contains("Copied (new)", StringComparison.OrdinalIgnoreCase) ? "Ajouté" :
                msg.Contains("Copied (replaced", StringComparison.OrdinalIgnoreCase) ? "Modifié" :
                msg.Contains("Deleted", StringComparison.Ordinal) ? "Supprimé" :
                msg.Contains("Moved", StringComparison.Ordinal) || msg.Contains("Renamed", StringComparison.Ordinal) ? "Renommé / déplacé" :
                msg.Contains("Mounting", StringComparison.OrdinalIgnoreCase) ? "Lecteur monté" :
                null;
            if (action == null) return null;
            if (string.IsNullOrEmpty(objet))
            {
                var i = msg.IndexOf(": ", StringComparison.Ordinal);
                if (i > 0 && action != "Lecteur monté" && action != "Erreur") objet = msg[..i];
            }
            return new Evenement(date, pc, action, objet, msg);
        }
        catch (JsonException) { return null; }
    }
}
