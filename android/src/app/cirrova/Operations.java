package app.cirrova;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.util.*;

/** Créer, supprimer, renommer, déplacer, copier : utilisé par l'appli et par l'appli Fichiers. */
public final class Operations {

    public static String nomValide(String nom) throws IOException {
        String n = nom == null ? "" : nom.trim();
        if (n.isEmpty() || n.equals(".") || n.equals("..") || n.contains("/")) throw new IOException("Nom invalide : « " + nom + " »");
        return n;
    }

    /** Nom libre dans un dossier : « photo.jpg », sinon « photo (1).jpg »… */
    public static String nomLibre(Context c, Lecteur l, String dossier, String nom, boolean estDossier) throws IOException {
        Set<String> pris = new HashSet<>();
        for (Index.Element e : Index.lister(c, l, dossier, !Index.frais(l, dossier))) pris.add(e.nom.toLowerCase(Locale.ROOT));
        if (!pris.contains(nom.toLowerCase(Locale.ROOT))) return nom;
        int p = estDossier ? -1 : nom.lastIndexOf('.');
        String base = p > 0 ? nom.substring(0, p) : nom, ext = p > 0 ? nom.substring(p) : "";
        for (int i = 1; ; i++) {
            String n = base + " (" + i + ")" + ext;
            if (!pris.contains(n.toLowerCase(Locale.ROOT))) return n;
        }
    }

    public static String creerDossier(Context c, Lecteur l, String parent, String nom) throws IOException {
        if (parent.isEmpty()) throw new IOException("Crée les buckets dans la console de ton fournisseur.");
        String chemin = parent + nomLibre(c, l, parent, nomValide(nom), true) + "/";
        l.client(c).ecrire(Chemins.bucket(chemin), Chemins.cle(chemin), new byte[0], "application/x-directory");
        Journal.noter(c, l, false, "Directory created", chemin);
        Index.invalider(l, parent);
        Fournisseur.notifier(c, l, parent);
        return chemin;
    }

    /** Fichier vide créé localement puis envoyé (l'appli qui l'a créé l'écrit ensuite). */
    public static String creerFichier(Context c, Lecteur l, String parent, String nom) throws IOException {
        if (parent.isEmpty()) throw new IOException("Choisis d'abord un bucket.");
        String chemin = parent + nomLibre(c, l, parent, nomValide(nom), false);
        File f = Cache.fichier(c, l.id, chemin);
        if (f.exists()) f.delete();
        if (!f.createNewFile()) throw new IOException("Impossible de créer le fichier local");
        Envois.ajouter(c, l, chemin, f, true);
        return chemin;
    }

    public static void supprimer(Context c, Lecteur l, String chemin) throws IOException {
        if (Chemins.cle(chemin).isEmpty()) throw new IOException("Un bucket ne se supprime pas depuis l'appli.");
        Verrous.verifier(c, l, chemin);
        Cloud s3 = l.client(c);
        Base b = Base.get(c);
        if (Chemins.dossier(chemin)) {
            String bucket = Chemins.bucket(chemin);
            List<S3.Objet> objets = s3.lister(bucket, Chemins.cle(chemin), false).objets;
            boolean entier = s3.vraisDossiers();
            if (entier) s3.supprimer(bucket, Chemins.cle(chemin), null);
            for (S3.Objet o : objets) {
                String ch = bucket + "/" + o.cle;
                if (!entier) s3.supprimer(bucket, o.cle, null);
                Cache.oublier(c, l.id, ch);
                if (!o.dossier) Journal.noter(c, l, false, "Deleted", ch);
            }
            for (Base.Envoi e : b.envois("lecteur=?", new String[]{l.id}))
                if (e.chemin.startsWith(chemin)) { b.annulerEnvoi(l.id, e.chemin); new File(e.fichier).delete(); }
            Journal.noter(c, l, false, "Directory deleted", chemin);
            Index.invaliderLecteur(l.id);
        } else {
            Base.Envoi e = b.envoi(l.id, chemin);
            if (e != null) b.annulerEnvoi(l.id, chemin);
            s3.supprimer(Chemins.bucket(chemin), Chemins.cle(chemin), null);
            Cache.oublier(c, l.id, chemin);
            if (e != null) new File(e.fichier).delete();
            Journal.noter(c, l, false, "Deleted", chemin);
            Index.invalider(l, Chemins.parent(chemin));
        }
        Verrous.oublier(c, l, chemin);
        Fournisseur.notifier(c, l, Chemins.parent(chemin));
    }

    /** Renomme ou déplace (dans le même lecteur). Renvoie le nouveau chemin. */
    public static String deplacer(Context c, Lecteur l, String de, String versDossier, String nouveauNom) throws IOException {
        boolean dossier = Chemins.dossier(de);
        if (Chemins.cle(de).isEmpty()) throw new IOException("Un bucket ne se renomme pas depuis l'appli.");
        if (versDossier.isEmpty()) throw new IOException("Choisis un dossier dans un bucket.");
        String nom = nomValide(nouveauNom);
        String vers = versDossier + nom + (dossier ? "/" : "");
        if (vers.equals(de)) return de;
        if (dossier && vers.startsWith(de)) throw new IOException("Impossible de déplacer un dossier dans lui-même.");
        Verrous.verifier(c, l, de);
        if (dossier ? Fournisseur.ecritureDans(l.id, de) : Fournisseur.enEcriture(l.id, de)) throw new IOException("« " + Chemins.nom(de) + " » est en cours d'écriture par une appli : ferme-le, puis recommence.");
        for (Index.Element e : Index.lister(c, l, versDossier, true))
            if (e.nom.equalsIgnoreCase(nom) && !e.chemin.equals(de)) throw new IOException("« " + nom + " » existe déjà à cet endroit.");
        Cloud s3 = l.client(c);
        Base b = Base.get(c);
        if (dossier) {
            String bucket = Chemins.bucket(de);
            List<S3.Objet> objets = s3.lister(bucket, Chemins.cle(de), false).objets;
            boolean entier = s3.vraisDossiers();
            if (entier && s3.info(bucket, Chemins.cle(de)) != null) s3.deplacer(bucket, Chemins.cle(de), Chemins.bucket(vers), Chemins.cle(vers));
            for (S3.Objet o : objets) {
                String ch = bucket + "/" + o.cle;
                String nv = vers + ch.substring(de.length());
                if (!entier) s3.deplacer(bucket, o.cle, Chemins.bucket(nv), Chemins.cle(nv));
                boolean enAttente = b.envoi(l.id, ch) != null;
                Cache.renommer(c, l.id, ch, nv);
                if (enAttente) suivreCopie(c, l, nv);
            }
            for (Base.Envoi e : b.envois("lecteur=?", new String[]{l.id}))   // pas encore dans le cloud
                if (e.chemin.startsWith(de)) Cache.renommer(c, l.id, e.chemin, vers + e.chemin.substring(de.length()));
            if (s3.info(Chemins.bucket(vers), Chemins.cle(vers)) == null && s3.lister(Chemins.bucket(vers), Chemins.cle(vers), true).objets.isEmpty())
                s3.ecrire(Chemins.bucket(vers), Chemins.cle(vers), new byte[0], "application/x-directory");
            Index.invaliderLecteur(l.id);
        } else {
            Base.Envoi e = b.envoi(l.id, de);
            S3.Objet o = s3.info(Chemins.bucket(de), Chemins.cle(de));
            if (o != null) {
                s3.deplacer(Chemins.bucket(de), Chemins.cle(de), Chemins.bucket(vers), Chemins.cle(vers));
            } else if (e == null) throw new IOException("Fichier introuvable dans le cloud.");
            Cache.renommer(c, l.id, de, vers);
            if (o != null && e != null) suivreCopie(c, l, vers);
            Index.invalider(l, Chemins.parent(de));
            Index.invalider(l, versDossier);
        }
        String versAffiche = l.relatif(dossier ? vers.substring(0, vers.length() - 1) : vers);
        Journal.noter(c, l, false, dossier ? "Directory renamed to \"" + versAffiche + "\"" : "Renamed to: " + versAffiche, de);
        // Vers un autre bucket : ceux qui ne montrent que celui-là voient arriver l'élément.
        if (!Chemins.bucket(de).equals(Chemins.bucket(vers))) Journal.noter(c, l, false, dossier ? "Directory created" : "Copied (new)", vers);
        Verrous.oublier(c, l, de);
        Fournisseur.notifier(c, l, Chemins.parent(de));
        Fournisseur.notifier(c, l, versDossier);
        return vers;
    }

    /** Une copie peut changer l'ETag (fichiers envoyés en morceaux) : sans cela, l'envoi en attente croirait à un conflit. */
    private static void suivreCopie(Context c, Lecteur l, String chemin) throws IOException {
        Base.EntreeCache ec = Base.get(c).cache(l.id, chemin);
        S3.Objet o = l.client(c).info(Chemins.bucket(chemin), Chemins.cle(chemin));
        if (ec != null && o != null) Base.get(c).cache(l.id, chemin, ec.fichier, o.etag, ec.taille);
    }

    public static String copier(Context c, Lecteur l, String de, String versDossier) throws IOException {
        if (Chemins.cle(de).isEmpty()) throw new IOException("Un bucket ne se copie pas depuis l'appli.");
        if (versDossier.isEmpty()) throw new IOException("Choisis un dossier dans un bucket.");
        boolean dossier = Chemins.dossier(de);
        // La copie se fait dans le cloud : elle oublierait ce que le téléphone n'a pas encore envoyé.
        for (Base.Envoi e : Base.get(c).envois("lecteur=?", new String[]{l.id}))
            if (dossier ? e.chemin.startsWith(de) : e.chemin.equals(de))
                throw new IOException("« " + Chemins.nom(e.chemin) + " » n'est pas encore envoyé dans le cloud : attends la fin de l'envoi, puis recommence.");
        String vers = versDossier + nomLibre(c, l, versDossier, Chemins.nom(de), dossier) + (dossier ? "/" : "");
        Cloud s3 = l.client(c);
        if (dossier) {
            if (vers.startsWith(de)) throw new IOException("Impossible de copier un dossier dans lui-même.");
            String bucket = Chemins.bucket(de);
            List<S3.Objet> objets = s3.lister(bucket, Chemins.cle(de), false).objets;
            boolean entier = s3.vraisDossiers();
            if (entier) s3.copier(bucket, Chemins.cle(de), null, Chemins.bucket(vers), Chemins.cle(vers));
            for (S3.Objet o : objets) {
                String nv = vers + (bucket + "/" + o.cle).substring(de.length());
                if (!entier) s3.copier(bucket, o.cle, null, Chemins.bucket(nv), Chemins.cle(nv));
                if (!o.dossier) Journal.noter(c, l, false, "Copied (new)", nv);
            }
            Journal.noter(c, l, false, "Directory created", vers);
        } else {
            s3.copier(Chemins.bucket(de), Chemins.cle(de), null, Chemins.bucket(vers), Chemins.cle(vers));
            Journal.noter(c, l, false, "Copied (new)", vers);
        }
        Index.invalider(l, versDossier);
        Fournisseur.notifier(c, l, versDossier);
        return vers;
    }

    // ------------------------------------------------------------------ plusieurs éléments à la fois

    interface Action { void faire(String chemin) throws IOException; }
    interface Suivi { boolean continuer(int fait, int total, String chemin); }

    /** Résultat d'un lot : un élément refusé n'empêche pas les autres. */
    static final class Bilan {
        int total, faits;
        final Map<String, String> refus = new LinkedHashMap<>();   // chemin → raison
        boolean arrete;                                            // par l'utilisateur, ou réseau coupé
    }

    static Bilan lot(List<String> chemins, Suivi suivi, Action action) {
        Bilan b = new Bilan();
        b.total = chemins.size();
        for (int i = 0; i < b.total; i++) {
            String ch = chemins.get(i);
            if (!suivi.continuer(i, b.total, ch)) { b.arrete = true; break; }
            try { action.faire(ch); b.faits++; }
            catch (IOException e) {
                b.refus.put(ch, S3.traduire(e));
                // Réseau coupé : inutile d'attendre un échec pour chacun des suivants.
                if (e.getClass() != IOException.class && !(e instanceof S3.Erreur)) { b.arrete = true; break; }
            }
        }
        return b;
    }
}
