package app.cirrova;

import android.webkit.MimeTypeMap;
import java.util.Locale;

/**
 * Identifiants des documents : « idLecteur:chemin ». Le chemin commence par le bucket :
 * "" = racine d'un lecteur à plusieurs buckets, "bucket/" = racine d'un bucket,
 * "bucket/dossier/" = dossier (finit par /), "bucket/dossier/fichier.txt" = fichier.
 */
public final class Chemins {
    public static final String INTERNE = ".cirrova";
    /** Ancien dossier interne (appli Windows jusqu'à la 0.2.9) : masqué lui aussi. */
    public static final String ANCIEN_INTERNE = ".cloud-ovh";

    public static String doc(Lecteur l, String chemin) { return l.id + ":" + chemin; }
    public static String doc(String idLecteur, String chemin) { return idLecteur + ":" + chemin; }

    public static String lecteur(String docId) {
        int i = docId.indexOf(':');
        return i < 0 ? docId : docId.substring(0, i);
    }

    public static String chemin(String docId) {
        int i = docId.indexOf(':');
        return i < 0 ? "" : docId.substring(i + 1);
    }

    public static boolean dossier(String chemin) { return chemin.isEmpty() || chemin.endsWith("/"); }

    public static String bucket(String chemin) {
        int i = chemin.indexOf('/');
        return i < 0 ? chemin : chemin.substring(0, i);
    }

    /** Clé S3 (sans le bucket). */
    public static String cle(String chemin) {
        int i = chemin.indexOf('/');
        return i < 0 ? "" : chemin.substring(i + 1);
    }

    public static String nom(String chemin) {
        String c = chemin.endsWith("/") ? chemin.substring(0, chemin.length() - 1) : chemin;
        return c.substring(c.lastIndexOf('/') + 1);
    }

    /** Dossier parent (finit par / ; "" pour un bucket). */
    public static String parent(String chemin) {
        String c = chemin.endsWith("/") ? chemin.substring(0, chemin.length() - 1) : chemin;
        int i = c.lastIndexOf('/');
        return i < 0 ? "" : c.substring(0, i + 1);
    }

    public static boolean interne(String chemin) {
        String cle = cle(chemin);
        return cle.startsWith(INTERNE + "/") || cle.startsWith(ANCIEN_INTERNE + "/");
    }

    public static String mime(String nom) {
        int i = nom.lastIndexOf('.');
        if (i >= 0) {
            String ext = nom.substring(i + 1).toLowerCase(Locale.ROOT);
            String m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
            if (m != null) return m;
            switch (ext) {
                case "md": case "log": case "csv": case "ini": case "json": return "text/plain";
                case "heic": return "image/heic";
                case "mkv": return "video/x-matroska";
            }
        }
        return "application/octet-stream";
    }

    public static String icone(String nom, boolean dossier) {
        if (dossier) return "📁";
        String m = mime(nom);
        if (m.startsWith("image/")) return "🖼️";
        if (m.startsWith("video/")) return "🎬";
        if (m.startsWith("audio/")) return "🎵";
        if (m.equals("application/pdf")) return "📕";
        if (m.contains("zip") || m.contains("compressed") || m.contains("x-7z") || m.contains("rar")) return "🗜️";
        if (m.contains("sheet") || m.contains("excel")) return "📊";
        if (m.contains("presentation") || m.contains("powerpoint")) return "📽️";
        if (m.contains("word") || m.contains("document") || m.startsWith("text/")) return "📝";
        return "📄";
    }

    /** « dossier/note.txt » → « dossier/note (récupéré 2026-01-31 19h46m05).txt », comme l'appli Windows. */
    public static String recupere(String chemin, long date) {
        String nom = nom(chemin);
        int i = nom.lastIndexOf('.');
        String ext = i > 0 ? nom.substring(i) : "";
        return chemin.substring(0, chemin.length() - ext.length()) + " (récupéré "
                + new java.text.SimpleDateFormat("yyyy-MM-dd HH'h'mm'm'ss", Locale.US).format(new java.util.Date(date)) + ")" + ext;
    }

    /** Nom sûr pour un fichier (comme NomSur côté Windows). */
    public static String nomSur(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) b.append(Character.isLetterOrDigit(c) || c == '-' || c == '_' ? c : '_');
        return b.toString();
    }

    public static String taille(long o) {
        if (o < 1024) return o + " o";
        String[] u = {"Ko", "Mo", "Go", "To"};
        double v = o;
        int i = -1;
        while (v >= 1024 && i < u.length - 1) { v /= 1024; i++; }
        return String.format(Locale.FRANCE, v < 10 ? "%.1f %s" : "%.0f %s", v, u[i]);
    }
}
