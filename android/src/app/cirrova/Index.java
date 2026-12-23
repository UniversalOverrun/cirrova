package app.cirrova;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;

/**
 * Index des dossiers : chaque dossier listé est gardé en mémoire et réaffiché tout de suite,
 * puis relu en arrière-plan quand il a plus de « rafraîchissement » secondes (30 s par défaut),
 * comme l'index de l'appli Windows. Les fichiers en attente d'envoi y sont ajoutés.
 */
public final class Index {

    public static final class Element {
        public String chemin, nom;
        public boolean dossier, enAttente;
        public long taille, date;
        public String etag = "", erreurEnvoi;
    }

    private static final class Liste { long quand; List<Element> elements; }

    private static final Map<String, Liste> listes = new ConcurrentHashMap<>();
    private static final Set<String> enCours = ConcurrentHashMap.newKeySet();
    private static final ExecutorService fond = Executors.newFixedThreadPool(3);

    private static String cle(Lecteur l, String dossier) { return l.id + ":" + dossier; }

    public static boolean frais(Lecteur l, String dossier) {
        Liste x = listes.get(cle(l, dossier));
        return x != null && System.currentTimeMillis() - x.quand < l.rafraichissement * 1000L;
    }

    public static long heure(Lecteur l, String dossier) {
        Liste x = listes.get(cle(l, dossier));
        return x == null ? 0 : x.quand;
    }

    /** Contenu d'un dossier : depuis l'index s'il est frais (ou si forcer = false et qu'il existe), sinon relu. */
    public static List<Element> lister(Context c, Lecteur l, String dossier, boolean forcer) throws IOException {
        Liste x = listes.get(cle(l, dossier));
        if (x == null || forcer) x = relire(c, l, dossier);
        return fusionner(c, l, dossier, x.elements);
    }

    /** Ce que l'index connaît déjà (null si jamais lu). */
    public static List<Element> connu(Context c, Lecteur l, String dossier) {
        Liste x = listes.get(cle(l, dossier));
        return x == null ? null : fusionner(c, l, dossier, x.elements);
    }

    public static void relireEnFond(Context c, Lecteur l, String dossier, Runnable apres) {
        final String k = cle(l, dossier);
        if (!enCours.add(k)) return;
        final Context app = c.getApplicationContext();
        fond.execute(() -> {
            try { relire(app, l, dossier); }
            catch (IOException ex) {
                // hors connexion : on garde l'ancien contenu (sans réessayer en boucle) et on arrête l'attente
                Liste x = listes.get(k);
                if (x != null) x.quand = System.currentTimeMillis();
            }
            finally { enCours.remove(k); }
            if (apres != null) try { apres.run(); } catch (Exception ignored) { }
        });
    }

    private static Liste relire(Context c, Lecteur l, String dossier) throws IOException {
        List<Element> res = new ArrayList<>();
        Cloud s3 = l.client(c);
        if (dossier.isEmpty()) {
            List<String> b = l.tous() ? s3.buckets() : l.buckets();
            for (String nom : b) res.add(dossierElement(nom + "/"));
        } else {
            String bucket = Chemins.bucket(dossier), prefixe = Chemins.cle(dossier);
            S3.Liste sl = s3.lister(bucket, prefixe, true);
            for (String p : sl.prefixes) {
                if (prefixe.isEmpty() && (p.equals(Chemins.INTERNE + "/") || p.equals(Chemins.ANCIEN_INTERNE + "/"))) continue;
                if (p.equals(prefixe) || p.equals(prefixe + "/")) continue;
                res.add(dossierElement(bucket + "/" + p));
            }
            for (S3.Objet o : sl.objets) {
                if (o.cle.equals(prefixe)) continue;                 // marqueur du dossier lui-même
                if (o.dossier) { res.add(dossierElement(bucket + "/" + o.cle)); continue; }
                Element e = new Element();
                e.chemin = bucket + "/" + o.cle;
                e.nom = Chemins.nom(e.chemin);
                e.taille = o.taille;
                e.date = o.date;
                e.etag = o.etag;
                res.add(e);
            }
        }
        // dossiers en double (préfixe + marqueur)
        Map<String, Element> uniques = new LinkedHashMap<>();
        for (Element e : res) uniques.put(e.chemin, e);
        Liste x = new Liste();
        x.quand = System.currentTimeMillis();
        x.elements = new ArrayList<>(uniques.values());
        listes.put(cle(l, dossier), x);
        return x;
    }

    private static Element dossierElement(String chemin) {
        Element e = new Element();
        e.chemin = chemin;
        e.nom = Chemins.nom(chemin);
        e.dossier = true;
        return e;
    }

    /** Ajoute les fichiers en attente d'envoi (et les dossiers qui en contiennent). */
    private static List<Element> fusionner(Context c, Lecteur l, String dossier, List<Element> distants) {
        List<Element> res = new ArrayList<>();
        Map<String, Element> parChemin = new HashMap<>();
        for (Element d : distants) {
            Element e = copie(d);
            res.add(e);
            parChemin.put(e.chemin, e);
        }
        for (Base.Envoi env : Base.get(c).envois("lecteur=?", new String[]{l.id})) {
            if (!env.chemin.startsWith(dossier) || env.chemin.equals(dossier)) continue;
            String reste = env.chemin.substring(dossier.length());
            int slash = reste.indexOf('/');
            if (slash >= 0) {                                   // dans un sous-dossier
                String sous = dossier + reste.substring(0, slash + 1);
                Element e = parChemin.get(sous);
                if (e == null) { e = dossierElement(sous); res.add(e); parChemin.put(sous, e); }
                e.enAttente = true;
                continue;
            }
            Element e = parChemin.get(env.chemin);
            if (e == null) {
                e = new Element();
                e.chemin = env.chemin;
                e.nom = Chemins.nom(env.chemin);
                res.add(e);
                parChemin.put(e.chemin, e);
            }
            File f = new File(env.fichier);
            e.enAttente = true;
            e.taille = f.length();
            e.date = f.lastModified();
            e.erreurEnvoi = env.erreur;
        }
        return res;
    }

    private static Element copie(Element d) {
        Element e = new Element();
        e.chemin = d.chemin; e.nom = d.nom; e.dossier = d.dossier; e.taille = d.taille; e.date = d.date; e.etag = d.etag;
        return e;
    }

    /**
     * Un élément précis. Pour un fichier : d'après l'index du dossier parent, relu si besoin
     * (aJour = true : relu s'il a plus de « rafraîchissement » secondes). null s'il n'existe pas.
     */
    public static Element element(Context c, Lecteur l, String chemin, boolean aJour) throws IOException {
        if (Chemins.dossier(chemin)) return dossierElement(chemin);
        String parent = Chemins.parent(chemin);
        List<Element> liste = aJour && !frais(l, parent) ? lister(c, l, parent, true) : lister(c, l, parent, false);
        for (Element e : liste) if (e.chemin.equals(chemin)) return e;
        if (!aJour || frais(l, parent)) {
            // peut-être créé depuis la dernière lecture : on demande directement
            S3.Objet o = l.client(c).info(Chemins.bucket(chemin), Chemins.cle(chemin));
            if (o == null) return null;
            Element e = new Element();
            e.chemin = chemin; e.nom = Chemins.nom(chemin); e.taille = o.taille; e.date = o.date; e.etag = o.etag;
            return e;
        }
        return null;
    }

    public static void invalider(Lecteur l, String dossier) { listes.remove(cle(l, dossier)); }

    public static void invaliderLecteur(String id) {
        for (String k : new ArrayList<>(listes.keySet())) if (k.startsWith(id + ":")) listes.remove(k);
    }

    /** Recherche par nom dans tous les buckets du lecteur (pour la recherche de l'appli Fichiers). */
    public static List<Element> chercher(Context c, Lecteur l, String texte, int max) throws IOException {
        List<Element> res = new ArrayList<>();
        String t = texte.toLowerCase(Locale.ROOT);
        Cloud s3 = l.client(c);
        List<String> buckets = l.tous() ? s3.buckets() : l.buckets();
        for (String b : buckets) {
            for (S3.Objet o : s3.lister(b, "", false).objets) {
                String chemin = b + "/" + o.cle;
                if (Chemins.interne(chemin)) continue;
                if (!Chemins.nom(chemin).toLowerCase(Locale.ROOT).contains(t)) continue;
                Element e = o.dossier ? dossierElement(chemin) : new Element();
                if (!o.dossier) { e.chemin = chemin; e.nom = Chemins.nom(chemin); e.taille = o.taille; e.date = o.date; e.etag = o.etag; }
                res.add(e);
                if (res.size() >= max) return res;
            }
        }
        return res;
    }
}
