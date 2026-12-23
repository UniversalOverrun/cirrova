package app.cirrova;

import android.content.Context;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.json.JSONException;
import org.json.JSONObject;

/** Fiche de chaque appareil (.cirrova/pc/NOM.json de chaque bucket partagé), lue par la fenêtre d'état de l'appli Windows. */
public final class Presence {
    public static final class Fiche { public String pc, utilisateur, version, cle; public long vu; boolean telephone() { return version.endsWith("Android"); } }

    private static final Map<String, String> erreurs = new ConcurrentHashMap<>();

    /** Pourquoi ce téléphone n'a pas pu se signaler aux autres (null si tout va bien). */
    public static String derniereErreur(Lecteur l) { return erreurs.get(l.id); }

    private static long derniere;

    /** Signale ce téléphone sur tous ses lecteurs, en tâche de fond, si ce n'est pas déjà fait depuis « delai » millisecondes. */
    public static synchronized void signaler(Context c, long delai) {
        long t = System.currentTimeMillis();
        if (t - derniere < delai) return;
        derniere = t;
        final Context app = c.getApplicationContext();
        new Thread(() -> { if (!publierTous(app)) echec(); }, "presence").start();
    }

    /** Échec (réseau coupé…) : nouvel essai une minute plus tard si l'appli sert encore. */
    private static synchronized void echec() { derniere = System.currentTimeMillis() - Moteur.FICHE + 60_000L; }

    /** Tous les lecteurs en même temps : un cloud lent ou injoignable ne retarde pas les autres. Vrai si tout est parti. */
    static boolean publierTous(Context c) {
        List<Lecteur> lecteurs = Reglages.lecteurs(c);
        List<Thread> fils = new ArrayList<>();
        for (Lecteur l : lecteurs) { Thread f = new Thread(() -> publier(c, l), "presence-" + l.id); f.start(); fils.add(f); }
        boolean ok = true;
        try { for (Thread f : fils) f.join(); } catch (InterruptedException e) { return false; }
        for (Lecteur l : lecteurs) ok &= derniereErreur(l) == null;
        return ok;
    }

    /** Signale ce téléphone dans chaque bucket partagé du lecteur. */
    public static void publier(Context c, Lecteur l) {
        List<String> buckets = Echanges.buckets(c, l);
        String erreur = buckets.isEmpty() ? Echanges.erreur(l) : null;
        try {
            byte[] fiche = new JSONObject().put("PC", Reglages.appareil(c)).put("Utilisateur", "Android")
                    .put("Version", App.version(c) + " Android").put("Cle", l.suffixeCle(c)).put("Vu", Dates.isoUtc(System.currentTimeMillis()))
                    .toString().getBytes(StandardCharsets.UTF_8);
            for (String b : buckets) {
                try { l.client(c).ecrire(b, Chemins.INTERNE + "/pc/" + Reglages.appareil(c) + ".json", fiche, "application/json"); }
                catch (IOException e) { erreur = S3.traduire(e); }
            }
        } catch (JSONException e) { erreur = e.getMessage(); }
        if (erreur == null) erreurs.remove(l.id); else erreurs.put(l.id, erreur);
    }

    /** Appareils vus dans les buckets du lecteur : la fiche la plus récente de chacun. */
    public static List<Fiche> lire(Context c, Lecteur l) throws IOException {
        TreeMap<String, Fiche> res = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        List<String> buckets = Echanges.buckets(c, l);
        if (buckets.isEmpty()) throw new IOException(Echanges.erreur(l));
        Cloud s3 = l.client(c);
        for (String b : buckets) for (S3.Objet o : s3.lister(b, Chemins.INTERNE + "/pc/", false).objets) {
            if (!o.cle.endsWith(".json")) continue;
            try {
                String t = new String(s3.lire(b, o.cle), StandardCharsets.UTF_8);
                JSONObject j = new JSONObject(t.startsWith("\uFEFF") ? t.substring(1) : t);
                Fiche f = new Fiche();
                f.pc = j.optString("PC"); f.utilisateur = j.optString("Utilisateur"); f.version = j.optString("Version");
                f.cle = j.optString("Cle"); f.vu = Dates.lire(j.optString("Vu"));
                Fiche deja = res.get(f.pc);
                if (deja == null || deja.vu < f.vu) res.put(f.pc, f);
            } catch (JSONException | IOException ignored) { }
        }
        return new ArrayList<>(res.values());
    }
}
