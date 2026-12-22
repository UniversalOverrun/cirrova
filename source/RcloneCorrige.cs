using System.IO.Compression;
using System.Runtime.InteropServices;
using System.Security.Cryptography;

namespace Cirrova;

/// <summary>
/// rclone corrigé, embarqué dans Cirrova.exe (il suit donc aussi les mises à jour automatiques).
/// Le rclone officiel (1.76.1 compris) peut vider un fichier remplacé par renommage pendant qu'il est ouvert,
/// et faire revenir un fichier supprimé pendant la relecture de la liste du cloud.
/// Correctif, tests et compilation : dossier « rclone-corrige » du projet.
/// Il est extrait dans %LOCALAPPDATA%\Cirrova\rclone\corrige-…\ et vérifié (SHA-256) à chaque démarrage.
/// </summary>
public static class RcloneCorrige
{
    private const string Ressource = "rclone-corrige.exe.gz";
    /// <summary>Empreinte de rclone.exe une fois décompressé. À changer avec la ressource.</summary>
    public const string Sha256 = "4FCF885186DA49DE66C29CB4EA5D201D579504D40AAD7AA13043112C1D0ECD85";

    private static readonly object _verrou = new();
    private static string? _chemin;
    private static DateTime _prochainEssai = DateTime.MinValue;

    /// <summary>Pourquoi le rclone corrigé n'est pas utilisé (null si tout va bien).</summary>
    public static string? Probleme { get; private set; }

    /// <summary>Chemin du rclone corrigé, extrait si besoin ; null s'il n'est pas utilisable sur ce PC.</summary>
    public static string? Chemin()
    {
        lock (_verrou)
        {
            if (_chemin != null && File.Exists(_chemin)) return _chemin;
            _chemin = null;
            if (DateTime.UtcNow < _prochainEssai) return null;
            if (RuntimeInformation.OSArchitecture != Architecture.X64)
            {
                Probleme = "ce PC n'a pas un processeur x64";
                _prochainEssai = DateTime.MaxValue;
                return null;
            }
            try
            {
                _chemin = Extraire();
                Probleme = null;
                return _chemin;
            }
            catch (Exception e) when (e is IOException or UnauthorizedAccessException or InvalidDataException)
            {
                Probleme = e.Message;
                _prochainEssai = DateTime.UtcNow.AddMinutes(10);
                return null;
            }
        }
    }

    /// <summary>Windows ou l'antivirus refuse de le lancer : on se rabat sur le rclone officiel jusqu'au prochain démarrage.</summary>
    public static void Ecarter(string raison)
    {
        lock (_verrou)
        {
            _chemin = null;
            Probleme = raison;
            _prochainEssai = DateTime.MaxValue;
        }
    }

    private static string Extraire()
    {
        var racine = Prerequis.DossierRcloneLocal;
        var dossier = Path.Combine(racine, "corrige-" + Sha256[..12]);
        var exe = Path.Combine(dossier, "rclone.exe");
        if (File.Exists(exe) && Empreinte(exe) == Sha256) return exe;

        Directory.CreateDirectory(dossier);
        var provisoire = Path.Combine(dossier, $"rclone-{Environment.ProcessId}.nouveau");
        try
        {
            using (var source = typeof(RcloneCorrige).Assembly.GetManifestResourceStream(Ressource)
                                ?? throw new InvalidDataException("rclone corrigé absent de l'appli"))
            using (var gz = new GZipStream(source, CompressionMode.Decompress))
            using (var dest = File.Create(provisoire))
                gz.CopyTo(dest);
            if (Empreinte(provisoire) != Sha256) throw new InvalidDataException("rclone corrigé abîmé (empreinte différente)");
            File.Move(provisoire, exe, overwrite: true);
        }
        finally { try { File.Delete(provisoire); } catch { } }

        // Versions corrigées précédentes : retirées si elles ne servent plus.
        foreach (var ancien in Directory.EnumerateDirectories(racine, "corrige-*"))
            if (!string.Equals(ancien, dossier, StringComparison.OrdinalIgnoreCase))
                try { Directory.Delete(ancien, true); } catch { }
        return exe;
    }

    private static string Empreinte(string fichier)
    {
        using var f = File.OpenRead(fichier);
        return Convert.ToHexString(System.Security.Cryptography.SHA256.HashData(f));
    }
}
