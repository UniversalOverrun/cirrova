using System.Diagnostics;
using System.IO.Compression;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text.RegularExpressions;
using Microsoft.Win32;

namespace Cirrova;

/// <summary>Détection et installation de WinFsp (pilote du lecteur) et de rclone (moteur S3).</summary>
public static class Prerequis
{
    // WinFsp : version figée, empreinte SHA-256 de l'installeur officiel publié sur GitHub (winfsp/winfsp, release v2.1).
    private const string WinFspUrl = "https://github.com/winfsp/winfsp/releases/download/v2.1/winfsp-2.1.25156.msi";
    private const string WinFspSha256 = "073A70E00F77423E34BED98B86E600DEF93393BA5822204FAC57A29324DB9F7A";

    // rclone : dernière version publiée sur downloads.rclone.org ; l'empreinte doit être identique
    // dans le SHA256SUMS de downloads.rclone.org ET dans celui de la release GitHub.
    private const string RcloneSite = "https://downloads.rclone.org";
    private const string RcloneGithub = "https://github.com/rclone/rclone/releases/download";

    private const int ErreurDejaInstalle = unchecked((int)0x8A15002B);

    /// <summary>Dossier où l'appli dépose rclone.exe quand elle l'installe elle-même (sans droits admin).</summary>
    public static string DossierRcloneLocal =>
        Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), Appli.Nom, "rclone");

    public static bool WinFspInstalle()
    {
        foreach (var vue in new[] { RegistryView.Registry32, RegistryView.Registry64 })
        {
            using var hklm = RegistryKey.OpenBaseKey(RegistryHive.LocalMachine, vue);
            using var k = hklm.OpenSubKey(@"SOFTWARE\WinFsp");
            if (k?.GetValue("InstallDir") is string dir && Directory.Exists(dir)) return true;
        }
        return false;
    }

    /// <summary>Donne le rclone corrigé embarqué dans l'appli ; à défaut, cherche un rclone officiel : à côté de l'appli, dans le dossier local de l'appli, dans le PATH, puis dans les paquets winget.</summary>
    public static string? CheminRclone()
    {
        if (RcloneCorrige.Chemin() is { } corrige) return corrige;

        var local = Path.Combine(AppContext.BaseDirectory, "rclone.exe");
        if (File.Exists(local)) return local;

        var perso = Path.Combine(DossierRcloneLocal, "rclone.exe");
        if (File.Exists(perso)) return perso;

        foreach (var dir in (Environment.GetEnvironmentVariable("PATH") ?? "").Split(';', StringSplitOptions.RemoveEmptyEntries))
        {
            try
            {
                var f = Path.Combine(dir.Trim(), "rclone.exe");
                if (File.Exists(f)) return f;
            }
            catch (ArgumentException) { }
        }

        var winget = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), @"Microsoft\WinGet\Packages");
        if (Directory.Exists(winget))
        {
            foreach (var d in Directory.EnumerateDirectories(winget, "Rclone.Rclone*"))
            {
                var f = Directory.EnumerateFiles(d, "rclone.exe", SearchOption.AllDirectories).FirstOrDefault();
                if (f != null) return f;
            }
        }
        return null;
    }

    /// <summary>
    /// Installe ce qui manque : d'abord winget (source « winget » seulement), puis, en cas d'échec,
    /// téléchargement direct depuis les sources officielles avec vérification SHA-256.
    /// Renvoie un message d'erreur ou null.
    /// </summary>
    public static async Task<string?> InstallerAsync(bool winFsp, bool rclone, Action<string>? etape = null)
    {
        if (winFsp)
        {
            var errWinget = await WingetAsync("WinFsp.WinFsp");
            if (errWinget != null || !WinFspInstalle())
            {
                etape?.Invoke("winget n'a pas pu installer WinFsp : téléchargement direct depuis la source officielle…");
                var err = await WinFspDirectAsync();
                if (err != null) return $"WinFsp : {err} (winget : {errWinget ?? "sans effet"}). Installation manuelle : https://winfsp.dev/rel/";
            }
        }
        if (rclone)
        {
            var errWinget = await WingetAsync("Rclone.Rclone");
            if (errWinget != null || CheminRclone() == null)
            {
                etape?.Invoke("winget n'a pas pu installer rclone : téléchargement direct depuis la source officielle…");
                var err = await RcloneDirectAsync();
                if (err != null) return $"rclone : {err} (winget : {errWinget ?? "sans effet"}). Installation manuelle : https://rclone.org/downloads/";
            }
        }
        return null;
    }

    private static async Task<string?> WingetAsync(string id)
    {
        // --source winget : évite la source « msstore », dont le contrôle de certificat échoue
        // sur certains Windows 10 (erreur 0x8A15005E).
        var psi = new ProcessStartInfo("winget",
            $"install -e --id {id} --source winget --accept-package-agreements --accept-source-agreements --silent")
        { UseShellExecute = true, WindowStyle = ProcessWindowStyle.Minimized };
        try
        {
            using var p = Process.Start(psi)!;
            await p.WaitForExitAsync();
            if (p.ExitCode != 0 && p.ExitCode != ErreurDejaInstalle)
                return $"code 0x{p.ExitCode:X8}";
            return null;
        }
        catch (System.ComponentModel.Win32Exception)
        {
            return "introuvable";
        }
    }

    private static HttpClient NouveauClient()
    {
        var http = new HttpClient { Timeout = TimeSpan.FromMinutes(10) };
        http.DefaultRequestHeaders.UserAgent.ParseAdd(Appli.Nom);
        return http;
    }

    private static string DossierTemporaire()
    {
        var d = Path.Combine(Path.GetTempPath(), "Cirrova-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(d);
        return d;
    }

    private static async Task<string> Sha256Async(string fichier)
    {
        await using var f = File.OpenRead(fichier);
        return Convert.ToHexString(await SHA256.HashDataAsync(f));
    }

    private static async Task TelechargerAsync(HttpClient http, string url, string fichier)
    {
        using var r = await http.GetAsync(url, HttpCompletionOption.ResponseHeadersRead);
        r.EnsureSuccessStatusCode();
        await using var dest = File.Create(fichier);
        await r.Content.CopyToAsync(dest);
    }

    public static async Task<string?> WinFspDirectAsync()
    {
        var tmp = DossierTemporaire();
        try
        {
            using var http = NouveauClient();
            var msi = Path.Combine(tmp, "winfsp.msi");
            try { await TelechargerAsync(http, WinFspUrl, msi); }
            catch (Exception ex) { return $"téléchargement impossible ({ex.Message})"; }

            if (!string.Equals(await Sha256Async(msi), WinFspSha256, StringComparison.OrdinalIgnoreCase))
                return "le fichier téléchargé n'a pas l'empreinte attendue, installation refusée";

            var psi = new ProcessStartInfo("msiexec.exe", $"/i \"{msi}\" /qn /norestart")
            { UseShellExecute = true, Verb = "runas" };
            try
            {
                using var p = Process.Start(psi)!;
                await p.WaitForExitAsync();
                // 0 = OK ; 3010 et 1641 = OK, redémarrage conseillé
                if (p.ExitCode != 0 && p.ExitCode != 3010 && p.ExitCode != 1641)
                    return $"l'installeur a renvoyé le code {p.ExitCode}";
            }
            catch (System.ComponentModel.Win32Exception ex) when (ex.NativeErrorCode == 1223)
            {
                return "l'autorisation administrateur a été refusée";
            }
            return WinFspInstalle() ? null : "l'installeur s'est terminé mais WinFsp reste introuvable";
        }
        finally { try { Directory.Delete(tmp, true); } catch { } }
    }

    private static string? EmpreinteDans(string sums, string nomFichier)
    {
        foreach (var ligne in sums.Split('\n'))
        {
            var m = Regex.Match(ligne.Trim(), @"^([0-9a-fA-F]{64})\s+\*?(\S+)$");
            if (m.Success && m.Groups[2].Value == nomFichier) return m.Groups[1].Value;
        }
        return null;
    }

    private static async Task<string?> RcloneDirectAsync()
    {
        var tmp = DossierTemporaire();
        try
        {
            using var http = NouveauClient();

            string version;
            try
            {
                var m = Regex.Match(await http.GetStringAsync($"{RcloneSite}/version.txt"), @"v\d+\.\d+\.\d+");
                if (!m.Success) return "version de rclone illisible";
                version = m.Value;
            }
            catch (Exception ex) { return $"site rclone injoignable ({ex.Message})"; }

            var arch = RuntimeInformation.OSArchitecture == Architecture.Arm64 ? "arm64" : "amd64";
            var nom = $"rclone-{version}-windows-{arch}.zip";

            // Empreinte publiée à deux endroits indépendants (rclone.org et GitHub) : elles doivent concorder.
            string? hSite, hGithub;
            try
            {
                hSite = EmpreinteDans(await http.GetStringAsync($"{RcloneSite}/{version}/SHA256SUMS"), nom);
                hGithub = EmpreinteDans(await http.GetStringAsync($"{RcloneGithub}/{version}/SHA256SUMS"), nom);
            }
            catch (Exception ex) { return $"liste des empreintes inaccessible ({ex.Message})"; }
            if (hSite == null || hGithub == null || !string.Equals(hSite, hGithub, StringComparison.OrdinalIgnoreCase))
                return "les empreintes publiées par rclone.org et GitHub ne concordent pas, installation refusée";

            var zip = Path.Combine(tmp, nom);
            try { await TelechargerAsync(http, $"{RcloneSite}/{version}/{nom}", zip); }
            catch
            {
                try { await TelechargerAsync(http, $"{RcloneGithub}/{version}/{nom}", zip); }
                catch (Exception ex) { return $"téléchargement impossible ({ex.Message})"; }
            }

            if (!string.Equals(await Sha256Async(zip), hSite, StringComparison.OrdinalIgnoreCase))
                return "le fichier téléchargé n'a pas l'empreinte attendue, installation refusée";

            using (var archive = ZipFile.OpenRead(zip))
            {
                var exe = archive.Entries.FirstOrDefault(e =>
                    e.FullName.EndsWith("/rclone.exe", StringComparison.OrdinalIgnoreCase)
                    || e.FullName.Equals("rclone.exe", StringComparison.OrdinalIgnoreCase));
                if (exe == null) return "rclone.exe absent de l'archive";
                Directory.CreateDirectory(DossierRcloneLocal);
                var cible = Path.Combine(DossierRcloneLocal, "rclone.exe");
                var provisoire = cible + ".nouveau";
                exe.ExtractToFile(provisoire, overwrite: true);
                File.Move(provisoire, cible, overwrite: true);
            }
            return CheminRclone() != null ? null : "rclone.exe reste introuvable après l'installation";
        }
        finally { try { Directory.Delete(tmp, true); } catch { } }
    }
}
