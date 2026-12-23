package app.cirrova;

import java.text.SimpleDateFormat;
import java.util.*;

/** Dates ISO 8601 lisibles par l'appli Windows (System.Text.Json) et par rclone. */
public final class Dates {
    public static String isoUtc(long ms) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(ms));
    }

    public static String isoLocal(long ms) {
        return new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US).format(new Date(ms));
    }

    /** Lit « 2026-12-19T23:50:12.1234567Z », « …+01:00 », sans fraction, etc. 0 si illisible. */
    public static long lire(String s) {
        if (s == null) return 0;
        s = s.trim();
        try {
            int t = s.indexOf('T');
            if (t < 0) return 0;
            String zone = "Z";
            String corps = s;
            if (s.endsWith("Z") || s.endsWith("z")) corps = s.substring(0, s.length() - 1);
            else {
                int p = Math.max(s.lastIndexOf('+'), s.lastIndexOf('-'));
                if (p > t) { zone = s.substring(p); corps = s.substring(0, p); }
            }
            String frac = "000";
            int point = corps.indexOf('.');
            if (point > 0) {
                frac = (corps.substring(point + 1) + "000").substring(0, 3);
                corps = corps.substring(0, point);
            }
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US);
            return f.parse(corps + "." + frac + (zone.equals("Z") ? "Z" : zone)).getTime();
        } catch (Exception e) { return 0; }
    }

    public static String court(long ms) {
        if (ms <= 0) return "";
        Calendar c = Calendar.getInstance(), n = Calendar.getInstance();
        c.setTimeInMillis(ms);
        boolean aujourdhui = c.get(Calendar.YEAR) == n.get(Calendar.YEAR) && c.get(Calendar.DAY_OF_YEAR) == n.get(Calendar.DAY_OF_YEAR);
        return new SimpleDateFormat(aujourdhui ? "HH:mm" : "dd/MM/yyyy HH:mm", Locale.FRANCE).format(new Date(ms));
    }

    public static String complet(long ms) {
        return ms <= 0 ? "" : new SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.FRANCE).format(new Date(ms));
    }

    public static String heure(long ms) {
        return new SimpleDateFormat("HH:mm", Locale.FRANCE).format(new Date(ms));
    }
}
