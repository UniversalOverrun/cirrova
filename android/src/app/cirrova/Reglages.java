package app.cirrova;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.provider.Settings;
import java.util.*;
import org.json.JSONArray;
import org.json.JSONException;

/** Réglages de l'appli (aucun secret ici). */
public final class Reglages {
    private static List<Lecteur> lecteurs;

    private static SharedPreferences p(Context c) { return c.getApplicationContext().getSharedPreferences("reglages", Context.MODE_PRIVATE); }

    public static synchronized List<Lecteur> lecteurs(Context c) {
        if (lecteurs == null) {
            lecteurs = new ArrayList<>();
            try {
                JSONArray a = new JSONArray(p(c).getString("lecteurs", "[]"));
                for (int i = 0; i < a.length(); i++) lecteurs.add(Lecteur.depuis(a.getJSONObject(i)));
            } catch (JSONException ignored) { }
        }
        return new ArrayList<>(lecteurs);
    }

    public static synchronized Lecteur lecteur(Context c, String id) {
        for (Lecteur l : lecteurs(c)) if (l.id.equals(id)) return l;
        return null;
    }

    public static synchronized void enregistrer(Context c, List<Lecteur> liste) {
        JSONArray a = new JSONArray();
        for (Lecteur l : liste) a.put(l.json());
        p(c).edit().putString("lecteurs", a.toString()).apply();
        lecteurs = new ArrayList<>(liste);
        Fournisseur.racinesChangees(c);
        Destinations.publier(c);
    }

    public static synchronized void enregistrer(Context c, Lecteur l) {
        List<Lecteur> liste = lecteurs(c);
        boolean trouve = false;
        for (int i = 0; i < liste.size(); i++) if (liste.get(i).id.equals(l.id)) { liste.set(i, l); trouve = true; }
        if (!trouve) liste.add(l);
        enregistrer(c, liste);
    }

    public static synchronized void supprimer(Context c, String id) {
        List<Lecteur> liste = lecteurs(c);
        for (Iterator<Lecteur> it = liste.iterator(); it.hasNext(); ) {
            Lecteur l = it.next();
            if (l.id.equals(id)) { it.remove(); Comptes.supprimer(c, l); }
        }
        enregistrer(c, liste);
        Cles.supprimer(c, id);
    }

    public static boolean verrou(Context c) { return p(c).getBoolean("verrou", true); }
    public static void verrou(Context c, boolean v) { p(c).edit().putBoolean("verrou", v).apply(); }
    public static PlagesMaj maj(Context c) {
        PlagesMaj m = PlagesMaj.lire(p(c).getString("majPlages", ""));
        m.actives = p(c).getBoolean("majAuto", true);
        return m;
    }
    public static void maj(Context c, PlagesMaj m) { p(c).edit().putBoolean("majAuto", m.actives).putString("majPlages", m.ecrire()).apply(); }
    public static boolean wifiSeulement(Context c) { return p(c).getBoolean("wifi", false); }
    public static void wifiSeulement(Context c, boolean v) { p(c).edit().putBoolean("wifi", v).apply(); }
    public static int cacheMaxMo(Context c) { return p(c).getInt("cacheMo", 4096); }
    public static void cacheMaxMo(Context c, int v) { p(c).edit().putInt("cacheMo", Math.max(200, v)).apply(); }
    public static String tri(Context c) { return p(c).getString("tri", "nom"); }
    public static void tri(Context c, String v) { p(c).edit().putString("tri", v).apply(); }
    public static long valeur(Context c, String cle) { return p(c).getLong(cle, 0); }
    public static void valeur(Context c, String cle, long v) { p(c).edit().putLong(cle, v).apply(); }
    public static String texte(Context c, String cle) { return p(c).getString(cle, ""); }
    public static void texte(Context c, String cle, String v) { p(c).edit().putString(cle, v).apply(); }

    /** Nom de cet appareil dans l'historique, les verrous et la liste des PC (ex. « Mon-Telephone »). */
    public static String appareil(Context c) {
        String n = p(c).getString("appareil", "");
        if (n.isEmpty()) {
            try { n = Settings.Global.getString(c.getContentResolver(), Settings.Global.DEVICE_NAME); } catch (Exception ignored) { }
            if (n == null || n.trim().isEmpty()) n = Build.MODEL;
        }
        return Chemins.nomSur(n.trim().replace(' ', '-'));
    }

    public static String appareilSaisi(Context c) { return p(c).getString("appareil", ""); }
    public static void appareil(Context c, String v) { p(c).edit().putString("appareil", v.trim()).apply(); }
}
