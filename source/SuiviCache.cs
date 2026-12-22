using System.Text.RegularExpressions;

namespace Cirrova;

/// <summary>
/// Suit le cache local d'un lecteur (dossier vfsMeta de rclone) pour savoir, sans rien demander au cloud :
/// - quels fichiers attendent d'être envoyés (« Dirty ») ;
/// - quels fichiers sont en cours d'utilisation sur ce PC (modifiés récemment, ou ouverts dans Office/LibreOffice,
///   qui créent un fichier propriétaire « ~$nom » ou « .~lock.nom# » à côté).
/// Les chemins rendus sont ceux du cloud : « bucket/dossier/fichier ».
/// Le scan est incrémental : seuls les fichiers de métadonnées modifiés depuis le dernier passage sont relus.
/// </summary>
public sealed class SuiviCache
{
    private static readonly Regex RxDirty = new("\"Dirty\"\\s*:\\s*true", RegexOptions.Compiled);
    /// <summary>Un fichier modifié reste « en cours d'utilisation » ce temps après son dernier envoi.</summary>
    public static readonly TimeSpan Delai = TimeSpan.FromMinutes(5);

    private readonly Connexion _c;
    private readonly Dictionary<string, (DateTime Date, bool Dirty)> _meta = new(StringComparer.Ordinal);
    private readonly Dictionary<string, DateTime> _dernierDirty = new(StringComparer.Ordinal);

    public SuiviCache(Connexion c) => _c = c;

    /// <summary>Fichiers pas encore envoyés au cloud.</summary>
    public HashSet<string> EnAttente { get; private set; } = new(StringComparer.Ordinal);
    /// <summary>Fichiers ouverts ou modifiés récemment sur ce PC (fichiers temporaires exclus).</summary>
    public HashSet<string> EnUtilisation { get; private set; } = new(StringComparer.Ordinal);

    public void Scanner()
    {
        var vus = new HashSet<string>(StringComparer.Ordinal);
        // Le rclone de Cirrova n'a qu'un dossier. Les anciens sont vidés par Recuperation ; le rclone officiel, lui,
        // travaille dans un dossier à empreinte.
        var racines = Recuperation.RacinesMeta(_c.CheminCache);
        if (RcloneCorrige.Chemin() != null) racines.RemoveAll(r => Path.GetFileName(r) != Recuperation.DossierActuel);
        foreach (var racine in racines)
        {
            try
            {
                foreach (var f in Directory.EnumerateFiles(racine, "*", SearchOption.AllDirectories))
                {
                    var rel = Path.GetRelativePath(racine, f).Replace('\\', '/');
                    if (!vus.Add(rel)) continue;
                    DateTime d;
                    try { d = File.GetLastWriteTimeUtc(f); } catch { continue; }
                    if (_meta.TryGetValue(rel, out var m) && m.Date == d) continue;
                    var dirty = false;
                    try
                    {
                        using var fs = new FileStream(f, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete);
                        using var sr = new StreamReader(fs);
                        dirty = RxDirty.IsMatch(sr.ReadToEnd());
                    }
                    catch (IOException) { continue; }   // en cours d'écriture : relu au prochain passage
                    catch (UnauthorizedAccessException) { continue; }
                    _meta[rel] = (d, dirty);
                }
            }
            catch (Exception e) when (e is IOException or UnauthorizedAccessException) { }
        }
        foreach (var k in _meta.Keys.Where(k => !vus.Contains(k)).ToList()) _meta.Remove(k);

        var maintenant = DateTime.UtcNow;
        var attente = new HashSet<string>(StringComparer.Ordinal);
        var utilisation = new HashSet<string>(StringComparer.Ordinal);
        foreach (var (rel, m) in _meta)
        {
            if (Montage.EstInterne(rel)) continue;
            var nom = rel[(rel.LastIndexOf('/') + 1)..];
            if (EstProprietaire(nom))
            {
                // Studio plante ou le PC s'éteint : son fichier .lock reste. Il ne compte que s'il date de ce démarrage de Windows.
                if (EstVerrouStudio(nom) && m.Date < maintenant - TimeSpan.FromMilliseconds(Environment.TickCount64)) continue;
                if (Cible(rel) is { } cible) utilisation.Add(cible);
                continue;
            }
            if (m.Dirty)
            {
                attente.Add(rel);
                if (!EstTemporaire(nom)) _dernierDirty[rel] = maintenant;
            }
        }
        foreach (var (rel, d) in _dernierDirty.ToList())
        {
            // Supprimé ou renommé entre-temps : son ancien nom ne doit pas rester verrouillé.
            if (!_meta.ContainsKey(rel) || (maintenant - d > Delai && !attente.Contains(rel))) _dernierDirty.Remove(rel);
            else utilisation.Add(rel);
        }
        EnAttente = attente;
        EnUtilisation = utilisation;
    }

    /// <summary>Roblox Studio garde « place.rbxl.lock » à côté de la place tant qu'elle est ouverte.</summary>
    private static bool EstVerrouStudio(string nom) =>
        nom.EndsWith(".rbxl.lock", StringComparison.OrdinalIgnoreCase) || nom.EndsWith(".rbxlx.lock", StringComparison.OrdinalIgnoreCase);

    /// <summary>Fichier propriétaire d'Office (~$), de LibreOffice (.~lock.…#) ou de Roblox Studio (.rbxl.lock).</summary>
    public static bool EstProprietaire(string nom) =>
        nom.StartsWith("~$", StringComparison.Ordinal) || EstVerrouStudio(nom) ||
        (nom.StartsWith(".~lock.", StringComparison.Ordinal) && nom.EndsWith('#'));

    /// <summary>Fichiers de travail des logiciels, jamais verrouillés.</summary>
    public static bool EstTemporaire(string nom) =>
        EstProprietaire(nom) ||
        nom.EndsWith(".tmp", StringComparison.OrdinalIgnoreCase) ||
        nom.StartsWith("~", StringComparison.Ordinal) ||
        nom.Equals("desktop.ini", StringComparison.OrdinalIgnoreCase) ||
        nom.Equals("Thumbs.db", StringComparison.OrdinalIgnoreCase);

    /// <summary>Retrouve le document ouvert à partir de son fichier propriétaire, dans le même dossier du cache.</summary>
    private string? Cible(string relProprietaire)
    {
        var i = relProprietaire.LastIndexOf('/');
        var dossier = i >= 0 ? relProprietaire[..(i + 1)] : "";
        var nom = relProprietaire[(i + 1)..];
        if (nom.StartsWith(".~lock.", StringComparison.Ordinal))
            return dossier + nom[7..^1];
        if (EstVerrouStudio(nom)) return dossier + nom[..^".lock".Length];
        // Word/Excel : « ~$ » + le nom, dont les 2 premiers caractères sont parfois remplacés (noms longs).
        var fin = nom[2..];
        var exact = dossier + fin;
        if (_meta.ContainsKey(exact)) return exact;
        foreach (var k in _meta.Keys)
        {
            if (!k.StartsWith(dossier, StringComparison.Ordinal) || k.IndexOf('/', dossier.Length) >= 0) continue;
            var n = k[dossier.Length..];
            if (!EstProprietaire(n) && n.Length >= fin.Length && n.EndsWith(fin, StringComparison.OrdinalIgnoreCase)) return k;
        }
        return null;
    }
}
