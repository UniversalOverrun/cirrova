using System.Diagnostics;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace Cirrova;

/// <summary>
/// Mises à jour depuis GitHub. Chaque version publiée contient l'installateur et « version.json », une annonce
/// signée (ECDSA P-256) au moment de la publication. L'appli n'installe un fichier que si l'annonce est signée
/// avec la clé attendue, si la version est plus récente et si l'empreinte SHA-256 du fichier correspond.
/// </summary>
public static class MiseAJour
{
    public const string Depot = "UniversalOverrun/cirrova";
    public const string PageVersions = "https://github.com/" + Depot + "/releases";
#if TEST_MAJ
    // Copie d'essai seulement (tests automatiques) : un faux GitHub sur ce PC.
    private const string Source = "http://127.0.0.1:8099/releases";
#else
    private const string Source = PageVersions;
#endif
    private const string UrlAnnonce = Source + "/latest/download/version.json";

    public sealed record Annonce(string Version, string Fichier, string Sha256, long Taille, DateTime Date);
    /// <summary>L'annonce est transportée comme un texte exact, pour que la signature porte sur ces octets précis.</summary>
    public sealed record AnnonceSignee(string Annonce, string Signature);

    public static Version Actuelle => Normaliser(typeof(MiseAJour).Assembly.GetName().Version ?? new Version(0, 0, 0));

    private static Version Normaliser(Version v) => new(v.Major, v.Minor, Math.Max(v.Build, 0));

    public static string DossierTelechargement => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), Appli.Nom, "mise-a-jour");

    // ---------- Vérification ----------

    /// <summary>Clé publique qui vérifie les annonces (fichier cle-publique.pem embarqué dans l'appli).</summary>
    public static string ClePublique()
    {
        using var s = typeof(MiseAJour).Assembly.GetManifestResourceStream("cle-publique.pem")
                      ?? throw new InvalidOperationException("La clé de vérification des mises à jour manque dans cette copie.");
        using var r = new StreamReader(s);
        return r.ReadToEnd();
    }

    /// <summary>Lit une annonce et contrôle sa signature. Lève une exception si elle n'est pas authentique.</summary>
    public static Annonce Verifier(string json, string clePubliquePem)
    {
        try
        {
            var signee = JsonSerializer.Deserialize<AnnonceSignee>(json);
            if (signee?.Annonce == null || signee.Signature == null) throw new JsonException();
            using var cle = ECDsa.Create();
            cle.ImportFromPem(clePubliquePem);
            if (!cle.VerifyData(Encoding.UTF8.GetBytes(signee.Annonce), Convert.FromBase64String(signee.Signature),
                    HashAlgorithmName.SHA256, DSASignatureFormat.Rfc3279DerSequence))
                throw new InvalidOperationException("L'annonce de mise à jour n'a pas la bonne signature : refusée.");
            var a = JsonSerializer.Deserialize<Annonce>(signee.Annonce) ?? throw new JsonException();
            if (!Version.TryParse(a.Version, out _) || string.IsNullOrEmpty(a.Fichier) || a.Sha256 is not { Length: 64 }
                || a.Fichier != Path.GetFileName(a.Fichier) || a.Fichier.Contains(':')) throw new JsonException();
            return a;
        }
        catch (Exception e) when (e is JsonException or FormatException)
        {
            throw new InvalidOperationException("L'annonce de mise à jour est illisible : refusée.");
        }
    }

    // ---------- Recherche et téléchargement ----------

    private static HttpClient NouveauClient()
    {
        var http = new HttpClient { Timeout = TimeSpan.FromMinutes(30) };
        http.DefaultRequestHeaders.UserAgent.ParseAdd($"{Appli.Nom}/{Presence.VersionAppli}");
        return http;
    }

    /// <summary>Dernière version publiée si elle est plus récente que celle-ci, sinon null.</summary>
    public static async Task<Annonce?> ChercherAsync()
    {
        using var http = NouveauClient();
        using var delai = new CancellationTokenSource(TimeSpan.FromSeconds(30));
        using var r = await http.GetAsync(UrlAnnonce, delai.Token);
        // Ne pas confondre avec « à jour » : le dépôt a pu être renommé ou rendu privé.
        if (r.StatusCode == System.Net.HttpStatusCode.NotFound)
            throw new InvalidOperationException($"aucune version trouvée sur {PageVersions}.");
        r.EnsureSuccessStatusCode();
        var a = Verifier(await r.Content.ReadAsStringAsync(delai.Token), ClePublique());
        return Normaliser(Version.Parse(a.Version)) > Actuelle ? a : null;
    }

    /// <summary>Télécharge l'installateur (sauf s'il est déjà là) et contrôle sa taille et son empreinte.</summary>
    public static async Task<string> TelechargerAsync(Annonce a)
    {
        Directory.CreateDirectory(DossierTelechargement);
        var cible = Path.Combine(DossierTelechargement, a.Fichier);
        if (Intact(cible, a)) return cible;
        NettoyerTelechargements();

        var partiel = cible + ".partiel";
        using (var http = NouveauClient())
        using (var r = await http.GetAsync($"{Source}/download/v{a.Version}/{a.Fichier}", HttpCompletionOption.ResponseHeadersRead))
        {
            r.EnsureSuccessStatusCode();
            await using var f = File.Create(partiel);
            await r.Content.CopyToAsync(f);
        }
        if (!Intact(partiel, a))
        {
            try { File.Delete(partiel); } catch { }
            throw new InvalidOperationException("La mise à jour téléchargée est abîmée (empreinte différente) : refusée.");
        }
        File.Move(partiel, cible, overwrite: true);
        return cible;
    }

    private static bool Intact(string fichier, Annonce a)
    {
        if (!File.Exists(fichier) || new FileInfo(fichier).Length != a.Taille) return false;
        using var f = File.OpenRead(fichier);
        return Empreinte(f).Equals(a.Sha256, StringComparison.OrdinalIgnoreCase);
    }

    private static string Empreinte(Stream s) => Convert.ToHexString(SHA256.HashData(s));

    /// <summary>Efface les installateurs déjà utilisés ou abandonnés.</summary>
    public static void NettoyerTelechargements()
    {
        try
        {
            if (!Directory.Exists(DossierTelechargement)) return;
            foreach (var f in Directory.GetFiles(DossierTelechargement)) try { File.Delete(f); } catch { }
            foreach (var d in Directory.GetDirectories(DossierTelechargement)) try { Directory.Delete(d, true); } catch { }
        }
        catch { }
    }

    /// <summary>
    /// Lance l'installateur sans fenêtre (/S /MAJ). Il attend la fin de l'appli, remplace les fichiers puis la relance.
    /// L'empreinte est revérifiée juste avant, fichier protégé contre toute modification pendant le contrôle.
    /// </summary>
    public static void LancerInstallation(string installateur, Annonce a)
    {
        using var verrou = new FileStream(installateur, FileMode.Open, FileAccess.Read, FileShare.Read);
        if (!Empreinte(verrou).Equals(a.Sha256, StringComparison.OrdinalIgnoreCase))
            throw new InvalidOperationException("L'installateur a changé depuis son téléchargement : refusé.");
        using var p = Process.Start(new ProcessStartInfo(installateur, "/S /MAJ") { UseShellExecute = false })
                      ?? throw new InvalidOperationException("Impossible de lancer l'installateur.");
    }
}
