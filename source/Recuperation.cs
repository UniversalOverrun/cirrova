using System.Security.Cryptography;
using System.Text.Json;

namespace Cirrova;

/// <summary>
/// Envoie les fichiers restés dans un ancien dossier du cache. Jusqu'à la 0.4.2, rclone nommait ce dossier
/// « cnx{empreinte des réglages} » : après une mise à jour ou un changement de clé, il repartait d'un dossier vide et
/// oubliait les fichiers pas encore envoyés. Le rclone de Cirrova utilise maintenant toujours « cnx ».
/// Rien n'est écrasé dans le cloud si une version plus récente s'y trouve, et un fichier modifié n'est retiré du
/// cache qu'une fois envoyé.
/// </summary>
public static class Recuperation
{
    public const string DossierActuel = "cnx";

    private sealed record Etendue(long Pos, long Size);
    private sealed record Fiche(DateTime ModTime, long Size, List<Etendue>? Rs, string? Fingerprint, bool Dirty);

    private static readonly SemaphoreSlim _tour = new(1, 1);

    /// <summary>Dossiers de fiches du cache, l'actuel en premier. Un rclone officiel garde un nom avec empreinte.</summary>
    public static List<string> RacinesMeta(string dossierCache)
    {
        var meta = Path.Combine(dossierCache, "vfsMeta");
        if (!Directory.Exists(meta)) return new();
        return Directory.GetDirectories(meta, DossierActuel + "*")
            .Where(d => Path.GetFileName(d) is var n && (n == DossierActuel || n.StartsWith(DossierActuel + "{", StringComparison.Ordinal)))
            .OrderBy(d => d, StringComparer.Ordinal).ToList();
    }

    private static bool EstAncien(string racine) => Path.GetFileName(racine) != DossierActuel;

    private static Fiche? Lire(string f)
    {
        try { return JsonSerializer.Deserialize<Fiche>(File.ReadAllText(f)); }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException or JsonException) { return null; }
    }

    /// <summary>Un passage. Renvoie les fichiers envoyés (chemin dans le cloud) et ceux qui n'ont pas pu l'être.</summary>
    public static async Task<(List<string> Envoyes, List<string> Echecs)> TourAsync(Connexion c)
    {
        var envoyes = new List<string>();
        var echecs = new List<string>();
        // Avec le rclone officiel, le dossier à empreinte est celui qui sert : on n'y touche pas.
        if (RcloneCorrige.Chemin() == null) return (envoyes, echecs);
        await _tour.WaitAsync();
        try
        {
            string Donnees(string racine) => Path.Combine(c.CheminCache, "vfs", Path.GetFileName(racine));
            var anciens = RacinesMeta(c.CheminCache).Where(EstAncien).ToList();
            var aEnvoyer = new List<(string Rel, string Local, string Meta, Fiche Fiche)>();
            foreach (var racine in anciens)
                foreach (var meta in Directory.GetFiles(racine, "*", SearchOption.AllDirectories))
                {
                    var rel = Path.GetRelativePath(racine, meta).Replace('\\', '/');
                    var local = Path.Combine(Donnees(racine), Path.GetRelativePath(racine, meta));
                    if (Lire(meta) is not { } fiche) continue;
                    if (!fiche.Dirty)
                    {
                        // Simple copie d'un fichier du cloud. Sans empreinte, l'état est douteux : on laisse tout en place.
                        if (!string.IsNullOrEmpty(fiche.Fingerprint)) Retirer(local, meta);
                    }
                    else if (!SuiviCache.EstTemporaire(rel[(rel.LastIndexOf('/') + 1)..]) && !Montage.EstInterne(rel))
                        aEnvoyer.Add((rel, local, meta, fiche));
                }
            // Même fichier dans deux anciens dossiers : la version la plus récente passe d'abord et garde le nom.
            foreach (var x in aEnvoyer.OrderByDescending(x => x.Fiche.ModTime))
                try
                {
                    if (await EnvoyerAsync(c, x.Rel, x.Local, x.Fiche) is { } nom) envoyes.Add(nom);
                    Retirer(x.Local, x.Meta);
                }
                catch (Exception e) when (e is IOException or UnauthorizedAccessException or InvalidOperationException or JsonException) { echecs.Add(x.Rel); }
            foreach (var racine in anciens)
            {
                RetirerDossiersVides(racine);
                RetirerDossiersVides(Donnees(racine));
            }
        }
        finally { _tour.Release(); }
        return (envoyes, echecs);
    }

    private static void Retirer(string local, string meta)
    {
        try { File.Delete(local); File.Delete(meta); }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException) { }   // au prochain passage
    }

    private static void RetirerDossiersVides(string racine)
    {
        if (!Directory.Exists(racine)) return;
        foreach (var d in Directory.GetDirectories(racine, "*", SearchOption.AllDirectories).OrderByDescending(d => d.Length).Append(racine))
            try { if (!Directory.EnumerateFileSystemEntries(d).Any()) Directory.Delete(d); }
            catch (Exception e) when (e is IOException or UnauthorizedAccessException) { }
    }

    /// <summary>Envoie un fichier. Renvoie son chemin dans le cloud, ou null si le cloud l'avait déjà.</summary>
    private static async Task<string?> EnvoyerAsync(Connexion c, string rel, string local, Fiche fiche)
    {
        var taille = new FileInfo(local).Length;   // lève une exception s'il manque
        // Le cache peut ne contenir qu'une partie d'un gros fichier : l'envoyer tel quel l'abîmerait.
        var complet = fiche.Size == 0 || (fiche.Rs is { Count: 1 } rs && rs[0].Pos == 0 && rs[0].Size >= fiche.Size);
        if (taille != fiche.Size || !complet) throw new InvalidOperationException("fichier incomplet dans le cache");

        var cible = rel;
        var (code, sortie, err) = await Rclone.ExecuterAvecSortieAsync(c, "lsjson", "--stat", "--hash", "--hash-type", "md5",
            "--use-server-modtime", "--retries", "2", "--low-level-retries", "3", $"cnx:{rel}");
        if (code != 0 && !err.Contains("not found", StringComparison.OrdinalIgnoreCase)) throw new InvalidOperationException(err);
        using var doc = JsonDocument.Parse(code != 0 || sortie.Trim() == "" ? "null" : sortie);
        // Pour un fichier absent, rclone décrit un dossier vide : S3 ne connaît pas les dossiers.
        if (doc.RootElement is { ValueKind: JsonValueKind.Object } r && !r.GetProperty("IsDir").GetBoolean())
        {
            var md5 = r.TryGetProperty("Hashes", out var h) && h.TryGetProperty("md5", out var m) ? m.GetString() : null;
            if (!string.IsNullOrEmpty(md5) && r.GetProperty("Size").GetInt64() == taille && md5 == await Md5Async(local)) return null;
            // Envoyé dans le cloud après cette modification, ou encore modifié ici depuis : on garde les deux.
            if (r.GetProperty("ModTime").GetDateTime().ToUniversalTime() > fiche.ModTime.ToUniversalTime())
                cible = NomRecupere(rel, fiche.ModTime);
        }
        var actuel = Path.Combine(c.CheminCache, "vfsMeta", DossierActuel, rel.Replace('/', Path.DirectorySeparatorChar));
        if (File.Exists(actuel) && Lire(actuel) is not { Dirty: false }) cible = NomRecupere(rel, fiche.ModTime);

        (code, err) = await Rclone.EcrireAsync(c, $"cnx:{cible}", "copyto", local, $"cnx:{cible}", "--retries", "2", "--low-level-retries", "3");
        if (code != 0) throw new InvalidOperationException(err);
        return cible;
    }

    private static async Task<string> Md5Async(string f)
    {
        await using var fs = File.OpenRead(f);
        return Convert.ToHexString(await MD5.HashDataAsync(fs)).ToLowerInvariant();
    }

    /// <summary>« dossier/note.txt » → « dossier/note (récupéré 2026-12-22 19h46m05).txt ».</summary>
    public static string NomRecupere(string rel, DateTime date)
    {
        var i = rel.LastIndexOf('/') + 1;
        var ext = Path.GetExtension(rel[i..]);
        return $"{rel[..^ext.Length]} (récupéré {date.ToLocalTime():yyyy-MM-dd HH'h'mm'm'ss}){ext}";
    }
}
