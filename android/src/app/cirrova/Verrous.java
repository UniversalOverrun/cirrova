package app.cirrova;

import android.content.Context;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Verrou entre appareils, compatible avec l'appli Windows. Chaque appareil publie la liste des fichiers qu'il utilise dans
 * .cirrova/verrous/NOM.json du bucket, renouvelée toutes les 2 minutes, expirée après 10. Un fichier utilisé ailleurs est
 * en lecture seule ici : il s'ouvre, mais ne peut être ni modifié, ni renommé, ni supprimé.
 * « Utilisé » sur ce téléphone = ouvert en écriture par une appli, ou modifié depuis moins de 5 minutes (comme sur PC).
 * Limite : deux appareils qui ouvrent le même fichier presque en même temps passent tous les deux ; le premier garde la main.
 */
public final class Verrous {
    private static final long DUREE = 10 * 60_000L, RENOUVELLEMENT = 2 * 60_000L, APRES_MODIFICATION = 5 * 60_000L;
    private static final int MAX_FICHIERS = 500;

    public static final class Verrou {
        public String fichier, pc, utilisateur;
        public long depuis, expire;
    }

    /** Un fichier utilisé sur ce téléphone. */
    private static final class Usage { int ouvertures; long depuis, modifie; }

    private static final class Publication { String signature; long quand; }

    /** Tout ce qui concerne un lecteur. Le contenu de « miens » et « publie » est protégé par synchronized(etat). */
    private static final class Etat {
        final Map<String, Usage> miens = new TreeMap<>();                              // chemin → usage
        final Map<String, Publication> publie = new HashMap<>();                       // bucket → dernière fiche envoyée
        final Map<String, List<Verrou>> autres = new ConcurrentHashMap<>();            // bucket → verrous des autres
        final Map<String, Long> lus = new ConcurrentHashMap<>();                       // bucket → dernière lecture
        final Map<String, String[]> fiches = new ConcurrentHashMap<>();                // objet → {etag, contenu}
        final Object publication = new Object();                                       // une seule publication à la fois
    }

    private static final Map<String, Etat> etats = new ConcurrentHashMap<>();
    private static final Set<String> alertes = ConcurrentHashMap.newKeySet();
    private static final ExecutorService lectures = Executors.newCachedThreadPool();
    public static volatile String derniereErreur;

    private static Etat de(Lecteur l) { return etats.computeIfAbsent(l.id, k -> new Etat()); }

    // ------------------------------------------------------------------ fichiers utilisés sur ce téléphone

    /** Fichier ouvert en écriture sur ce téléphone (via l'appli Fichiers ou une autre appli). */
    public static void ouvrir(Context c, Lecteur l, String chemin) {
        Etat e = de(l);
        synchronized (e) {
            Usage u = e.miens.get(chemin);
            if (u == null) { u = new Usage(); u.depuis = System.currentTimeMillis(); e.miens.put(chemin, u); }
            u.ouvertures++;
        }
        Moteur.tourVerrous(c);
    }

    public static void fermer(Context c, Lecteur l, String chemin, boolean modifie) {
        Etat e = de(l);
        synchronized (e) {
            Usage u = e.miens.get(chemin);
            if (u == null) return;
            u.ouvertures--;
            if (modifie) u.modifie = System.currentTimeMillis();
        }
        Moteur.tourVerrous(c);
    }

    /** Supprimé ou renommé : l'ancien nom ne doit pas rester verrouillé chez les autres. */
    public static void oublier(Context c, Lecteur l, String chemin) {
        Etat e = de(l);
        boolean change;
        synchronized (e) { change = e.miens.keySet().removeIf(k -> concerne(chemin, k)); }
        if (change) Moteur.tourVerrous(c);
    }

    /** « chemin » est ce fichier, ou un dossier qui le contient. */
    private static boolean concerne(String chemin, String fichier) {
        return Chemins.dossier(chemin) ? fichier.startsWith(chemin) : fichier.equals(chemin);
    }

    /** Retire ce qui n'est plus utilisé, renvoie le reste avec son heure de début. */
    private static TreeMap<String, Long> utilises(Context c, Lecteur l, Etat e) {
        Set<String> enAttente = new HashSet<>();
        for (Base.Envoi x : Base.get(c).envois("lecteur=?", new String[]{l.id})) enAttente.add(x.chemin);
        TreeMap<String, Long> res = new TreeMap<>();
        long t = System.currentTimeMillis();
        synchronized (e) {
            for (Iterator<Map.Entry<String, Usage>> it = e.miens.entrySet().iterator(); it.hasNext(); ) {
                Map.Entry<String, Usage> x = it.next();
                Usage u = x.getValue();
                // Modifié mais pas encore envoyé : les 5 minutes partent de l'envoi.
                if (u.modifie > 0 && enAttente.contains(x.getKey())) u.modifie = t;
                if (u.ouvertures <= 0 && t - u.modifie > APRES_MODIFICATION) { it.remove(); continue; }
                if (res.size() < MAX_FICHIERS) res.put(x.getKey(), u.depuis);
            }
        }
        return res;
    }

    public static List<String> miens(Lecteur l) {
        Etat e = de(l);
        synchronized (e) { return new ArrayList<>(e.miens.keySet()); }
    }

    // ------------------------------------------------------------------ fichiers utilisés ailleurs

    /** Ce téléphone utilisait-il le fichier avant l'autre ? C'est alors l'autre qui est bloqué. */
    private static boolean prioritaire(Context c, Lecteur l, Verrou v) {
        Etat e = de(l);
        synchronized (e) {
            Usage u = e.miens.get(v.fichier);
            return u != null && (u.depuis < v.depuis || (u.depuis == v.depuis && Reglages.appareil(c).compareTo(v.pc) < 0));
        }
    }

    /** Verrou d'un autre appareil sur ce fichier, ou sur un fichier de ce dossier (null si libre ou option désactivée). */
    public static Verrou bloque(Context c, Lecteur l, String chemin) {
        if (!Reglages.verrou(c)) return null;
        List<Verrou> a = de(l).autres.get(Chemins.bucket(chemin));
        if (a == null) return null;
        long t = System.currentTimeMillis();
        for (Verrou v : a) if (v.expire > t && concerne(chemin, v.fichier) && !prioritaire(c, l, v)) return v;
        return null;
    }

    /** Même chose, après avoir relu les verrous du bucket s'ils datent. Hors de l'écran seulement (réseau). */
    public static Verrou bloqueAJour(Context c, Lecteur l, String chemin) {
        if (!Reglages.verrou(c)) return null;
        final String bucket = Chemins.bucket(chemin);
        final Context app = c.getApplicationContext();
        Long lu = de(l).lus.get(bucket);
        if (lu == null || System.currentTimeMillis() - lu >= 30_000L) {
            // Réseau lent ou absent : on n'attend pas plus de 3 secondes, les verrous déjà connus restent valables.
            Future<?> f = lectures.submit(() -> { try { lire(app, l, bucket); } catch (IOException ex) { derniereErreur = S3.traduire(ex); } });
            try { f.get(3, TimeUnit.SECONDS); } catch (InterruptedException | ExecutionException | TimeoutException ignored) { }
        }
        return bloque(c, l, chemin);
    }

    /** Refuse de toucher à un fichier (ou à un dossier qui en contient un) utilisé sur un autre appareil. */
    public static void verifier(Context c, Lecteur l, String chemin) throws IOException {
        Verrou v = bloqueAJour(c, l, chemin);
        if (v != null) throw new IOException("« " + Chemins.nom(v.fichier) + " » est utilisé sur " + v.pc + " depuis " + Dates.heure(v.depuis)
                + " : il est en lecture seule ici. Il se libère quelques minutes après la dernière modification.");
    }

    public static List<Verrou> autres(Lecteur l) {
        List<Verrou> res = new ArrayList<>();
        long t = System.currentTimeMillis();
        for (List<Verrou> a : de(l).autres.values()) for (Verrou v : a) if (v.expire > t) res.add(v);
        Collections.sort(res, (x, y) -> x.fichier.compareTo(y.fichier));
        return res;
    }

    private static void prevenir(Context c, Lecteur l, Verrou v) {
        if (!alertes.add(v.fichier + "|" + v.pc + "|" + v.depuis)) return;
        App.alerte(c, "Fichier aussi utilisé sur " + v.pc,
                "« " + Chemins.nom(v.fichier) + " » est aussi utilisé sur " + v.pc + " (depuis " + Dates.heure(v.depuis) + "). " +
                (prioritaire(c, l, v) ? "Ce téléphone l'a ouvert en premier : il est en lecture seule sur l'autre."
                        : "L'autre appareil l'a ouvert en premier : il est en lecture seule ici. Enregistre tes changements sous un autre nom."));
    }

    // ------------------------------------------------------------------ échanges avec le cloud

    /** Un passage pour un lecteur : publie la fiche de ce téléphone si besoin, relit celles des autres. */
    public static void tour(Context c, Lecteur l, boolean lireAutres) {
        Etat e = de(l);
        boolean actif = Reglages.verrou(c);
        try {
            TreeMap<String, Long> utilises = actif ? utilises(c, l, e) : new TreeMap<>();
            publier(c, l, e, utilises);
            if (!actif) { e.autres.clear(); return; }
            if (lireAutres) {
                long periode = Math.max(l.rafraichissement, 30) * 1000L;
                List<String> buckets = Echanges.buckets(c, l);
                e.autres.keySet().retainAll(buckets);
                for (String b : buckets) {
                    Long lu = e.lus.get(b);
                    if (lu == null || System.currentTimeMillis() - lu >= periode) lire(c, l, b);
                }
                for (Verrou v : autres(l)) if (utilises.containsKey(v.fichier)) prevenir(c, l, v);
            }
            derniereErreur = null;
        } catch (IOException ex) { derniereErreur = S3.traduire(ex); }
    }

    private static String nomFiche(Context c) { return Chemins.INTERNE + "/verrous/" + Reglages.appareil(c) + ".json"; }

    /** Chaque fichier est signalé dans son propre bucket (début du chemin), quel que soit le mode du lecteur. */
    private static void publier(Context c, Lecteur l, Etat e, TreeMap<String, Long> utilises) throws IOException {
        synchronized (e.publication) {
            Set<String> buckets = new TreeSet<>();
            for (String f : utilises.keySet()) buckets.add(Chemins.bucket(f));
            Echanges.utiliser(l, buckets);
            buckets.addAll(e.publie.keySet());
            for (String b : buckets) publier(c, l, e, b, utilises);
        }
    }

    private static void publier(Context c, Lecteur l, Etat e, String bucket, TreeMap<String, Long> utilises) throws IOException {
        StringBuilder sig = new StringBuilder();
        JSONArray lignes = new JSONArray();
        long t = System.currentTimeMillis();
        Publication deja = e.publie.get(bucket);
        byte[] contenu;
        try {
            for (Map.Entry<String, Long> x : utilises.entrySet()) {
                if (!x.getKey().startsWith(bucket + "/")) continue;
                sig.append(x.getKey()).append('\n');
                lignes.put(new JSONObject().put("Fichier", x.getKey()).put("Depuis", Dates.isoUtc(x.getValue())));
            }
            if (lignes.length() == 0) {
                if (deja == null) return;
                l.client(c).supprimer(bucket, nomFiche(c), null);
                e.publie.remove(bucket);
                return;
            }
            if (deja != null && deja.signature.equals(sig.toString()) && t - deja.quand < RENOUVELLEMENT) return;
            contenu = new JSONObject()
                    .put("PC", Reglages.appareil(c)).put("Utilisateur", "Android").put("Cle", l.suffixeCle(c))
                    .put("MisAJour", Dates.isoUtc(t)).put("Expire", Dates.isoUtc(t + DUREE)).put("Fichiers", lignes)
                    .toString().replace("\\/", "/").getBytes(StandardCharsets.UTF_8);
        } catch (JSONException ex) { throw new IOException(ex); }
        l.client(c).ecrire(bucket, nomFiche(c), contenu, "application/json");
        Publication p = new Publication();
        p.signature = sig.toString();
        p.quand = t;
        e.publie.put(bucket, p);
    }

    /** Relit les fiches des autres appareils dans un bucket (seules celles qui ont changé sont téléchargées). */
    private static void lire(Context c, Lecteur l, String bucket) throws IOException {
        Etat e = de(l);
        List<Verrou> liste = new ArrayList<>();
        String moi = Reglages.appareil(c);
        long t = System.currentTimeMillis();
        Cloud s3 = l.client(c);
        for (S3.Objet o : s3.lister(bucket, Chemins.INTERNE + "/verrous/", false).objets) {
            if (!o.cle.endsWith(".json")) continue;
            String k = bucket + "/" + o.cle;
            String[] lu = e.fiches.get(k);
            if (lu == null || !lu[0].equals(o.etag)) {
                try { lu = new String[]{o.etag, new String(s3.lire(bucket, o.cle), StandardCharsets.UTF_8)}; }
                catch (S3.Erreur ex) { if (ex.http == 404) continue; throw ex; }   // retirée entre-temps
                e.fiches.put(k, lu);
            }
            liste.addAll(analyser(lu[1], moi, t));
        }
        List<Verrou> avant = e.autres.put(bucket, liste);
        e.lus.put(bucket, System.currentTimeMillis());

        // Les cadenas de l'appli Fichiers se mettent à jour tout seuls.
        Set<String> changes = noms(avant);
        for (String f : noms(liste)) if (!changes.remove(f)) changes.add(f);
        Set<String> dossiers = new HashSet<>();
        for (String f : changes) dossiers.add(Chemins.parent(f));
        for (String d : dossiers) Fournisseur.notifier(c, l, d);
    }

    private static Set<String> noms(List<Verrou> l) {
        Set<String> res = new HashSet<>();
        if (l != null) for (Verrou v : l) res.add(v.fichier);
        return res;
    }

    private static List<Verrou> analyser(String texte, String moi, long maintenant) {
        List<Verrou> res = new ArrayList<>();
        try {
            JSONObject f = new JSONObject(texte.startsWith("\uFEFF") ? texte.substring(1) : texte);
            long expire = Dates.lire(f.optString("Expire"));
            String pc = f.optString("PC");
            JSONArray fs = f.optJSONArray("Fichiers");
            if (expire <= maintenant || pc.equalsIgnoreCase(moi) || fs == null) return res;
            for (int i = 0; i < fs.length(); i++) {
                JSONObject x = fs.getJSONObject(i);
                Verrou v = new Verrou();
                v.fichier = x.optString("Fichier");
                v.depuis = Dates.lire(x.optString("Depuis"));
                v.pc = pc;
                v.utilisateur = f.optString("Utilisateur");
                v.expire = expire;
                res.add(v);
            }
        } catch (JSONException ignored) { }   // fiche à moitié écrite : relue au prochain passage
        return res;
    }

    /** Retire les fiches de ce téléphone (option désactivée). */
    public static void toutRetirer(Context c) {
        for (Lecteur l : Reglages.lecteurs(c)) {
            Etat e = de(l);
            synchronized (e) { e.miens.clear(); }
            tour(c, l, false);
        }
    }
}
