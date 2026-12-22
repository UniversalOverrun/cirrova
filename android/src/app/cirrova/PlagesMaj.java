package app.cirrova;

import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Réglage des mises à jour automatiques : activées ou non, à tout moment ou dans des plages horaires, certains jours.
 * Mêmes règles que PlagesMaj.cs de l'appli Windows.
 */
public final class PlagesMaj {
    /** Une plage « 22:00 → 06:00 », en minutes depuis minuit : elle peut passer minuit. */
    public static final class Plage {
        public final int debut, fin;
        public Plage(int debut, int fin) { this.debut = debut; this.fin = fin; }

        /** Même heure de début et de fin : la plage dure 24 heures. */
        public boolean passeMinuit() { return fin <= debut; }

        /** Une plage qui passe minuit appartient au jour où elle commence : « samedi 22:00 → 06:00 » couvre aussi le dimanche matin. */
        public boolean contient(LocalDateTime quand, Set<DayOfWeek> jours) {
            int h = quand.getHour() * 60 + quand.getMinute();
            boolean cejour = jours.contains(quand.getDayOfWeek());
            if (!passeMinuit()) return cejour && h >= debut && h < fin;
            return (cejour && h >= debut) || (jours.contains(quand.getDayOfWeek().minus(1)) && h < fin);
        }

        static String heure(int m) { return String.format(Locale.US, "%02d:%02d", m / 60, m % 60); }
        @Override public String toString() { return heure(debut) + " → " + heure(fin) + (passeMinuit() ? " (le lendemain)" : ""); }
        @Override public boolean equals(Object o) { return o instanceof Plage && ((Plage) o).debut == debut && ((Plage) o).fin == fin; }
        @Override public int hashCode() { return debut * 1440 + fin; }
    }

    public static final String[] SEMAINE = {"Lun", "Mar", "Mer", "Jeu", "Ven", "Sam", "Dim"};

    public boolean actives = true, plagesSeulement;
    public final EnumSet<DayOfWeek> jours = EnumSet.allOf(DayOfWeek.class);
    public final List<Plage> plages = new ArrayList<>();

    /** Vrai si une mise à jour automatique a le droit de se faire à ce moment. */
    public boolean autorise(LocalDateTime quand) {
        if (!actives) return false;
        if (!plagesSeulement) return true;
        for (Plage p : plages) if (p.contient(quand, jours)) return true;
        return false;
    }

    public String resume() {
        if (!actives) return "Désactivées";
        if (!plagesSeulement) return "Automatiques, à tout moment";
        if (plages.isEmpty() || jours.isEmpty()) return "Aucune plage choisie : aucune mise à jour automatique";
        List<String> j = new ArrayList<>(), p = new ArrayList<>();
        for (DayOfWeek d : jours) j.add(SEMAINE[d.ordinal()].toLowerCase(Locale.FRANCE));
        for (Plage x : plages) p.add(x.toString());
        return "Automatiques, " + (j.size() == 7 ? "tous les jours" : String.join(", ", j)) + " : " + String.join(" ; ", p);
    }

    /** « 1|1,2,7|1320-360;720-840 » : plages seulement, jours (1 = lundi), plages en minutes. */
    public String ecrire() {
        StringBuilder s = new StringBuilder(plagesSeulement ? "1|" : "0|");
        String sep = "";
        for (DayOfWeek d : jours) { s.append(sep).append(d.getValue()); sep = ","; }
        s.append('|');
        sep = "";
        for (Plage p : plages) { s.append(sep).append(p.debut).append('-').append(p.fin); sep = ";"; }
        return s.toString();
    }

    public static PlagesMaj lire(String texte) {
        PlagesMaj m = new PlagesMaj();
        String[] t = texte.split("\\|", -1);
        if (t.length != 3) return m;
        m.plagesSeulement = t[0].equals("1");
        m.jours.clear();
        for (String d : t[1].split(",")) if (!d.isEmpty()) m.jours.add(DayOfWeek.of(Integer.parseInt(d)));
        for (String p : t[2].split(";")) if (!p.isEmpty()) {
            int i = p.indexOf('-');
            m.plages.add(new Plage(Integer.parseInt(p.substring(0, i)), Integer.parseInt(p.substring(i + 1))));
        }
        return m;
    }
}
