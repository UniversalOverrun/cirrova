namespace Cirrova;

/// <summary>
/// « En ligne » ou « Hors ligne depuis… », d'après la dernière fiche d'un appareil. Mêmes règles que EtatAppareil.java.
/// Un PC allumé se signale toutes les 5 minutes, même inactif : au-delà de deux passages manqués, il est éteint, en veille ou
/// sans réseau. Un téléphone ne se signale que quand on s'en sert : son silence ne dit pas qu'il est éteint.
/// </summary>
public static class EtatAppareil
{
    public static readonly TimeSpan Delai = TimeSpan.FromMinutes(12);

    /// <summary>Rang dans la liste (0 : en ligne, 1 : téléphone pas utilisé, 2 : PC hors ligne) et texte affiché. Heures locales.</summary>
    public static (int Rang, string Texte) De(bool telephone, DateTime vu, DateTime maintenant) =>
        maintenant - vu < Delai ? (0, "En ligne")
        : telephone ? (1, $"Pas utilisé depuis {Quand(vu, maintenant)}")
        : (2, $"Hors ligne depuis {Quand(vu, maintenant)}");

    private static string Quand(DateTime d, DateTime maintenant)
    {
        var heure = $"{d.Hour} h {d.Minute:00}";
        return d.Date == maintenant.Date ? heure
            : d.Date == maintenant.Date.AddDays(-1) ? $"hier à {heure}"
            : $"le {d.Day:00}/{d.Month:00}{(d.Year == maintenant.Year ? "" : $"/{d.Year}")} à {heure}";
    }
}
