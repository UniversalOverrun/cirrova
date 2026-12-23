using System.Globalization;
using System.Text.Json;
using System.Text.RegularExpressions;
using Microsoft.Win32;

namespace Cirrova;

/// <summary>Une version d'un fichier gardée par le versioning du bucket (OVH, Storj, autre S3).</summary>
public sealed record VersionFichier(string NomDistant, DateTime Date, long Taille, bool Actuelle);

/// <summary>
/// Anciennes versions d'un fichier d'un lecteur : liste, téléchargement et restauration.
/// rclone (--s3-versions) montre chaque ancienne version sous le nom « fichier-v2026-12-15-103000-000.xlsx »
/// (date UTC de l'enregistrement) ; ces noms ne servent qu'ici, jamais dans le lecteur.
/// </summary>
public static class Versions
{
    private static readonly Regex Suffixe = new(@"^(.*)-v(\d{4}-\d{2}-\d{2}-\d{6}-\d{3})$", RegexOptions.CultureInvariant);

    /// <summary>Lecteur et chemin dans le cloud d'un fichier ouvert depuis S:\… ou \\CLOUD\Nom\….</summary>
    public static (Connexion Cnx, string Dossier, string Nom)? Localiser(Config cfg, string chemin)
    {
        string complet;
        try { complet = Path.GetFullPath(chemin); } catch { return null; }
        foreach (var c in cfg.Connexions)
        {
            foreach (var prefixe in new[] { c.Lecteur + "\\", c.NomVolume + "\\" })
            {
                if (!complet.StartsWith(prefixe, StringComparison.OrdinalIgnoreCase)) continue;
                var rel = complet[prefixe.Length..].Replace('\\', '/').Trim('/');
                if (rel.Length == 0) return null;
                // Lecteur à un bucket : le chemin commence dans le bucket. Sinon, le 1er dossier est le bucket.
                var distant = c.Tous || c.Multi ? rel : $"{c.Bucket.Trim()}/{rel}";
                var i = distant.LastIndexOf('/');
                if (i <= 0) return null;   // un bucket n'a pas de versions, seulement les fichiers
                return (c, distant[..i], distant[(i + 1)..]);
            }
        }
        return null;
    }

    /// <summary>Toutes les versions du fichier, la plus récente en premier.</summary>
    public static async Task<List<VersionFichier>> ListerAsync(Connexion cnx, string dossier, string nom)
    {
        var (code, sortie, erreur) = await Rclone.ExecuterAvecSortieAsync(cnx,
            "lsjson", "--s3-versions", "--files-only", "--no-mimetype", "--use-server-modtime", $"cnx:{dossier}");
        if (code != 0) throw new InvalidOperationException(Traduire(erreur));

        var liste = new List<VersionFichier>();
        using var doc = JsonDocument.Parse(string.IsNullOrWhiteSpace(sortie) ? "[]" : sortie);
        foreach (var e in doc.RootElement.EnumerateArray())
        {
            var n = e.GetProperty("Name").GetString() ?? "";
            var taille = e.TryGetProperty("Size", out var s) ? s.GetInt64() : 0;
            if (n == nom)
            {
                var d = e.TryGetProperty("ModTime", out var m) && m.TryGetDateTime(out var dt) ? dt.ToLocalTime() : DateTime.MinValue;
                liste.Add(new VersionFichier(n, d, taille, Actuelle: true));
            }
            else if (SansVersion(n) is { } v && v.Nom == nom)
                liste.Add(new VersionFichier(n, v.Date.ToLocalTime(), taille, Actuelle: false));
        }
        return liste.OrderByDescending(v => v.Actuelle).ThenByDescending(v => v.Date).ToList();
    }

    /// <summary>« rapport-v2026-12-15-103000-000.xlsx » → (« rapport.xlsx », 15/12/2026 10:30:00 UTC). Même règle que rclone.</summary>
    public static (string Nom, DateTime Date)? SansVersion(string nom)
    {
        var p = nom.LastIndexOf('.');
        string baseNom = p >= 0 ? nom[..p] : nom, ext = p >= 0 ? nom[p..] : "";
        if (ext != "" && baseNom == "") (baseNom, ext) = (ext, "");
        var m = Suffixe.Match(baseNom);
        if (!m.Success) return null;
        if (!DateTime.TryParseExact(m.Groups[2].Value, "yyyy-MM-dd-HHmmss-fff", CultureInfo.InvariantCulture,
                DateTimeStyles.AssumeUniversal | DateTimeStyles.AdjustToUniversal, out var date)) return null;
        return (m.Groups[1].Value + ext, date);
    }

    /// <summary>Télécharge une version (actuelle ou ancienne) dans un fichier local.</summary>
    public static async Task TelechargerAsync(Connexion cnx, string dossier, VersionFichier v, string destination)
    {
        var (code, erreur) = await Rclone.ExecuterAsync(cnx, "copyto", "--s3-versions", $"cnx:{dossier}/{v.NomDistant}", destination);
        if (code != 0) throw new InvalidOperationException(Traduire(erreur));
    }

    /// <summary>
    /// Remet une ancienne version à la place du fichier actuel. Passe par le lecteur quand il est monté
    /// (l'Explorateur voit le changement tout de suite), sinon copie directement dans le cloud.
    /// Le fichier actuel n'est pas perdu : il devient lui-même une ancienne version.
    /// </summary>
    public static async Task RestaurerAsync(Connexion cnx, string dossier, string nom, VersionFichier v, string? cheminLecteur)
    {
        if (cheminLecteur != null && File.Exists(cheminLecteur))
        {
            var temp = DossierTemporaire();
            var f = Path.Combine(temp, nom);
            try
            {
                await TelechargerAsync(cnx, dossier, v, f);
                try { await Task.Run(() => File.Copy(f, cheminLecteur, overwrite: true)); }
                catch (IOException)
                {
                    throw new InvalidOperationException("Le fichier est ouvert dans un autre programme (Excel, Word…). Ferme-le puis réessaie.");
                }
            }
            finally { try { Directory.Delete(temp, true); } catch { } }
            return;
        }
        var (code, erreur) = await Rclone.ExecuterAsync(cnx, "copyto", "--s3-versions", $"cnx:{dossier}/{v.NomDistant}", $"cnx:{dossier}/{nom}");
        if (code != 0) throw new InvalidOperationException(Traduire(erreur));
    }

    /// <summary>Nom lisible pour une copie : « rapport (version du 15-12-2026 10h30).xlsx ».</summary>
    public static string NomCopie(string nom, VersionFichier v)
    {
        var ext = Path.GetExtension(nom);
        return $"{Path.GetFileNameWithoutExtension(nom)} (version du {v.Date:dd-MM-yyyy HH'h'mm}){ext}";
    }

    public static string DossierTemporaire()
    {
        var d = Path.Combine(Path.GetTempPath(), "Cirrova-versions", Guid.NewGuid().ToString("N")[..8]);
        Directory.CreateDirectory(d);
        return d;
    }

    public static string Taille(long octets) => octets switch
    {
        < 1024 => $"{octets} o",
        < 1024 * 1024 => $"{octets / 1024.0:0.#} Ko",
        < 1024L * 1024 * 1024 => $"{octets / (1024.0 * 1024):0.#} Mo",
        _ => $"{octets / (1024.0 * 1024 * 1024):0.##} Go"
    };

    private static string Traduire(string erreur)
    {
        if (erreur.Contains("AccessDenied", StringComparison.OrdinalIgnoreCase) || erreur.Contains("403"))
            return "Accès refusé : les clés de ce lecteur ne permettent pas de lire les versions (droit « ListBucketVersions »).";
        if (erreur.Contains("directory not found", StringComparison.OrdinalIgnoreCase) || erreur.Contains("object not found", StringComparison.OrdinalIgnoreCase))
            return "Fichier introuvable dans le cloud (il n'a peut-être pas encore été envoyé).";
        var ligne = erreur.Split('\n', StringSplitOptions.RemoveEmptyEntries).LastOrDefault() ?? "";
        return string.IsNullOrWhiteSpace(ligne) ? "rclone a échoué." : ligne.Trim();
    }
}

/// <summary>
/// Entrée « Anciennes versions » du clic droit de l'Explorateur, limitée aux lecteurs de l'appli.
/// Écrite pour l'utilisateur courant seulement (HKCU), sans droits administrateur. Sous Windows 11,
/// elle est dans « Afficher plus d'options ».
/// </summary>
public static class MenuExplorateur
{
    private const string Cle = @"Software\Classes\*\shell\" + Appli.Nom + ".Versions";

    public static void Appliquer(Config cfg)
    {
        try
        {
            var exe = Environment.ProcessPath;
            if (!cfg.Connexions.Any(c => c.VersionsDisponibles) || string.IsNullOrEmpty(exe))
            {
                Registry.CurrentUser.DeleteSubKeyTree(Cle, throwOnMissingSubKey: false);
                return;
            }
            // Le menu n'apparaît que sur les fichiers des lecteurs de l'appli (S:\… ou \\CLOUD\Nom\…).
            var conditions = cfg.Connexions.Where(c => c.VersionsDisponibles)
                .SelectMany(c => new[] { c.Lecteur, c.NomVolume })
                .Distinct(StringComparer.OrdinalIgnoreCase)
                .Select(p => $"System.ItemPathDisplay:~<\"{p.Replace("\"", "")}\"");
            using var k = Registry.CurrentUser.CreateSubKey(Cle);
            k.SetValue("MUIVerb", "Anciennes versions (Cloud)");
            k.SetValue("Icon", $"\"{exe}\",0");
            k.SetValue("AppliesTo", string.Join(" OR ", conditions));
            using var cmd = k.CreateSubKey("command");
            cmd.SetValue("", $"\"{exe}\" --versions \"%1\"");
        }
        catch { /* le menu est un plus : l'appli marche sans */ }
    }
}
