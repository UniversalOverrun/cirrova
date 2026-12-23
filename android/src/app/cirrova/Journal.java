package app.cirrova;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.*;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Historique de synchro, au même format que celui de l'appli Windows (une ligne JSON par événement, comme rclone).
 * Sur le téléphone, chaque ligne garde le chemin complet, bucket compris : changer le réglage du lecteur ne fausse rien.
 * Dans le cloud, un fichier par jour et par lecteur : .cirrova/journal/APPAREIL/LECTEUR_JOUR.log. Chaque bucket ne reçoit que
 * les événements de ses propres fichiers, avec des chemins relatifs au bucket.
 */
public final class Journal {
    private static final int JOURS_GARDES = 45;
    private static final String ATTENTE = "attente|";   // + lecteur : nombre d'événements pas encore envoyés
    private static final String DISTANT = Chemins.INTERNE + "/journal/";

    public static final class Evenement {
        public long date;
        /** « fichier » : chemin complet « bucket/dossier/fichier » ("" si l'événement ne concerne pas un fichier). */
        public String temps, niveau, pc, action, fichier, detail;
        public boolean erreur;
    }

    private static final Map<String, Long> dernierEnvoi = new HashMap<>();
    private static final Set<String> convertis = new HashSet<>();
    private static final Object publication = new Object();

    private static File dossier(Context c, Lecteur l) { return creer(new File(new File(c.getFilesDir(), "journal"), l.id)); }
    private static File dossierCommun(Context c, Lecteur l) { return creer(new File(new File(c.getFilesDir(), "journal-commun"), l.id)); }
    private static File creer(File d) { d.mkdirs(); return d; }
    private static SharedPreferences memoire(Context c) { return c.getSharedPreferences("journal-envoye", Context.MODE_PRIVATE); }

    /** Nom de dossier local d'un bucket (réversible). */
    private static String coder(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (UnsupportedEncodingException e) { throw new RuntimeException(e); }
    }
    private static String decoder(String s) {
        try { return URLDecoder.decode(s, "UTF-8"); } catch (UnsupportedEncodingException e) { throw new RuntimeException(e); }
    }

    // ------------------------------------------------------------------ journal de ce téléphone

    /** Note une action et programme son envoi aux autres appareils. */
    public static void noter(Context c, Lecteur l, boolean erreur, String msg, String chemin) {
        noterEnvoi(c, l, erreur, msg, chemin);
        JournalJob.bientot(c);
    }

    /** Pour la file d'envoi des fichiers, qui publie l'historique elle-même une fois vide. */
    static synchronized void noterEnvoi(Context c, Lecteur l, boolean erreur, String msg, String chemin) {
        convertir(c, l);
        String objet = chemin == null ? "" : chemin.endsWith("/") ? chemin.substring(0, chemin.length() - 1) : chemin;
        ecrireLigne(new File(dossier(c, l), "evenements-" + new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date()) + ".log"),
                Dates.isoLocal(System.currentTimeMillis()), erreur ? "error" : "info", msg, objet);
        SharedPreferences p = memoire(c);
        p.edit().putLong(ATTENTE + l.id, p.getLong(ATTENTE + l.id, 0) + 1).apply();
    }

    private static String ligne(String temps, String niveau, String msg, String objet) {
        try {
            return new JSONObject().put("time", temps).put("level", niveau).put("msg", msg).put("object", objet).toString().replace("\\/", "/") + "\n";
        } catch (JSONException e) { throw new RuntimeException(e); }
    }

    private static void ecrireLigne(File f, String temps, String niveau, String msg, String objet) {
        try (Writer w = new OutputStreamWriter(new FileOutputStream(f, true), StandardCharsets.UTF_8)) { w.write(ligne(temps, niveau, msg, objet)); }
        catch (IOException ignored) { }
    }

    /**
     * Journaux « android-JOUR.log » de la 0.2.0 : chemins sans bucket quand le lecteur n'en montrait qu'un. Convertis une
     * fois, avant tout changement de réglage. Leur copie dans le cloud est retirée quand les nouveaux journaux y sont.
     */
    public static synchronized void convertir(Context c, Lecteur l) {
        if (!convertis.add(l.id)) return;
        File[] fs = dossier(c, l).listFiles((d, n) -> n.startsWith("android-") && n.endsWith(".log"));
        if (fs == null || fs.length == 0) return;
        for (File f : fs) {
            File cible = new File(f.getParentFile(), "evenements-" + f.getName().substring("android-".length()));
            for (Evenement e : lireFichier(f, "", 0)) {
                String objet = e.fichier.isEmpty() || l.tous() || l.multi() ? e.fichier : l.buckets().get(0) + "/" + e.fichier;
                ecrireLigne(cible, e.temps, e.niveau, e.detail, objet);
            }
            f.delete();
        }
        if (l.bucketJournal() != null) memoire(c).edit().putString("anciens|" + l.id, l.bucketJournal()).apply();
        effacer(new File(c.getFilesDir(), "journal-partage"));
    }

    static void effacer(File f) {
        File[] fs = f.listFiles();
        if (fs != null) for (File x : fs) effacer(x);
        f.delete();
    }

    private static synchronized List<Evenement> lireLocal(Context c, Lecteur l, long depuis) {
        convertir(c, l);
        List<Evenement> res = new ArrayList<>();
        File[] fs = dossier(c, l).listFiles((d, n) -> n.endsWith(".log"));
        if (fs == null) return res;
        Arrays.sort(fs);
        for (File f : fs) for (Evenement e : lireFichier(f, Reglages.appareil(c), depuis))
            if (e.fichier.isEmpty() || l.montre(Chemins.bucket(e.fichier))) res.add(e);
        return res;
    }

    // ------------------------------------------------------------------ envoi

    /** Envoie dans le cloud les jours qui ont changé (au plus toutes les 5 minutes, sauf forcer). null si tout va bien, sinon l'erreur. */
    public static String publier(Context c, Lecteur l, boolean forcer) {
        synchronized (publication) {
            long t = System.currentTimeMillis();
            Long d = dernierEnvoi.get(l.id);
            if (!forcer && d != null && t - d < 5 * 60_000L) return null;
            dernierEnvoi.put(l.id, t);
            long avant = memoire(c).getLong(ATTENTE + l.id, 0);
            String erreur = publier(c, l, t);
            // Une action notée pendant l'envoi reste en attente.
            if (erreur == null) synchronized (Journal.class) {
                if (memoire(c).getLong(ATTENTE + l.id, 0) == avant) memoire(c).edit().remove(ATTENTE + l.id).apply();
            }
            return erreur;
        }
    }

    /** Des actions de ce téléphone ne sont pas encore dans le cloud. */
    static boolean enAttente(Context c) {
        for (Lecteur l : Reglages.lecteurs(c)) if (memoire(c).contains(ATTENTE + l.id)) return true;
        return false;
    }

    /** Envoie ce qui est en attente. Faux s'il faut recommencer plus tard. */
    static boolean publierEnAttente(Context c) {
        boolean ok = true;
        for (Lecteur l : Reglages.lecteurs(c))
            if (memoire(c).contains(ATTENTE + l.id) && publier(c, l, true) != null) ok = false;
        return ok;
    }

    private static String publier(Context c, Lecteur l, long t) {
        long limite = t - JOURS_GARDES * 86400_000L;
        List<Evenement> evenements = lireLocal(c, l, limite);
        Set<String> utilises = new HashSet<>();
        for (Evenement e : evenements) if (!e.fichier.isEmpty()) utilises.add(Chemins.bucket(e.fichier));
        Echanges.utiliser(l, utilises);
        List<String> buckets = Echanges.buckets(c, l);
        if (buckets.isEmpty()) return Echanges.erreur(l);
        try {
            for (String b : buckets) publier(c, l, b, evenements, limite);
            retirerAnciens(c, l);
            return null;
        } catch (IOException e) { return S3.traduire(e); }
    }

    private static String jourUtc(long ms) { return Dates.isoUtc(ms).substring(0, 10); }

    private static void publier(Context c, Lecteur l, String bucket, List<Evenement> evenements, long limite) throws IOException {
        TreeMap<String, StringBuilder> jours = new TreeMap<>();
        for (Evenement e : evenements) {
            if (!e.fichier.startsWith(bucket + "/")) continue;
            jours.computeIfAbsent(jourUtc(e.date), k -> new StringBuilder())
                 .append(ligne(e.temps, e.niveau, e.detail, e.fichier.substring(bucket.length() + 1)));
        }
        Cloud s3 = l.client(c);
        SharedPreferences p = memoire(c);
        String base = Reglages.appareil(c) + "/" + l.id + "_", memo = bucket + "/" + base;
        for (Map.Entry<String, StringBuilder> x : jours.entrySet()) {
            byte[] contenu = x.getValue().toString().getBytes(StandardCharsets.UTF_8);
            String empreinte = S3.sha256Hex(contenu);
            if (empreinte.equals(p.getString(memo + x.getKey(), null))) continue;
            s3.ecrire(bucket, DISTANT + base + x.getKey() + ".log", contenu, "text/plain");
            p.edit().putString(memo + x.getKey(), empreinte).apply();
        }
        // Jours trop anciens : retirés du cloud, comme sur PC.
        for (String k : p.getAll().keySet()) {
            if (!k.startsWith(memo) || k.substring(memo.length()).compareTo(jourUtc(limite)) >= 0) continue;
            s3.supprimer(bucket, DISTANT + base + k.substring(memo.length()) + ".log", null);
            p.edit().remove(k).apply();
        }
    }

    private static void retirerAnciens(Context c, Lecteur l) throws IOException {
        String bucket = memoire(c).getString("anciens|" + l.id, null);
        if (bucket == null) return;
        Cloud s3 = l.client(c);
        for (S3.Objet o : s3.lister(bucket, DISTANT + Reglages.appareil(c) + "/android-", false).objets) s3.supprimer(bucket, o.cle, null);
        memoire(c).edit().remove("anciens|" + l.id).apply();
    }

    // ------------------------------------------------------------------ lecture

    /** Recopie les journaux des autres appareils. Renvoie les appareils trouvés, ou lève l'erreur. */
    public static List<String> recupererTous(Context c, Lecteur l) throws IOException {
        TreeSet<String> pcs = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        String moi = Reglages.appareil(c);
        long limite = System.currentTimeMillis() - JOURS_GARDES * 86400_000L;
        List<String> buckets = Echanges.buckets(c, l);
        if (buckets.isEmpty()) throw new IOException(Echanges.erreur(l));
        Cloud s3 = l.client(c);
        for (String b : buckets) {
            File db = creer(new File(dossierCommun(c, l), coder(b)));
            Set<File> gardes = new HashSet<>();
            for (S3.Objet o : s3.lister(b, DISTANT, false).objets) {
                String reste = o.cle.substring(DISTANT.length());
                int i = reste.indexOf('/');
                if (i <= 0 || !reste.endsWith(".log") || reste.indexOf('/', i + 1) >= 0) continue;
                String pc = reste.substring(0, i);
                pcs.add(pc);
                if (pc.equalsIgnoreCase(moi) || o.date < limite) continue;
                File local = new File(creer(new File(db, coder(pc))), coder(reste.substring(i + 1)));
                gardes.add(local);
                if (local.exists() && local.length() == o.taille && local.lastModified() == o.date) continue;
                try (OutputStream out = new FileOutputStream(local)) { s3.telecharger(b, o.cle, null, out, null); }
                catch (S3.Erreur e) { local.delete(); if (e.http != 404) throw e; }
                catch (IOException e) { local.delete(); throw e; }
                local.setLastModified(o.date);
            }
            // Remplacés ou retirés par leur appareil : ne pas les montrer en double.
            File[] ds = db.listFiles();
            if (ds != null) for (File d : ds) {
                File[] fs = d.listFiles();
                if (fs != null) for (File f : fs) if (!gardes.contains(f)) f.delete();
            }
        }
        return new ArrayList<>(pcs);
    }

    public static List<Evenement> lire(Context c, Lecteur l, boolean tousLesPc, int jours) {
        long depuis = System.currentTimeMillis() - jours * 86400_000L;
        List<Evenement> res = lireLocal(c, l, depuis);
        if (tousLesPc) {
            Set<String> vus = new HashSet<>();   // « Lecteur monté » est écrit dans plusieurs buckets
            File[] buckets = dossierCommun(c, l).listFiles();
            if (buckets != null) for (File db : buckets) {
                String b = decoder(db.getName());
                File[] pcs = l.montre(b) ? db.listFiles() : null;
                if (pcs != null) for (File d : pcs) {
                    String pc = decoder(d.getName());
                    File[] fs = pc.equalsIgnoreCase(Reglages.appareil(c)) ? null : d.listFiles();
                    if (fs != null) for (File f : fs) for (Evenement e : lireFichier(f, pc, depuis)) {
                        if (!e.fichier.isEmpty() && !((l.tous() || l.multi()) && e.fichier.startsWith(b + "/"))) e.fichier = b + "/" + e.fichier;
                        if (vus.add(pc + "|" + e.date + "|" + e.fichier + "|" + e.detail)) res.add(e);
                    }
                }
            }
        }
        Collections.sort(res, (a, b) -> Long.compare(b.date, a.date));
        return res;
    }

    private static List<Evenement> lireFichier(File f, String pc, long depuis) {
        List<Evenement> res = new ArrayList<>();
        if (f.lastModified() < depuis) return res;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String ligne;
            while ((ligne = r.readLine()) != null) {
                Evenement e = analyser(pc, ligne);
                if (e != null && e.date >= depuis) res.add(e);
            }
        } catch (IOException ignored) { }
        return res;
    }

    /** Mêmes règles que Journal.Analyser de l'appli Windows. */
    private static Evenement analyser(String pc, String ligne) {
        if (!ligne.startsWith("{")) return null;
        try {
            JSONObject o = new JSONObject(ligne);
            String msg = o.optString("msg", ""), min = msg.toLowerCase(Locale.ROOT), niveau = o.optString("level", ""), objet = o.optString("object", "");
            if (min.startsWith("symlinks not supported without the --links flag")) return null;
            String action =
                niveau.equalsIgnoreCase("error") ? "Erreur" :
                msg.startsWith("Directory created") ? "Dossier créé" :
                msg.startsWith("Directory deleted") ? "Dossier supprimé" :
                msg.startsWith("Directory renamed") ? "Dossier renommé" :
                min.contains("upload succeeded") ? "Envoyé" :
                min.contains("copied (new)") ? "Ajouté" :
                min.contains("copied (replaced") ? "Modifié" :
                msg.contains("Deleted") ? "Supprimé" :
                msg.contains("Moved") || msg.contains("Renamed") ? "Renommé / déplacé" :
                min.contains("mounting") ? "Lecteur monté" : null;
            if (action == null) return null;
            if (objet.isEmpty()) {
                int i = msg.indexOf(": ");
                if (i > 0 && !action.equals("Lecteur monté") && !action.equals("Erreur")) objet = msg.substring(0, i);
            }
            Evenement e = new Evenement();
            e.temps = o.optString("time", "");
            e.date = Dates.lire(e.temps);
            e.niveau = niveau; e.pc = pc; e.action = action; e.fichier = objet; e.detail = msg; e.erreur = action.equals("Erreur");
            return e;
        } catch (JSONException ex) { return null; }
    }
}
