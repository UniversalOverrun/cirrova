package app.cirrova;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.util.ArrayList;
import java.util.List;

/** Petite base locale : fichiers du cache et file d'attente des envois. */
public final class Base extends SQLiteOpenHelper {
    private static Base instance;

    public static synchronized Base get(Context c) {
        if (instance == null) instance = new Base(c.getApplicationContext());
        return instance;
    }

    private Base(Context c) { super(c, "cloud.db", null, 1); }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE cache (lecteur TEXT, chemin TEXT, fichier TEXT, etag TEXT, taille INTEGER, acces INTEGER, PRIMARY KEY(lecteur, chemin))");
        db.execSQL("CREATE TABLE attente (id INTEGER PRIMARY KEY AUTOINCREMENT, lecteur TEXT, chemin TEXT, fichier TEXT, nouveau INTEGER, " +
                "generation INTEGER, ajoute INTEGER, essais INTEGER DEFAULT 0, prochain INTEGER DEFAULT 0, erreur TEXT, UNIQUE(lecteur, chemin))");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int a, int b) { }

    // ------------------------------------------------------------ cache

    public static final class EntreeCache { public String fichier, etag; public long taille, acces; public String lecteur, chemin; }

    public synchronized EntreeCache cache(String lecteur, String chemin) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT fichier, etag, taille, acces FROM cache WHERE lecteur=? AND chemin=?", new String[]{lecteur, chemin})) {
            if (!c.moveToFirst()) return null;
            EntreeCache e = new EntreeCache();
            e.lecteur = lecteur; e.chemin = chemin;
            e.fichier = c.getString(0); e.etag = c.getString(1); e.taille = c.getLong(2); e.acces = c.getLong(3);
            return e;
        }
    }

    public synchronized void cache(String lecteur, String chemin, String fichier, String etag, long taille) {
        ContentValues v = new ContentValues();
        v.put("lecteur", lecteur); v.put("chemin", chemin); v.put("fichier", fichier);
        v.put("etag", etag == null ? "" : etag); v.put("taille", taille); v.put("acces", System.currentTimeMillis());
        getWritableDatabase().insertWithOnConflict("cache", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public synchronized void toucher(String lecteur, String chemin) {
        ContentValues v = new ContentValues();
        v.put("acces", System.currentTimeMillis());
        getWritableDatabase().update("cache", v, "lecteur=? AND chemin=?", new String[]{lecteur, chemin});
    }

    public synchronized void oublierCache(String lecteur, String chemin) {
        getWritableDatabase().delete("cache", "lecteur=? AND chemin=?", new String[]{lecteur, chemin});
    }

    public synchronized List<EntreeCache> toutLeCache() {
        List<EntreeCache> l = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT lecteur, chemin, fichier, etag, taille, acces FROM cache ORDER BY acces", null)) {
            while (c.moveToNext()) {
                EntreeCache e = new EntreeCache();
                e.lecteur = c.getString(0); e.chemin = c.getString(1); e.fichier = c.getString(2);
                e.etag = c.getString(3); e.taille = c.getLong(4); e.acces = c.getLong(5);
                l.add(e);
            }
        }
        return l;
    }

    // ------------------------------------------------------------ envois en attente

    public static final class Envoi {
        public long id, generation, ajoute, prochain;
        public int essais;
        public String lecteur, chemin, fichier, erreur;
        public boolean nouveau;
    }

    /** Ajoute (ou remplace) un envoi. Une nouvelle génération signale qu'il faut renvoyer même si un envoi est en cours. */
    public synchronized void ajouterEnvoi(String lecteur, String chemin, String fichier, boolean nouveau) {
        SQLiteDatabase db = getWritableDatabase();
        Envoi existant = envoi(lecteur, chemin);
        ContentValues v = new ContentValues();
        v.put("lecteur", lecteur); v.put("chemin", chemin); v.put("fichier", fichier);
        v.put("ajoute", System.currentTimeMillis()); v.put("essais", 0); v.put("prochain", 0); v.putNull("erreur");
        if (existant == null) {
            v.put("nouveau", nouveau ? 1 : 0);
            v.put("generation", 1);
            db.insert("attente", null, v);
        } else {
            v.put("generation", existant.generation + 1);
            db.update("attente", v, "id=?", new String[]{String.valueOf(existant.id)});
        }
    }

    public synchronized Envoi envoi(String lecteur, String chemin) {
        List<Envoi> l = envois("lecteur=? AND chemin=?", new String[]{lecteur, chemin});
        return l.isEmpty() ? null : l.get(0);
    }

    public synchronized List<Envoi> envois(String ou, String[] args) {
        List<Envoi> l = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("attente",
                new String[]{"id", "lecteur", "chemin", "fichier", "nouveau", "generation", "ajoute", "essais", "prochain", "erreur"},
                ou, args, null, null, "ajoute")) {
            while (c.moveToNext()) {
                Envoi e = new Envoi();
                e.id = c.getLong(0); e.lecteur = c.getString(1); e.chemin = c.getString(2); e.fichier = c.getString(3);
                e.nouveau = c.getInt(4) == 1; e.generation = c.getLong(5); e.ajoute = c.getLong(6);
                e.essais = c.getInt(7); e.prochain = c.getLong(8); e.erreur = c.getString(9);
                l.add(e);
            }
        }
        return l;
    }

    public synchronized List<Envoi> tousLesEnvois() { return envois(null, null); }

    /** Retire l'envoi seulement s'il n'a pas été modifié entre-temps. */
    public synchronized boolean terminerEnvoi(Envoi e) {
        return getWritableDatabase().delete("attente", "id=? AND generation=?", new String[]{String.valueOf(e.id), String.valueOf(e.generation)}) > 0;
    }

    public synchronized void echecEnvoi(Envoi e, String erreur, long prochain) {
        ContentValues v = new ContentValues();
        v.put("essais", e.essais + 1); v.put("erreur", erreur); v.put("prochain", prochain);
        getWritableDatabase().update("attente", v, "id=? AND generation=?", new String[]{String.valueOf(e.id), String.valueOf(e.generation)});
    }

    public synchronized void annulerEnvoi(String lecteur, String chemin) {
        getWritableDatabase().delete("attente", "lecteur=? AND chemin=?", new String[]{lecteur, chemin});
    }

    public synchronized void renommerEnvoi(String lecteur, String ancien, String nouveau, String fichier) {
        ContentValues v = new ContentValues();
        v.put("chemin", nouveau);
        v.put("fichier", fichier);
        getWritableDatabase().update("attente", v, "lecteur=? AND chemin=?", new String[]{lecteur, ancien});
    }

    public synchronized void marquerNouveau(String lecteur, String chemin) {
        ContentValues v = new ContentValues();
        v.put("nouveau", 1);
        getWritableDatabase().update("attente", v, "lecteur=? AND chemin=?", new String[]{lecteur, chemin});
    }

    public synchronized void relancerTout() {
        ContentValues v = new ContentValues();
        v.put("prochain", 0);
        getWritableDatabase().update("attente", v, null, null);
    }

    public synchronized void oublierLecteur(String lecteur) {
        getWritableDatabase().delete("attente", "lecteur=?", new String[]{lecteur});
        getWritableDatabase().delete("cache", "lecteur=?", new String[]{lecteur});
    }
}
