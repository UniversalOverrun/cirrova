package app.cirrova;

import java.io.*;
import java.net.HttpURLConnection;
import java.time.OffsetDateTime;
import java.util.*;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Un compte ou un serveur ouvert par le moteur rclone. Il n'a pas de bucket (sauf Azure et ses conteneurs) : tout le compte
 * est montré comme un seul bucket, BUCKET, du même nom que dans l'appli Windows, car les verrous échangés le contiennent.
 */
public final class Compte implements Cloud {
    public static final String BUCKET = "Fichiers";

    private final Rclone moteur;
    private final String nom, racine;
    private final boolean conteneurs;

    /** nom : celui du compte dans le fichier du moteur ; racine : dossier de départ. */
    public Compte(Rclone moteur, String nom, String racine, boolean conteneurs) {
        this.moteur = moteur;
        this.nom = nom;
        this.racine = racine;
        this.conteneurs = conteneurs;
    }

    private String fs(String bucket) { return nom + ":" + (conteneurs ? bucket : racine); }

    /** Adresse d'un dossier entier. */
    private String fs(String bucket, String dossier) {
        String b = conteneurs ? bucket : racine, d = sansFin(dossier);
        return nom + ":" + (b.isEmpty() || b.endsWith("/") ? b : b + "/") + d;
    }

    private static String sansFin(String d) { return d.endsWith("/") ? d.substring(0, d.length() - 1) : d; }
    private static boolean dossier(String cle) { return cle.endsWith("/"); }

    /** Toujours transférer : à taille et date égales, rclone croirait que rien n'a changé. */
    private static JSONObject toujours(JSONObject o) throws JSONException { return o.put("_config", Rclone.objet("IgnoreTimes", true)); }

    @Override public List<String> buckets() throws IOException {
        if (!conteneurs) return Collections.singletonList(BUCKET);
        List<String> r = new ArrayList<>();
        for (JSONObject o : liste(nom + ":", "", false)) r.add(o.optString("Path"));
        Collections.sort(r, String.CASE_INSENSITIVE_ORDER);
        return r;
    }

    private List<JSONObject> liste(String fs, String dossier, boolean tout) throws IOException {
        List<JSONObject> r = new ArrayList<>();
        JSONArray a = moteur.appeler("operations/list", Rclone.objet("fs", fs, "remote", dossier,
                "opt", Rclone.objet("recurse", tout, "noMimeType", true)), tout ? 600_000 : 120_000).optJSONArray("list");
        if (a != null) for (int i = 0; i < a.length(); i++) r.add(a.optJSONObject(i));
        return r;
    }

    /**
     * Tout ce que contient un dossier. Un sous-dossier que le service refuse d'ouvrir (Coffre-fort de OneDrive) ferait échouer
     * la demande entière : on lit alors dossier par dossier, sans lui.
     */
    private List<JSONObject> tout(String fs, String dossier) throws IOException {
        try { return liste(fs, dossier, true); }
        catch (S3.Erreur | Rclone.ConnexionImpossible | java.net.SocketTimeoutException e) { throw e; }
        catch (IOException e) {
            List<JSONObject> r = new ArrayList<>(liste(fs, dossier, false));
            for (int i = 0; i < r.size(); i++) {
                if (!r.get(i).optBoolean("IsDir")) continue;
                try { r.addAll(liste(fs, r.get(i).optString("Path"), false)); }
                catch (Rclone.ConnexionImpossible | java.net.SocketTimeoutException x) { throw x; }
                catch (IOException ignored) { }
            }
            return r;
        }
    }

    @Override public S3.Liste lister(String bucket, String prefixe, boolean delimiteur) throws IOException {
        S3.Liste res = new S3.Liste();
        String p = prefixe == null ? "" : prefixe, dossier = p.substring(0, p.lastIndexOf('/') + 1);
        List<JSONObject> l;
        try { l = delimiteur ? liste(fs(bucket), sansFin(dossier), false) : tout(fs(bucket), sansFin(dossier)); }
        catch (S3.Erreur e) {
            if (e.http == 404 && !dossier.isEmpty()) return res;   // en S3, un dossier absent est simplement vide
            throw e;
        }
        for (JSONObject j : l) {
            S3.Objet o = objet(j);
            if (!o.cle.startsWith(p)) continue;
            if (o.dossier && delimiteur) res.prefixes.add(o.cle); else res.objets.add(o);
        }
        return res;
    }

    @Override public boolean contient(String bucket, String prefixe) throws IOException {
        S3.Liste l = lister(bucket, prefixe, true);
        return !l.objets.isEmpty() || !l.prefixes.isEmpty();
    }

    private static S3.Objet objet(JSONObject j) {
        S3.Objet o = new S3.Objet();
        o.dossier = j.optBoolean("IsDir");
        o.cle = j.optString("Path") + (o.dossier ? "/" : "");
        o.taille = Math.max(0, j.optLong("Size"));
        try { o.date = OffsetDateTime.parse(j.optString("ModTime")).toInstant().toEpochMilli(); } catch (Exception ignored) { }
        if (!o.dossier) o.etag = etag(o.taille, o.date);
        return o;
    }

    /** Ces services n'ont pas d'ETag : taille et date, à la seconde (certains ne gardent pas mieux), en tiennent lieu. */
    static String etag(long taille, long date) { return taille + "-" + Math.floorDiv(date, 1000L); }

    @Override public S3.Objet info(String bucket, String cle) throws IOException {
        JSONObject j;
        try { j = moteur.appeler("operations/stat", Rclone.objet("fs", fs(bucket), "remote", sansFin(cle), "opt", Rclone.objet("noMimeType", true))).optJSONObject("item"); }
        catch (S3.Erreur e) { if (e.http == 404) return null; throw e; }
        if (j == null || j.optBoolean("IsDir") != dossier(cle)) return null;
        return objet(j);
    }

    @Override public String telecharger(String bucket, String cle, String versionId, OutputStream sortie, S3.Progression prog) throws IOException {
        HttpURLConnection c = moteur.telecharger(fs(bucket), cle);
        try {
            int code = c.getResponseCode();
            if (code >= 300) {
                if (code == 404) throw new S3.Erreur(404, "NoSuchKey", "");
                InputStream es = c.getErrorStream();
                throw Rclone.erreur(es == null ? "" : new String(S3.toutLire(es), "UTF-8").trim());
            }
            long total = c.getContentLengthLong(), fait = 0;
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[256 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    sortie.write(buf, 0, n);
                    fait += n;
                    if (prog == null) continue;
                    if (prog.annule()) throw new InterruptedIOException("Annulé");
                    prog.avance(fait, total);
                }
            }
            if (total >= 0 && fait != total) throw new IOException("Téléchargement incomplet (" + fait + "/" + total + ")");
            return etag(fait, c.getLastModified());
        } finally { c.disconnect(); }
    }

    @Override public byte[] lire(String bucket, String cle) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        telecharger(bucket, cle, null, b, null);
        return b.toByteArray();
    }

    @Override public String ecrire(String bucket, String cle, byte[] donnees, String type) throws IOException {
        if (dossier(cle)) { moteur.appeler("operations/mkdir", Rclone.objet("fs", fs(bucket), "remote", sansFin(cle))); return ""; }
        File f = File.createTempFile("ecrire", null, moteur.temporaire());
        try {
            try (FileOutputStream o = new FileOutputStream(f)) { o.write(donnees); }
            return envoyer(bucket, cle, f, type, null);
        } finally { f.delete(); }
    }

    @Override public String envoyer(String bucket, String cle, File f, String type, S3.Progression prog) throws IOException {
        try { envoyer(bucket, cle, f, prog); }
        catch (S3.Erreur e) {
            // Sur un OneDrive personnel, le moteur échoue si le premier dossier du chemin n'existe pas, au lieu de le créer.
            int i = cle.indexOf('/');
            if (e.http != 404 || i < 0 || !f.exists()) throw e;
            ecrire(bucket, cle.substring(0, i + 1), new byte[0], null);
            envoyer(bucket, cle, f, prog);
        }
        return "";
    }

    private void envoyer(String bucket, String cle, File f, S3.Progression prog) throws IOException {
        try {
            moteur.travailler("operations/copyfile", toujours(Rclone.objet("srcFs", f.getParent(), "srcRemote", f.getName(),
                    "dstFs", fs(bucket), "dstRemote", cle)), prog);
        } catch (JSONException e) { throw new IOException(e); }
    }

    @Override public void supprimer(String bucket, String cle, String versionId) throws IOException {
        try {
            if (dossier(cle) && info(bucket, cle) == null) return;   // supprimer deux fois n'est pas une erreur, comme en S3
            if (dossier(cle)) moteur.travailler("operations/purge", Rclone.objet("fs", fs(bucket), "remote", sansFin(cle)), null);
            else moteur.appeler("operations/deletefile", Rclone.objet("fs", fs(bucket), "remote", cle));
        } catch (S3.Erreur e) { if (e.http != 404) throw e; }
    }

    private void transferer(boolean copie, String bucketSrc, String cleSrc, String bucketDst, String cleDst) throws IOException {
        try {
            if (dossier(cleSrc)) moteur.travailler(copie ? "sync/copy" : "sync/move", toujours(Rclone.objet("srcFs", fs(bucketSrc, cleSrc), "dstFs", fs(bucketDst, cleDst),
                    "createEmptySrcDirs", true, "deleteEmptySrcDirs", !copie)), null);
            else moteur.travailler(copie ? "operations/copyfile" : "operations/movefile", toujours(Rclone.objet("srcFs", fs(bucketSrc), "srcRemote", cleSrc,
                    "dstFs", fs(bucketDst), "dstRemote", cleDst)), null);
        } catch (JSONException e) { throw new IOException(e); }
    }

    @Override public void copier(String bucketSrc, String cleSrc, String versionSrc, String bucketDst, String cleDst) throws IOException {
        transferer(true, bucketSrc, cleSrc, bucketDst, cleDst);
    }

    @Override public void deplacer(String bucketSrc, String cleSrc, String bucketDst, String cleDst) throws IOException {
        transferer(false, bucketSrc, cleSrc, bucketDst, cleDst);
        // Azure garde la marque de l'ancien dossier. « rmdirs » ne retire que des dossiers vides.
        if (dossier(cleSrc) && info(bucketSrc, cleSrc) != null)
            moteur.travailler("operations/rmdirs", Rclone.objet("fs", fs(bucketSrc), "remote", sansFin(cleSrc)), null);
    }

    /** Le moteur garde la date du fichier envoyé : la retrouver veut dire que c'est bien celui-là. */
    @Override public boolean memeContenu(S3.Objet o, File f) { return o.etag.equals(etag(f.length(), f.lastModified())); }

    @Override public boolean vraisDossiers() { return true; }

    @Override public List<S3.Version> versions(String bucket, String prefixe) throws IOException { throw new IOException(Lecteur.SANS_VERSIONS); }
    @Override public String versioning(String bucket) { return ""; }
    @Override public void activerVersioning(String bucket) throws IOException { throw new IOException(Lecteur.SANS_VERSIONS); }
}
