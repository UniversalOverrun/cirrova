package app.cirrova;

import android.content.Context;
import java.io.*;
import java.util.*;

/**
 * Copies locales des fichiers du cloud (dossier privé de l'appli). Un fichier en attente d'envoi
 * ou ouvert n'est jamais effacé ; au-delà de la taille max., les plus anciens sont retirés.
 */
public final class Cache {

    public static File dossier(Context c) {
        File d = new File(c.getFilesDir(), "fichiers");
        d.mkdirs();
        return d;
    }

    /** Emplacement local d'un fichier du cloud (nom haché : aucun souci de caractères ou de « .. »). */
    public static File fichier(Context c, String lecteur, String chemin) {
        File d = new File(dossier(c), lecteur);
        d.mkdirs();
        String nom = Chemins.nom(chemin);
        int i = nom.lastIndexOf('.');
        String ext = i > 0 && nom.length() - i <= 8 ? Chemins.nomSur(nom.substring(i)) : "";
        return new File(d, S3.sha256Hex(chemin.getBytes(java.nio.charset.StandardCharsets.UTF_8)).substring(0, 32) + ext.replace('_', '.'));
    }

    /** Copie locale à jour, ou null s'il faut la télécharger. */
    public static File aJour(Context c, Lecteur l, String chemin, Index.Element distant) {
        Base b = Base.get(c);
        Base.Envoi e = b.envoi(l.id, chemin);
        if (e != null) {                       // modifié ici, pas encore envoyé : c'est la version la plus récente
            File f = new File(e.fichier);
            if (f.exists()) return f;
        }
        Base.EntreeCache ec = b.cache(l.id, chemin);
        if (ec == null) return null;
        File f = new File(ec.fichier);
        if (!f.exists()) { b.oublierCache(l.id, chemin); return null; }
        if (distant != null) {
            boolean memeEtag = !ec.etag.isEmpty() && !distant.etag.isEmpty() && ec.etag.equals(distant.etag);
            boolean memeTaille = f.length() == distant.taille;
            if (!memeEtag && !(distant.etag.isEmpty() && memeTaille)) return null;
        }
        b.toucher(l.id, chemin);
        return f;
    }

    /** Copie locale, téléchargée si besoin (avec avancement et annulation). */
    public static File obtenir(Context c, Lecteur l, String chemin, S3.Progression prog) throws IOException {
        Index.Element distant = Index.element(c, l, chemin, true);
        File f = aJour(c, l, chemin, distant);
        if (f != null) return f;
        if (distant == null) throw new FileNotFoundException("Fichier introuvable dans le cloud : " + Chemins.nom(chemin));
        File cible = fichier(c, l.id, chemin);
        File temp = new File(cible.getPath() + ".partiel");
        String etag;
        try (OutputStream o = new BufferedOutputStream(new FileOutputStream(temp), 1 << 18)) {
            etag = l.client(c).telecharger(Chemins.bucket(chemin), Chemins.cle(chemin), null, o, prog);
        } catch (IOException ex) {
            temp.delete();
            throw ex;
        }
        if (cible.exists() && !cible.delete()) throw new IOException("Impossible de remplacer la copie locale");
        if (!temp.renameTo(cible)) throw new IOException("Impossible d'enregistrer la copie locale");
        Base.get(c).cache(l.id, chemin, cible.getPath(), etag.isEmpty() ? distant.etag : etag, cible.length());
        elaguerPlusTard(c);
        return cible;
    }

    public static boolean present(Context c, Lecteur l, String chemin, Index.Element distant) {
        return aJour(c, l, chemin, distant) != null;
    }

    public static void oublier(Context c, String lecteur, String chemin) {
        Base b = Base.get(c);
        Base.EntreeCache ec = b.cache(lecteur, chemin);
        if (ec != null && !Fournisseur.ouvert(lecteur, chemin)) new File(ec.fichier).delete();
        b.oublierCache(lecteur, chemin);
    }

    /**
     * Un fichier change de chemin : sa copie locale et son envoi en attente suivent. La copie est vraiment déplacée, sinon un
     * nouveau fichier créé sous l'ancien nom écraserait celle qui attend d'être envoyée.
     */
    public static void renommer(Context c, String lecteur, String ancien, String nouveau) throws IOException {
        Base b = Base.get(c);
        Base.EntreeCache ec = b.cache(lecteur, ancien);
        Base.Envoi env = b.envoi(lecteur, ancien);
        if (ec == null && env == null) return;
        File source = new File(env != null ? env.fichier : ec.fichier), cible = fichier(c, lecteur, nouveau);
        if (source.exists() && !source.equals(cible)) {
            cible.delete();
            if (!source.renameTo(cible)) throw new IOException("Impossible de déplacer la copie locale");
        }
        if (env != null) b.renommerEnvoi(lecteur, ancien, nouveau, cible.getPath());
        if (ec == null) return;
        b.oublierCache(lecteur, ancien);
        if (env == null || ec.fichier.equals(env.fichier)) b.cache(lecteur, nouveau, cible.getPath(), ec.etag, ec.taille);
        else new File(ec.fichier).delete();
    }

    public static long utilise(Context c) {
        long t = 0;
        for (Base.EntreeCache e : Base.get(c).toutLeCache()) t += new File(e.fichier).length();
        for (Base.Envoi e : Base.get(c).tousLesEnvois()) if (Base.get(c).cache(e.lecteur, e.chemin) == null) t += new File(e.fichier).length();
        return t;
    }

    private static volatile long dernierElagage;

    public static void elaguerPlusTard(Context c) {
        if (System.currentTimeMillis() - dernierElagage < 30000) return;
        dernierElagage = System.currentTimeMillis();
        final Context app = c.getApplicationContext();
        new Thread(() -> elaguer(app, Reglages.cacheMaxMo(app) * 1024L * 1024L), "elagage").start();
    }

    /** Efface les copies les plus anciennes jusqu'à repasser sous la limite. Renvoie la place libérée. */
    public static synchronized long elaguer(Context c, long limite) {
        Base b = Base.get(c);
        Set<String> enAttente = new HashSet<>();
        for (Base.Envoi e : b.tousLesEnvois()) enAttente.add(e.fichier);
        List<Base.EntreeCache> tout = b.toutLeCache();   // du plus ancien au plus récent
        long total = 0;
        for (Base.EntreeCache e : tout) total += new File(e.fichier).length();
        long libere = 0;
        for (Base.EntreeCache e : tout) {
            if (total <= limite) break;
            if (enAttente.contains(e.fichier) || Fournisseur.ouvert(e.lecteur, e.chemin)) continue;
            File f = new File(e.fichier);
            long n = f.length();
            if (f.delete() || !f.exists()) { total -= n; libere += n; b.oublierCache(e.lecteur, e.chemin); }
        }
        return libere;
    }

    /** Fichiers orphelins (envois annulés, téléchargements interrompus). */
    public static void nettoyer(Context c) {
        Base b = Base.get(c);
        Set<String> connus = new HashSet<>();
        for (Base.EntreeCache e : b.toutLeCache()) connus.add(e.fichier);
        for (Base.Envoi e : b.tousLesEnvois()) connus.add(e.fichier);
        File[] lecteurs = dossier(c).listFiles();
        if (lecteurs == null) return;
        long ilYaUneHeure = System.currentTimeMillis() - 3600_000L;
        for (File d : lecteurs) {
            File[] fs = d.listFiles();
            if (fs == null) continue;
            for (File f : fs) if (!connus.contains(f.getPath()) && f.lastModified() < ilYaUneHeure) f.delete();
        }
    }
}
