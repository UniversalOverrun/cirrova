using System.Text.Json;

namespace Cirrova;

public sealed record Evenement(DateTime Date, string PC, string Action, string Fichier, string Detail);

/// <summary>
/// Historique de synchro. Chaque PC garde ses journaux rclone (JSON) et les copie dans le bucket,
/// sous .cirrova/journal/&lt;PC&gt;/, pour que tous les PC voient l'historique commun.
/// </summary>
public static class Journal
{
    private static string DossierDistant(Connexion cfg) => $"cnx:{cfg.BucketJournal}/{Montage.DossierInterne}/journal";

    /// <summary>Résultat de la dernière publication de ce PC, par lecteur (affiché dans l'historique).</summary>
    private static readonly Dictionary<string, (DateTime Quand, string? Erreur)> _publications = new();

    public static (DateTime Quand, string? Erreur)? DernierePublication(Connexion cfg)
    {
        lock (_publications) return _publications.TryGetValue(cfg.Id, out var p) ? p : null;
    }

    /// <summary>Envoie les journaux de ce PC dans le bucket. Renvoie null si tout va bien, sinon l'erreur.</summary>
    // En mode « tous les buckets », l'historique reste local (pas de bucket unique où le partager).
    public static async Task<string?> PublierAsync(Connexion cfg)
    {
        if (cfg.Tous) return "historique partagé indisponible en mode « tous les buckets »";
        // Le journal du lecteur en cours est ouvert et écrit en continu par rclone : sans
        // --local-no-check-updated, rclone refuse de l'envoyer (« source file is being updated »)
        // et justement ce fichier-là, qui contient les derniers transferts, n'arrivait jamais au cloud.
        var (code, erreur) = await Rclone.ExecuterAsync(cfg, "copy", cfg.DossierJournal,
            $"{DossierDistant(cfg)}/{Environment.MachineName}", "--include", "*.log", "--max-age", "45d",
            "--local-no-check-updated", "--retries", "2", "--low-level-retries", "3");
        var res = code == 0 ? null : DerniereLigne(erreur, code);
        lock (_publications) _publications[cfg.Id] = (DateTime.Now, res);
        return res;
    }

    public static async Task<string?> RecupererTousAsync(Connexion cfg)
    {
        if (cfg.Tous) return "historique partagé indisponible en mode « tous les buckets »";
        var (code, erreur) = await Rclone.ExecuterAsync(cfg, "copy", DossierDistant(cfg), cfg.DossierJournalPartage,
            "--include", "*.log", "--max-age", "45d", "--retries", "2");
        return code == 0 ? null : DerniereLigne(erreur, code);
    }

    private static string DerniereLigne(string erreur, int code)
    {
        var l = erreur.Split('\n', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries).LastOrDefault();
        return string.IsNullOrEmpty(l) ? $"rclone a échoué (code {code})" : l;
    }

    /// <summary>PC présents dans l'historique partagé récupéré, avec la date de leur dernier journal.</summary>
    public static List<(string Pc, DateTime Dernier)> PcPartages(Connexion cfg)
    {
        if (cfg.Tous || !Directory.Exists(cfg.DossierJournalPartage)) return new();
        return Directory.EnumerateDirectories(cfg.DossierJournalPartage)
            .Select(d => (Pc: Path.GetFileName(d), Fichiers: Directory.GetFiles(d, "*.log")))
            .Where(x => x.Fichiers.Length > 0)
            .Select(x => (x.Pc, x.Fichiers.Max(File.GetLastWriteTime)))
            .OrderBy(x => x.Pc, StringComparer.OrdinalIgnoreCase).ToList();
    }

    public static List<Evenement> Lire(Connexion cfg, bool tousLesPc, int jours)
    {
        var depuis = DateTime.Now.AddDays(-jours);
        var res = new List<Evenement>();

        // Ce PC : toujours ses journaux locaux (à jour à la seconde). Les autres PC : copie du bucket.
        IEnumerable<(string Pc, string Fichier)> fichiers =
            Directory.EnumerateFiles(cfg.DossierJournal, "*.log").Select(f => (Environment.MachineName, f));
        if (tousLesPc && !cfg.Tous && Directory.Exists(cfg.DossierJournalPartage))
            fichiers = fichiers.Concat(Directory.EnumerateDirectories(cfg.DossierJournalPartage)
                .Where(d => !string.Equals(Path.GetFileName(d), Environment.MachineName, StringComparison.OrdinalIgnoreCase))
                .SelectMany(d => Directory.EnumerateFiles(d, "*.log").Select(f => (Path.GetFileName(d), f))));

        foreach (var (pc, f) in fichiers)
        {
            if (File.GetLastWriteTime(f) < depuis) continue;
            foreach (var ligne in LireLignes(f))
            {
                var e = Analyser(pc, ligne);
                if (e != null && e.Date >= depuis) res.Add(e);
            }
        }
        return res.OrderByDescending(e => e.Date).ToList();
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
