using System.Globalization;
using System.Text.Json.Serialization;

namespace Cirrova;

/// <summary>Une plage horaire « 22:00 » → « 06:00 » : elle peut passer minuit.</summary>
public sealed class PlageHoraire
{
    public string Debut { get; set; } = "22:00";
    public string Fin { get; set; } = "06:00";

    [JsonIgnore] public TimeSpan DebutHeure => Lire(Debut);
    [JsonIgnore] public TimeSpan FinHeure => Lire(Fin);
    /// <summary>Même heure de début et de fin : la plage dure 24 heures.</summary>
    [JsonIgnore] public bool PasseMinuit => FinHeure <= DebutHeure;

    private static TimeSpan Lire(string s) =>
        TimeSpan.TryParseExact(s, @"hh\:mm", CultureInfo.InvariantCulture, out var t) ? t : TimeSpan.Zero;

    /// <summary>
    /// Vrai si « quand » est dans la plage, un des jours choisis. Une plage qui passe minuit appartient au jour où
    /// elle commence : « samedi 22:00 → 06:00 » couvre aussi le dimanche matin.
    /// </summary>
    public bool Contient(DateTime quand, ICollection<DayOfWeek> jours)
    {
        var h = quand.TimeOfDay;
        if (!PasseMinuit) return jours.Contains(quand.DayOfWeek) && h >= DebutHeure && h < FinHeure;
        return (jours.Contains(quand.DayOfWeek) && h >= DebutHeure)
            || (jours.Contains(quand.AddDays(-1).DayOfWeek) && h < FinHeure);
    }

    public override string ToString() => $"{Debut} → {Fin}" + (PasseMinuit ? " (le lendemain)" : "");
}

/// <summary>Réglage des mises à jour automatiques : activées ou non, à tout moment ou dans des plages horaires.</summary>
public sealed class ReglageMaj
{
    public bool Actives { get; set; } = true;
    public bool PlagesSeulement { get; set; }
    public List<DayOfWeek> Jours { get; set; } = new();
    public List<PlageHoraire> Plages { get; set; } = new();

    public static readonly (DayOfWeek Jour, string Nom)[] Semaine =
    {
        (DayOfWeek.Monday, "Lun"), (DayOfWeek.Tuesday, "Mar"), (DayOfWeek.Wednesday, "Mer"), (DayOfWeek.Thursday, "Jeu"),
        (DayOfWeek.Friday, "Ven"), (DayOfWeek.Saturday, "Sam"), (DayOfWeek.Sunday, "Dim")
    };

    /// <summary>Vrai si une mise à jour automatique a le droit de se faire à ce moment.</summary>
    public bool Autorise(DateTime quand) => Actives && (!PlagesSeulement || Plages.Any(p => p.Contient(quand, Jours)));

    public string Resume()
    {
        if (!Actives) return "Désactivées";
        if (!PlagesSeulement) return "Automatiques, à tout moment";
        var jours = Jours.Distinct().Count() == 7 ? "tous les jours"
            : string.Join(", ", Semaine.Where(s => Jours.Contains(s.Jour)).Select(s => s.Nom.ToLowerInvariant()));
        return $"Automatiques, {jours} : {string.Join(" ; ", Plages)}";
    }
}
