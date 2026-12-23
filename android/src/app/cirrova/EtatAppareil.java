package app.cirrova;

import java.util.Calendar;
import java.util.Locale;

/**
 * « En ligne » ou « Hors ligne depuis… », d'après la dernière fiche d'un appareil. Mêmes règles que EtatAppareil.cs.
 * Un PC allumé se signale toutes les 5 minutes, même inactif : au-delà de deux passages manqués, il est éteint, en veille ou
 * sans réseau. Un téléphone ne se signale que quand on s'en sert : son silence ne dit pas qu'il est éteint.
 */
public final class EtatAppareil {
    static final long DELAI = 12 * 60_000L;

    /** Rang dans la liste. 0 : en ligne, 1 : téléphone pas utilisé, 2 : PC hors ligne. */
    public static int rang(boolean telephone, long vu, long maintenant) { return maintenant - vu < DELAI ? 0 : telephone ? 1 : 2; }

    public static String texte(boolean telephone, long vu, long maintenant) {
        int r = rang(telephone, vu, maintenant);
        return r == 0 ? "En ligne" : (r == 1 ? "Pas utilisé depuis " : "Hors ligne depuis ") + quand(vu, maintenant);
    }

    private static String quand(long ms, long maintenant) {
        Calendar d = Calendar.getInstance(), n = Calendar.getInstance(), hier = Calendar.getInstance();
        d.setTimeInMillis(ms); n.setTimeInMillis(maintenant); hier.setTimeInMillis(maintenant);
        hier.add(Calendar.DAY_OF_MONTH, -1);
        String heure = String.format(Locale.FRANCE, "%d h %02d", d.get(Calendar.HOUR_OF_DAY), d.get(Calendar.MINUTE));
        if (memeJour(d, n)) return heure;
        if (memeJour(d, hier)) return "hier à " + heure;
        String jour = String.format(Locale.FRANCE, "%02d/%02d", d.get(Calendar.DAY_OF_MONTH), d.get(Calendar.MONTH) + 1);
        return "le " + jour + (d.get(Calendar.YEAR) == n.get(Calendar.YEAR) ? "" : "/" + d.get(Calendar.YEAR)) + " à " + heure;
    }

    private static boolean memeJour(Calendar a, Calendar b) {
        return a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR);
    }
}
