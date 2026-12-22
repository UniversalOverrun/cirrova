using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Text;
using Microsoft.Win32;

namespace Cirrova;

/// <summary>
/// Icônes d'état dans l'Explorateur : coche verte (synchronisé), flèches bleues (envoi en attente),
/// cadenas orange (ouvert sur un autre PC). L'extension (CirrovaOverlay.dll) lit le fichier
/// etat-explorateur.txt que l'appli met à jour ; elle ne contacte jamais le cloud.
/// </summary>
public static class EtatExplorateur
{
    [DllImport("shell32.dll", CharSet = CharSet.Unicode)]
    private static extern void SHChangeNotify(int wEventId, uint uFlags, string? dwItem1, IntPtr dwItem2);
    private const int SHCNE_UPDATEITEM = 0x00002000;
    private const uint SHCNF_PATHW = 0x0005;
    private const uint SHCNF_FLUSHNOWAIT = 0x3000;

    public static string Fichier
    {
        get
        {
            var d = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), Appli.Nom);
            Directory.CreateDirectory(d);
            return Path.Combine(d, "etat-explorateur.txt");
        }
    }

    private static string _dernier = "";
    private static readonly HashSet<string> _signales = new(StringComparer.OrdinalIgnoreCase);

    /// <summary>
    /// Écrit l'état de tous les lecteurs montés et prévient l'Explorateur des fichiers dont l'icône change.
    /// </summary>
    public static void Ecrire(IEnumerable<(Connexion Cnx, IEnumerable<string> EnAttente, IEnumerable<string> Verrouilles)> lecteurs)
    {
        var sb = new StringBuilder();
        var chemins = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        var id = 0;
        foreach (var (c, attente, verrous) in lecteurs)
        {
            sb.Append($"R|{id}|{c.Lecteur}\\\n");
            sb.Append($"R|{id}|{c.NomVolume}\\\n");
            foreach (var f in attente)
                if (c.RelatifLecteur(f) is { } r) { sb.Append($"E|{id}|{r}\n"); chemins.Add(c.Lecteur + "\\" + r); }
            foreach (var f in verrous)
                if (c.RelatifLecteur(f) is { } r) { sb.Append($"V|{id}|{r}\n"); chemins.Add(c.Lecteur + "\\" + r); }
            id++;
        }
        var texte = sb.ToString();
        if (texte == _dernier) return;
        _dernier = texte;
        try
        {
            var tmp = Fichier + ".tmp";
            File.WriteAllText(tmp, texte, new UTF8Encoding(false));
            File.Move(tmp, Fichier, overwrite: true);
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException) { return; }

        // Fichiers dont l'icône change (et leurs dossiers) : l'Explorateur redessine tout de suite.
        var changes = new HashSet<string>(chemins, StringComparer.OrdinalIgnoreCase);
        changes.SymmetricExceptWith(_signales);
        _signales.Clear();
        _signales.UnionWith(chemins);
        if (!Activees()) return;
        var aNotifier = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        foreach (var p in changes)
        {
            var d = p;
            while (d.Length > 3 && aNotifier.Add(d)) d = Path.GetDirectoryName(d) ?? "";
        }
        Task.Run(() =>
        {
            foreach (var p in aNotifier.Take(500))
                try { SHChangeNotify(SHCNE_UPDATEITEM, SHCNF_PATHW | SHCNF_FLUSHNOWAIT, p, IntPtr.Zero); } catch { }
        });
    }

    public static void Effacer()
    {
        _dernier = "";
        try { File.Delete(Fichier); } catch { }
    }

    // ---------- Activation (administrateur : la liste des icônes de l'Explorateur est dans HKLM) ----------

    private static readonly (string Clsid, string Nom)[] Classes =
    {
        ("{7B1E2C40-5A31-4C8E-9F10-2C0A11D0C001}", "   Cirrova1Verrou"),
        ("{7B1E2C40-5A31-4C8E-9F10-2C0A11D0C002}", "   Cirrova2Envoi"),
        ("{7B1E2C40-5A31-4C8E-9F10-2C0A11D0C003}", "   Cirrova3Synchro"),
    };
    private const string CleOverlays = @"SOFTWARE\Microsoft\Windows\CurrentVersion\Explorer\ShellIconOverlayIdentifiers";
    private const string CleApprouvees = @"SOFTWARE\Microsoft\Windows\CurrentVersion\Shell Extensions\Approved";

    public static bool Activees()
    {
        try
        {
            using var k = Registry.LocalMachine.OpenSubKey($@"{CleOverlays}\{Classes[2].Nom}");
            return k != null;
        }
        catch { return false; }
    }

    /// <summary>Nombre d'icônes d'état déclarées sur ce PC (Windows n'en utilise que 15, OneDrive et autres compris).</summary>
    public static int NombreDeclarees()
    {
        try
        {
            using var k = Registry.LocalMachine.OpenSubKey(CleOverlays);
            return k?.GetSubKeyNames().Length ?? 0;
        }
        catch { return 0; }
    }

    /// <summary>Relance l'appli en administrateur pour activer ou retirer les icônes. Renvoie true si c'est fait.</summary>
    public static bool ChangerEnAdmin(bool activer)
    {
        try
        {
            var psi = new ProcessStartInfo(Environment.ProcessPath!)
            {
                UseShellExecute = true,
                Verb = "runas",
                Arguments = "--icones " + (activer ? "activer" : "retirer")
            };
            using var p = Process.Start(psi);
            p?.WaitForExit(60000);
            return p is { HasExited: true, ExitCode: 0 };
        }
        catch (System.ComponentModel.Win32Exception) { return false; }   // UAC refusé
    }

    /// <summary>Exécuté en administrateur (--icones activer|retirer).</summary>
    public static int Appliquer(bool activer)
    {
        try
        {
            if (!activer)
            {
                foreach (var (clsid, nom) in Classes)
                {
                    Registry.LocalMachine.DeleteSubKeyTree($@"{CleOverlays}\{nom}", false);
                    Registry.LocalMachine.DeleteSubKeyTree($@"SOFTWARE\Classes\CLSID\{clsid}", false);
                    using var a = Registry.LocalMachine.OpenSubKey(CleApprouvees, true);
                    a?.DeleteValue(clsid, false);
                }
                return 0;
            }
            // Fichiers posés dans Program Files, un dossier par version (l'Explorateur garde l'ancienne DLL ouverte).
            var dossier = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles),
                Appli.Nom, "Icones", Presence.VersionAppli);
            Directory.CreateDirectory(dossier);
            foreach (var res in new[] { "CirrovaOverlay.dll", "verrou.ico", "envoi.ico", "synchro.ico" })
            {
                using var s = typeof(EtatExplorateur).Assembly.GetManifestResourceStream(res)
                              ?? throw new InvalidOperationException($"{res} manque dans l'appli.");
                var cible = Path.Combine(dossier, res);
                try
                {
                    using var f = File.Create(cible);
                    s.CopyTo(f);
                }
                catch (IOException) when (File.Exists(cible)) { /* déjà là et utilisé par l'Explorateur */ }
            }
            var dll = Path.Combine(dossier, "CirrovaOverlay.dll");
            foreach (var (clsid, nom) in Classes)
            {
                using (var c = Registry.LocalMachine.CreateSubKey($@"SOFTWARE\Classes\CLSID\{clsid}"))
                {
                    c.SetValue("", "Cirrova - icônes d'état");
                    using var ip = c.CreateSubKey("InprocServer32");
                    ip.SetValue("", dll);
                    ip.SetValue("ThreadingModel", "Apartment");
                }
                using (var o = Registry.LocalMachine.CreateSubKey($@"{CleOverlays}\{nom}"))
                    o.SetValue("", clsid);
                using (var a = Registry.LocalMachine.CreateSubKey(CleApprouvees))
                    a.SetValue(clsid, "Cirrova");
            }
            return 0;
        }
        catch { return 1; }
    }

    /// <summary>Redémarre l'Explorateur pour qu'il charge (ou oublie) les icônes.</summary>
    public static void RedemarrerExplorateur()
    {
        try
        {
            foreach (var p in Process.GetProcessesByName("explorer"))
                try { p.Kill(); p.WaitForExit(5000); } catch { }
            Thread.Sleep(1500);
            if (Process.GetProcessesByName("explorer").Length == 0) Process.Start("explorer.exe");
        }
        catch { }
    }
}
