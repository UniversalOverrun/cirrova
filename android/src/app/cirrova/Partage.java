package app.cirrova;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Sert aux autres applis les fichiers temporaires : anciennes versions et copies de la corbeille (lecture seule), photo en cours. */
public final class Partage extends ContentProvider {
    public static final String AUTORITE = "app.cirrova.partage";

    private static final String CAPTURE = "capture__";

    /** Fichier vide où l'appareil photo enregistre : « Photo 2026-01-31 19h46m05.jpg ». */
    public static File capture(Context c, String genre, String extension) throws IOException {
        String quand = new SimpleDateFormat("yyyy-MM-dd HH'h'mm'm'ss", Locale.US).format(new Date());
        File f = new File(dossier(c), CAPTURE + genre + " " + quand + extension);
        f.createNewFile();
        return f;
    }

    public static File dossier(Context c) {
        File d = new File(c.getCacheDir(), "partage");
        d.mkdirs();
        return d;
    }

    public static Uri uri(File f) { return Uri.parse("content://" + AUTORITE + "/" + Uri.encode(f.getName())); }

    private File fichier(Uri u) throws FileNotFoundException {
        String nom = u.getLastPathSegment();
        if (nom == null || nom.contains("/") || nom.startsWith(".")) throw new FileNotFoundException();
        File f = new File(dossier(getContext()), nom);
        if (!f.exists()) throw new FileNotFoundException(nom);
        return f;
    }

    @Override public boolean onCreate() { return true; }

    @Override public Cursor query(Uri uri, String[] projection, String s, String[] a, String o) {
        try {
            File f = fichier(uri);
            String[] cols = projection != null ? projection : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
            MatrixCursor c = new MatrixCursor(cols);
            Object[] row = new Object[cols.length];
            for (int i = 0; i < cols.length; i++)
                row[i] = OpenableColumns.DISPLAY_NAME.equals(cols[i]) ? nomAffiche(f) : OpenableColumns.SIZE.equals(cols[i]) ? f.length() : null;
            c.addRow(row);
            return c;
        } catch (FileNotFoundException e) { return null; }
    }

    /** « 20261219-2350__rapport.docx » → « rapport.docx ». */
    static String nomAffiche(File f) {
        int i = f.getName().indexOf("__");
        return i >= 0 ? f.getName().substring(i + 2) : f.getName();
    }

    @Override public String getType(Uri uri) {
        String n = uri.getLastPathSegment();
        return n == null ? null : Chemins.mime(n);
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File f = fichier(uri);
        // Seul l'appareil photo écrit ici, dans le fichier vide préparé pour lui.
        return ParcelFileDescriptor.open(f, mode.contains("w") && f.getName().startsWith(CAPTURE)
                ? ParcelFileDescriptor.parseMode(mode) : ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Uri insert(Uri u, ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
