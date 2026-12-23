package app.cirrova;

import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.provider.DocumentsContract.Root;
import android.provider.DocumentsProvider;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Les lecteurs dans l'appli Fichiers d'Android (et dans tous les sélecteurs de fichiers) :
 * l'équivalent des lecteurs réseau de « Ce PC ».
 */
public final class Fournisseur extends DocumentsProvider {
    public static final String AUTORITE = "app.cirrova.documents";

    private static final String[] COLONNES_RACINE = {Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_TITLE,
            Root.COLUMN_SUMMARY, Root.COLUMN_ICON, Root.COLUMN_FLAGS, Root.COLUMN_MIME_TYPES};
    private static final String[] COLONNES_DOC = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS, Document.COLUMN_SUMMARY};

    private static final Map<String, Integer> ouverts = new ConcurrentHashMap<>();
    private static final Map<String, Integer> ecritures = new ConcurrentHashMap<>();

    /** Fichier en cours d'écriture par une autre appli : on attend qu'elle le ferme pour l'envoyer. */
    public static boolean enEcriture(String lecteur, String chemin) { return ecritures.containsKey(lecteur + ":" + chemin); }

    /** Même chose pour un dossier : un de ses fichiers est-il en cours d'écriture ? */
    public static boolean ecritureDans(String lecteur, String dossier) {
        for (String k : ecritures.keySet()) if (k.startsWith(lecteur + ":" + dossier)) return true;
        return false;
    }
    private static HandlerThread filFermeture;

    public static boolean ouvert(String lecteur, String chemin) { return ouverts.containsKey(lecteur + ":" + chemin); }

    public static boolean fichiersOuverts() { return !ouverts.isEmpty(); }

    public static void notifier(Context c, Lecteur l, String dossier) {
        c.getContentResolver().notifyChange(DocumentsContract.buildChildDocumentsUri(AUTORITE, Chemins.doc(l, dossier)), null);
    }

    public static void racinesChangees(Context c) {
        c.getContentResolver().notifyChange(DocumentsContract.buildRootsUri(AUTORITE), null);
    }

    @Override public boolean onCreate() { return true; }

    private Lecteur lecteur(String docId) throws FileNotFoundException {
        Lecteur l = Reglages.lecteur(getContext(), Chemins.lecteur(docId));
        if (l == null) throw new FileNotFoundException("Lecteur supprimé");
        Moteur.utilise();
        return l;
    }

    @Override public Cursor queryRoots(String[] projection) {
        MatrixCursor c = new MatrixCursor(projection != null ? projection : COLONNES_RACINE);
        for (Lecteur l : Reglages.lecteurs(getContext())) {
            MatrixCursor.RowBuilder r = c.newRow();
            r.add(Root.COLUMN_ROOT_ID, l.id);
            r.add(Root.COLUMN_DOCUMENT_ID, l.racine());
            r.add(Root.COLUMN_TITLE, l.nom);
            r.add(Root.COLUMN_SUMMARY, l.resume());
            r.add(Root.COLUMN_ICON, R.mipmap.ic_launcher);
            r.add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_CREATE | Root.FLAG_SUPPORTS_IS_CHILD | Root.FLAG_SUPPORTS_SEARCH);
            r.add(Root.COLUMN_MIME_TYPES, "*/*");
        }
        return c;
    }

    private void ligne(MatrixCursor c, Lecteur l, Index.Element e) {
        MatrixCursor.RowBuilder r = c.newRow();
        r.add(Document.COLUMN_DOCUMENT_ID, Chemins.doc(l, e.chemin));
        boolean racineBucket = e.dossier && Chemins.cle(e.chemin).isEmpty();
        r.add(Document.COLUMN_DISPLAY_NAME, e.chemin.isEmpty() || (racineBucket && !l.multi() && !l.tous()) ? l.nom : e.nom);
        r.add(Document.COLUMN_MIME_TYPE, e.dossier ? Document.MIME_TYPE_DIR : Chemins.mime(e.nom));
        r.add(Document.COLUMN_SIZE, e.dossier ? null : e.taille);
        r.add(Document.COLUMN_LAST_MODIFIED, e.date > 0 ? e.date : null);
        int flags;
        if (e.dossier) {
            flags = e.chemin.isEmpty() ? 0 : Document.FLAG_DIR_SUPPORTS_CREATE;
            if (!racineBucket && !e.chemin.isEmpty()) flags |= Document.FLAG_SUPPORTS_DELETE | Document.FLAG_SUPPORTS_RENAME | Document.FLAG_SUPPORTS_MOVE | Document.FLAG_SUPPORTS_COPY;
        } else {
            flags = Document.FLAG_SUPPORTS_WRITE | Document.FLAG_SUPPORTS_DELETE | Document.FLAG_SUPPORTS_RENAME
                    | Document.FLAG_SUPPORTS_MOVE | Document.FLAG_SUPPORTS_COPY;
        }
        // Utilisé sur un autre appareil (ou dossier qui contient un tel fichier) : lecture et copie seulement.
        Verrous.Verrou v = e.chemin.isEmpty() ? null : Verrous.bloque(getContext(), l, e.chemin);
        if (v != null) flags &= ~(Document.FLAG_SUPPORTS_WRITE | Document.FLAG_SUPPORTS_DELETE | Document.FLAG_SUPPORTS_RENAME | Document.FLAG_SUPPORTS_MOVE);
        r.add(Document.COLUMN_FLAGS, flags);
        r.add(Document.COLUMN_SUMMARY, v != null && !e.dossier ? "🔒 Lecture seule : utilisé sur " + v.pc : e.enAttente ? (e.erreurEnvoi != null ? "⚠ Envoi en échec" : "⏳ En attente d'envoi") : null);
    }

    @Override public Cursor queryDocument(String documentId, String[] projection) throws FileNotFoundException {
        Lecteur l = lecteur(documentId);
        String chemin = Chemins.chemin(documentId);
        MatrixCursor c = new MatrixCursor(projection != null ? projection : COLONNES_DOC);
        try {
            Index.Element e = Index.element(getContext(), l, chemin, false);
            if (e == null) throw new FileNotFoundException(Chemins.nom(chemin));
            ligne(c, l, e);
        } catch (IOException ex) {
            if (ex instanceof FileNotFoundException) throw (FileNotFoundException) ex;
            throw new FileNotFoundException(S3.traduire(ex));
        }
        return c;
    }

    @Override public Cursor queryChildDocuments(String parentId, String[] projection, String sortOrder) throws FileNotFoundException {
        final Lecteur l = lecteur(parentId);
        final String dossier = Chemins.chemin(parentId);
        final Context ctx = getContext();
        final Uri uri = DocumentsContract.buildChildDocumentsUri(AUTORITE, parentId);
        MatrixCursor c = new MatrixCursor(projection != null ? projection : COLONNES_DOC);
        Bundle extras = new Bundle();
        c.setExtras(extras);
        try {
            List<Index.Element> connus = Index.connu(ctx, l, dossier);
            if (connus == null) connus = Index.lister(ctx, l, dossier, true);
            else if (!Index.frais(l, dossier)) {
                extras.putBoolean(DocumentsContract.EXTRA_LOADING, true);
                Index.relireEnFond(ctx, l, dossier, () -> ctx.getContentResolver().notifyChange(uri, null));
            }
            for (Index.Element e : connus) ligne(c, l, e);
        } catch (IOException ex) {
            extras.putString(DocumentsContract.EXTRA_ERROR, S3.traduire(ex));
        }
        c.setNotificationUri(ctx.getContentResolver(), uri);
        return c;
    }

    @Override public Cursor querySearchDocuments(String rootId, String query, String[] projection) throws FileNotFoundException {
        Lecteur l = lecteur(rootId + ":");
        MatrixCursor c = new MatrixCursor(projection != null ? projection : COLONNES_DOC);
        try { for (Index.Element e : Index.chercher(getContext(), l, query, 200)) ligne(c, l, e); }
        catch (IOException ex) { throw new FileNotFoundException(S3.traduire(ex)); }
        return c;
    }

    @Override public boolean isChildDocument(String parentId, String documentId) {
        return Chemins.lecteur(parentId).equals(Chemins.lecteur(documentId))
                && Chemins.chemin(documentId).startsWith(Chemins.chemin(parentId))
                && Chemins.dossier(Chemins.chemin(parentId));
    }

    private static synchronized Handler handler() {
        if (filFermeture == null) { filFermeture = new HandlerThread("fermetures"); filFermeture.start(); }
        return new Handler(filFermeture.getLooper());
    }

    @Override public ParcelFileDescriptor openDocument(String documentId, String mode, CancellationSignal signal) throws FileNotFoundException {
        final Lecteur l = lecteur(documentId);
        final String chemin = Chemins.chemin(documentId);
        final Context ctx = getContext();
        if (Chemins.dossier(chemin)) throw new FileNotFoundException("C'est un dossier");
        final boolean ecriture = mode.contains("w");
        final boolean tronquer = mode.contains("t") || mode.equals("w");
        S3.Progression prog = new S3.Progression() {
            @Override public void avance(long fait, long total) { }
            @Override public boolean annule() { return signal != null && signal.isCanceled(); }
        };
        try {
            if (ecriture) Verrous.verifier(ctx, l, chemin);
            Index.Element distant = Index.element(ctx, l, chemin, true);
            final File f;
            if (!ecriture) f = Cache.obtenir(ctx, l, chemin, prog);
            else if (tronquer || distant == null) {
                Base.Envoi env = Base.get(ctx).envoi(l.id, chemin);
                Base.EntreeCache ec = Base.get(ctx).cache(l.id, chemin);
                f = env != null ? new File(env.fichier) : ec != null ? new File(ec.fichier) : Cache.fichier(ctx, l.id, chemin);
                if (!f.exists()) f.createNewFile();
            } else f = Cache.obtenir(ctx, l, chemin, prog);
            final boolean nouveau = distant == null || distant.etag.isEmpty();
            final boolean videAvant = distant == null || distant.taille == 0;
            final long tailleAvant = f.length(), dateAvant = f.lastModified();
            final String cle = l.id + ":" + chemin;
            ouverts.merge(cle, 1, Integer::sum);
            if (ecriture) { ecritures.merge(cle, 1, Integer::sum); Verrous.ouvrir(ctx, l, chemin); }
            return ParcelFileDescriptor.open(f, ParcelFileDescriptor.parseMode(mode), handler(), e -> {
                Integer n = ouverts.get(cle);
                if (n != null && n > 1) ouverts.put(cle, n - 1); else ouverts.remove(cle);
                if (!ecriture) return;
                Integer w = ecritures.get(cle);
                if (w != null && w > 1) ecritures.put(cle, w - 1); else ecritures.remove(cle);
                // L'appli a planté après avoir vidé le fichier, avant de l'écrire : l'original du cloud reste intact.
                boolean plante = e != null && !(e instanceof ParcelFileDescriptor.FileDescriptorDetachedException);
                if (plante && !videAvant && f.length() == 0 && Base.get(ctx).envoi(l.id, chemin) == null) {
                    Base.get(ctx).oublierCache(l.id, chemin);
                    f.delete();
                    Verrous.fermer(ctx, l, chemin, false);
                    return;
                }
                boolean modifie = tronquer || f.length() != tailleAvant || f.lastModified() != dateAvant;
                if (modifie) Envois.ajouter(ctx, l, chemin, f, nouveau);
                Verrous.fermer(ctx, l, chemin, modifie);
            });
        } catch (IOException ex) {
            if (ex instanceof FileNotFoundException) throw (FileNotFoundException) ex;
            throw new FileNotFoundException(S3.traduire(ex));
        }
    }

    @Override public String createDocument(String parentId, String mimeType, String displayName) throws FileNotFoundException {
        Lecteur l = lecteur(parentId);
        String parent = Chemins.chemin(parentId);
        try {
            String chemin = Document.MIME_TYPE_DIR.equals(mimeType)
                    ? Operations.creerDossier(getContext(), l, parent, displayName)
                    : Operations.creerFichier(getContext(), l, parent, displayName);
            return Chemins.doc(l, chemin);
        } catch (IOException ex) { throw new FileNotFoundException(S3.traduire(ex)); }
    }

    @Override public void deleteDocument(String documentId) throws FileNotFoundException {
        Lecteur l = lecteur(documentId);
        try { Operations.supprimer(getContext(), l, Chemins.chemin(documentId)); }
        catch (IOException ex) { throw new FileNotFoundException(S3.traduire(ex)); }
    }

    @Override public String renameDocument(String documentId, String displayName) throws FileNotFoundException {
        Lecteur l = lecteur(documentId);
        String chemin = Chemins.chemin(documentId);
        try { return Chemins.doc(l, Operations.deplacer(getContext(), l, chemin, Chemins.parent(chemin), displayName)); }
        catch (IOException ex) { throw new FileNotFoundException(S3.traduire(ex)); }
    }

    @Override public String moveDocument(String sourceId, String sourceParentId, String targetParentId) throws FileNotFoundException {
        if (!Chemins.lecteur(sourceId).equals(Chemins.lecteur(targetParentId)))
            throw new FileNotFoundException("Déplacement entre deux lecteurs : copie puis supprime.");
        Lecteur l = lecteur(sourceId);
        String chemin = Chemins.chemin(sourceId);
        try { return Chemins.doc(l, Operations.deplacer(getContext(), l, chemin, Chemins.chemin(targetParentId), Chemins.nom(chemin))); }
        catch (IOException ex) { throw new FileNotFoundException(S3.traduire(ex)); }
    }

    @Override public String copyDocument(String sourceId, String targetParentId) throws FileNotFoundException {
        if (!Chemins.lecteur(sourceId).equals(Chemins.lecteur(targetParentId)))
            throw new FileNotFoundException("Copie entre deux lecteurs non prise en charge.");
        Lecteur l = lecteur(sourceId);
        try { return Chemins.doc(l, Operations.copier(getContext(), l, Chemins.chemin(sourceId), Chemins.chemin(targetParentId))); }
        catch (IOException ex) { throw new FileNotFoundException(S3.traduire(ex)); }
    }
}
