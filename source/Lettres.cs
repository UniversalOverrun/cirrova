using Microsoft.Win32;

namespace Cirrova;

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

    /// <summary>Lettres à proposer, de D à Z. La lettre gardée (celle du lecteur qu'on modifie) l'est toujours.</summary>
    public static List<string> Libres(IReadOnlySet<string> prises, string? gardee = null) =>
        Enumerable.Range('D', 'Z' - 'D' + 1).Select(c => ((char)c).ToString())
            .Where(l => l == gardee || !prises.Contains(l)).ToList();

    /// <summary>La lettre voulue si elle est libre, sinon la première libre après elle, sinon la dernière libre avant.</summary>
    public static string? Choisir(IReadOnlyList<string> libres, string voulue) =>
        libres.FirstOrDefault(l => string.CompareOrdinal(l, voulue) >= 0) ?? libres.LastOrDefault();
}
