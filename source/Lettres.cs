using Microsoft.Win32;

namespace Cirrova;

/// <summary>Montage interrompu : un autre lecteur de ce PC utilise déjà la lettre.</summary>
public sealed class LettrePriseException(string nom, string lecteur, string occupant)
    : InvalidOperationException($"{nom} n'est pas monté : la lettre {lecteur} est déjà utilisée par {occupant}.")
{
    public string Occupant { get; } = occupant;
}

/// <summary>Lettres de lecteur libres sur ce PC.</summary>
public static class Lettres
{
    /// <summary>
    /// Lettres occupées dans Windows : disques, clés USB, lecteurs de cartes même vides, lecteurs réseau ou virtuels,
    /// et lecteurs réseau mémorisés mais déconnectés, que Windows reprendra à la prochaine connexion.
    /// </summary>
    public static HashSet<string> Occupees()
    {
        var prises = Environment.GetLogicalDrives().Select(d => d[..1].ToUpperInvariant()).ToHashSet();
        try
        {
            using var reseau = Registry.CurrentUser.OpenSubKey("Network");
            foreach (var n in reseau?.GetSubKeyNames() ?? Array.Empty<string>())
                if (n.Length == 1) prises.Add(n.ToUpperInvariant());
        }
        catch (Exception e) when (e is System.Security.SecurityException or UnauthorizedAccessException or IOException) { }
        return prises;
    }

    /// <summary>
    /// Ce qui utilise la lettre en ce moment, ou null si un lecteur peut y être monté. Un lecteur réseau mémorisé mais
    /// déconnecté ne bloque pas le montage : sa lettre n'est que réservée.
    /// </summary>
    public static string? Occupant(string lettre)
    {
        if (!Environment.GetLogicalDrives().Any(d => d.StartsWith(lettre, StringComparison.OrdinalIgnoreCase))) return null;
        var d = new DriveInfo(lettre);
        try
        {
            switch (d.DriveType)
            {
                case DriveType.Network:
                    // Sans lire son nom : un serveur éteint bloquerait l'appli plusieurs secondes.
                    using (var cle = Registry.CurrentUser.OpenSubKey(@"Network\" + lettre))
                        return cle?.GetValue("RemotePath") is string chemin ? $"le lecteur réseau {chemin}" : "un lecteur réseau";
                case DriveType.CDRom: return "un lecteur de CD ou DVD";
                case DriveType.Removable: return Nom(d) is { } cle1 ? $"la clé USB ou la carte « {cle1} »" : "une clé USB ou un lecteur de cartes";
                case DriveType.Fixed: return Nom(d) is { } disque ? $"le disque « {disque} »" : "un disque";
            }
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException or System.Security.SecurityException) { }
        return "un autre lecteur";
    }

    private static string? Nom(DriveInfo d) => d.IsReady && d.VolumeLabel is { Length: > 0 } n ? n : null;

    /// <summary>Lettres libres sur ce PC, sans celles réservées par d'autres lecteurs de Cirrova, même démontés.</summary>
    public static List<string> LibresSurCePc(IEnumerable<string> reservees, string? gardee = null)
    {
        var prises = Occupees();
        prises.UnionWith(reservees);
        return Libres(prises, gardee);
    }

    /// <summary>Lettres à proposer, de D à Z. La lettre gardée (celle du lecteur qu'on modifie) l'est toujours.</summary>
    public static List<string> Libres(IReadOnlySet<string> prises, string? gardee = null) =>
        Enumerable.Range('D', 'Z' - 'D' + 1).Select(c => ((char)c).ToString())
            .Where(l => l == gardee || !prises.Contains(l)).ToList();

    /// <summary>La lettre voulue si elle est libre, sinon la première libre après elle, sinon la dernière libre avant.</summary>
    public static string? Choisir(IReadOnlyList<string> libres, string voulue) =>
        libres.FirstOrDefault(l => string.CompareOrdinal(l, voulue) >= 0) ?? libres.LastOrDefault();
}
