package app.cirrova;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.*;

/**
 * Petit client S3 (signature AWS v4, adresses « chemin » : https://serveur/bucket/clé).
 * Pas de bibliothèque externe : marche pareil sur Android et sur un PC (tests).
 */
public final class S3 implements Cloud {

    public interface Progression {
        void avance(long fait, long total);
        boolean annule();
    }

    public static final class Objet {
        public String cle;
        public long taille;
        public long date;          // ms depuis 1970
        public String etag = "";
        public boolean dossier;
    }

    public static final class Liste {
        public final List<Objet> objets = new ArrayList<>();
        public final List<String> prefixes = new ArrayList<>();
    }

    public static final class Version {
        public String cle, versionId, etag = "";
        public long taille, date;
        public boolean derniere, suppression;
    }

    public static final class Erreur extends IOException {
        public final int http;
        public final String code;
        public Erreur(int http, String code, String message) {
            super(code + (message == null || message.isEmpty() ? "" : " : " + message) + " (HTTP " + http + ")");
            this.http = http;
            this.code = code == null ? "" : code;
        }
    }

    public static final long TAILLE_MORCEAU = 16L * 1024 * 1024;

    private final String endpoint;   // https://s3.gra.io.cloud.ovh.net (sans / final)
    private final String region;
    private final String cleAcces, cleSecrete;
    public int delaiConnexion = 20000, delaiLecture = 60000;

    public S3(String endpoint, String region, String cleAcces, String cleSecrete) {
        String e = endpoint.trim();
        while (e.endsWith("/")) e = e.substring(0, e.length() - 1);
        if (!e.startsWith("http://") && !e.startsWith("https://")) e = "https://" + e;
        this.endpoint = e;
        this.region = region == null || region.trim().isEmpty() ? "us-east-1" : region.trim();
        this.cleAcces = cleAcces.trim();
        this.cleSecrete = cleSecrete.trim();
    }

    // ------------------------------------------------------------------ opérations

    @Override public List<String> buckets() throws IOException {
        Document d = xml(requete("GET", "", "", null, null, null, null));
        List<String> res = new ArrayList<>();
        NodeList l = d.getElementsByTagName("Bucket");
        for (int i = 0; i < l.getLength(); i++) res.add(texte((Element) l.item(i), "Name"));
        Collections.sort(res, String.CASE_INSENSITIVE_ORDER);
        return res;
    }

    /** Liste un dossier (delimiteur = true) ou tout ce qui commence par prefixe (false). */
    @Override public Liste lister(String bucket, String prefixe, boolean delimiteur) throws IOException {
        Liste res = new Liste();
        String jeton = null;
        do {
            TreeMap<String, String> q = new TreeMap<>();
            q.put("list-type", "2");
            q.put("max-keys", "1000");
            if (prefixe != null && !prefixe.isEmpty()) q.put("prefix", prefixe);
            if (delimiteur) q.put("delimiter", "/");
            if (jeton != null) q.put("continuation-token", jeton);
            Document d = xml(requete("GET", bucket, "", q, null, null, null));
            NodeList l = d.getElementsByTagName("Contents");
            for (int i = 0; i < l.getLength(); i++) {
                Element e = (Element) l.item(i);
                Objet o = new Objet();
                o.cle = texte(e, "Key");
                o.taille = parseLong(texte(e, "Size"));
                o.date = date(texte(e, "LastModified"));
                o.etag = sansGuillemets(texte(e, "ETag"));
                o.dossier = o.cle.endsWith("/");
                res.objets.add(o);
            }
            NodeList p = d.getElementsByTagName("CommonPrefixes");
            for (int i = 0; i < p.getLength(); i++) res.prefixes.add(texte((Element) p.item(i), "Prefix"));
            boolean suite = "true".equalsIgnoreCase(texte(d.getDocumentElement(), "IsTruncated"));
            jeton = suite ? texte(d.getDocumentElement(), "NextContinuationToken") : null;
            if (jeton != null && jeton.isEmpty()) jeton = null;
        } while (jeton != null);
        return res;
    }

    /** Y a-t-il au moins un objet qui commence par ce préfixe ? */
    @Override public boolean contient(String bucket, String prefixe) throws IOException {
        TreeMap<String, String> q = new TreeMap<>();
        q.put("list-type", "2");
        q.put("max-keys", "1");
        q.put("prefix", prefixe);
        return xml(requete("GET", bucket, "", q, null, null, null)).getElementsByTagName("Contents").getLength() > 0;
    }

    /** Infos d'un objet, ou null s'il n'existe pas. */
    @Override public Objet info(String bucket, String cle) throws IOException {
        try {
            Reponse r = requete("HEAD", bucket, cle, null, null, null, null);
            Objet o = new Objet();
            o.cle = cle;
            o.taille = parseLong(r.entete("Content-Length"));
            o.etag = sansGuillemets(r.entete("ETag"));
            String lm = r.entete("Last-Modified");
            if (lm != null) try { o.date = httpDate().parse(lm).getTime(); } catch (ParseException ignored) { }
            return o;
        } catch (Erreur e) {
            if (e.http == 404) return null;
            throw e;
        }
    }

    /** Télécharge un objet (ou une version précise) dans un flux. Renvoie l'ETag. */
    @Override public String telecharger(String bucket, String cle, String versionId, OutputStream sortie, Progression prog) throws IOException {
        TreeMap<String, String> q = null;
        if (versionId != null) { q = new TreeMap<>(); q.put("versionId", versionId); }
        HttpURLConnection c = ouvrir("GET", bucket, cle, q, null, "UNSIGNED-PAYLOAD");
        try {
            c.setRequestProperty("Accept-Encoding", "identity");
            int code = c.getResponseCode();
            if (code >= 300) throw erreur(c, code);
            long total = c.getContentLength() >= 0 ? c.getContentLengthLong() : -1;
            String etag = sansGuillemets(c.getHeaderField("ETag"));
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[256 * 1024];
                long fait = 0;
                int n;
                while ((n = in.read(buf)) > 0) {
                    sortie.write(buf, 0, n);
                    fait += n;
                    if (prog != null) {
                        if (prog.annule()) throw new InterruptedIOException("Annulé");
                        prog.avance(fait, total);
                    }
                }
                if (total >= 0 && fait != total) throw new IOException("Téléchargement incomplet (" + fait + "/" + total + ")");
            }
            return etag;
        } finally { c.disconnect(); }
    }

    @Override public byte[] lire(String bucket, String cle) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        telecharger(bucket, cle, null, b, null);
        return b.toByteArray();
    }

    @Override public String ecrire(String bucket, String cle, byte[] donnees, String type) throws IOException {
        Reponse r = requete("PUT", bucket, cle, null, donnees, type, null);
        return sansGuillemets(r.entete("ETag"));
    }

    /** Envoie un fichier : en une fois jusqu'à 16 Mo, en morceaux au-delà. Renvoie l'ETag. */
    @Override public String envoyer(String bucket, String cle, File f, String type, Progression prog) throws IOException {
        long taille = f.length();
        if (taille <= TAILLE_MORCEAU) return envoyerSimple(bucket, cle, f, 0, taille, type, null, prog, 0, taille);
        // Envoi en plusieurs morceaux
        TreeMap<String, String> q = new TreeMap<>();
        q.put("uploads", "");
        Document d = xml(requete("POST", bucket, cle, q, new byte[0], type, null));
        String id = texte(d.getDocumentElement(), "UploadId");
        List<String> etags = new ArrayList<>();
        try {
            long pos = 0;
            int num = 1;
            while (pos < taille) {
                long n = Math.min(TAILLE_MORCEAU, taille - pos);
                TreeMap<String, String> qp = new TreeMap<>();
                qp.put("partNumber", String.valueOf(num));
                qp.put("uploadId", id);
                String e = null;
                IOException derniere = null;
                for (int essai = 0; essai < 4 && e == null; essai++) {
                    try { e = envoyerSimple(bucket, cle, f, pos, n, null, qp, prog, pos, taille); }
                    catch (InterruptedIOException ie) { throw ie; }
                    catch (Erreur er) { if (er.http < 500) throw er; derniere = er; pause(essai); }
                    catch (IOException io) { derniere = io; pause(essai); }
                }
                if (e == null) throw derniere;
                etags.add(e);
                pos += n;
                num++;
            }
            StringBuilder sb = new StringBuilder("<CompleteMultipartUpload>");
            for (int i = 0; i < etags.size(); i++)
                sb.append("<Part><PartNumber>").append(i + 1).append("</PartNumber><ETag>\"").append(etags.get(i)).append("\"</ETag></Part>");
            sb.append("</CompleteMultipartUpload>");
            TreeMap<String, String> qc = new TreeMap<>();
            qc.put("uploadId", id);
            Reponse r = requete("POST", bucket, cle, qc, sb.toString().getBytes("UTF-8"), "application/xml", null);
            Document fin = xml(r);
            if ("Error".equals(fin.getDocumentElement().getNodeName()))
                throw new Erreur(500, texte(fin.getDocumentElement(), "Code"), texte(fin.getDocumentElement(), "Message"));
            return sansGuillemets(texte(fin.getDocumentElement(), "ETag"));
        } catch (IOException e) {
            try {
                TreeMap<String, String> qa = new TreeMap<>();
                qa.put("uploadId", id);
                requete("DELETE", bucket, cle, qa, null, null, null);
            } catch (IOException ignored) { }
            throw e;
        }
    }

    private String envoyerSimple(String bucket, String cle, File f, long debut, long n, String type,
                                 TreeMap<String, String> q, Progression prog, long base, long total) throws IOException {
        HttpURLConnection c = ouvrir("PUT", bucket, cle, q, type, "UNSIGNED-PAYLOAD");
        try {
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(n);
            try (RandomAccessFile raf = new RandomAccessFile(f, "r"); OutputStream out = c.getOutputStream()) {
                raf.seek(debut);
                byte[] buf = new byte[256 * 1024];
                long reste = n;
                while (reste > 0) {
                    int k = raf.read(buf, 0, (int) Math.min(buf.length, reste));
                    if (k < 0) throw new IOException("Fichier raccourci pendant l'envoi");
                    out.write(buf, 0, k);
                    reste -= k;
                    if (prog != null) {
                        if (prog.annule()) throw new InterruptedIOException("Annulé");
                        prog.avance(base + (n - reste), total);
                    }
                }
            }
            int code = c.getResponseCode();
            if (code >= 300) throw erreur(c, code);
            vider(c);
            return sansGuillemets(c.getHeaderField("ETag"));
        } finally { c.disconnect(); }
    }

    @Override public void supprimer(String bucket, String cle, String versionId) throws IOException {
        TreeMap<String, String> q = null;
        if (versionId != null) { q = new TreeMap<>(); q.put("versionId", versionId); }
        try { requete("DELETE", bucket, cle, q, null, null, null); }
        catch (Erreur e) { if (e.http != 404) throw e; }
    }

    /** Copie côté serveur (renommer, déplacer, restaurer une version). Limite S3 : 5 Go par copie. */
    @Override public void copier(String bucketSrc, String cleSrc, String versionSrc, String bucketDst, String cleDst) throws IOException {
        String source = "/" + bucketSrc + "/" + encoder(cleSrc, false);
        if (versionSrc != null) source += "?versionId=" + encoder(versionSrc, true);
        TreeMap<String, String> h = new TreeMap<>();
        h.put("x-amz-copy-source", source);
        h.put("x-amz-metadata-directive", "COPY");
        Reponse r = requete("PUT", bucketDst, cleDst, null, new byte[0], null, h);
        Document d = xml(r);
        if (d != null && "Error".equals(d.getDocumentElement().getNodeName()))
            throw new Erreur(500, texte(d.getDocumentElement(), "Code"), texte(d.getDocumentElement(), "Message"));
    }

    @Override public void deplacer(String bucketSrc, String cleSrc, String bucketDst, String cleDst) throws IOException {
        copier(bucketSrc, cleSrc, null, bucketDst, cleDst);
        supprimer(bucketSrc, cleSrc, null);
    }

    /** L'ETag d'un objet envoyé en une fois est le MD5 de son contenu. */
    @Override public boolean memeContenu(Objet o, File f) throws IOException {
        return o.taille == f.length() && o.etag.equalsIgnoreCase(empreinte(f, "MD5"));
    }

    @Override public boolean vraisDossiers() { return false; }

    @Override public List<Version> versions(String bucket, String prefixe) throws IOException {
        List<Version> res = new ArrayList<>();
        String marqueCle = null, marqueVersion = null;
        do {
            TreeMap<String, String> q = new TreeMap<>();
            q.put("versions", "");
            q.put("max-keys", "1000");
            if (prefixe != null && !prefixe.isEmpty()) q.put("prefix", prefixe);
            if (marqueCle != null) q.put("key-marker", marqueCle);
            if (marqueVersion != null) q.put("version-id-marker", marqueVersion);
            Document d = xml(requete("GET", bucket, "", q, null, null, null));
            NodeList enfants = d.getDocumentElement().getChildNodes();
            for (int i = 0; i < enfants.getLength(); i++) {
                Node n = enfants.item(i);
                if (!(n instanceof Element)) continue;
                String nom = n.getNodeName();
                boolean marque = nom.equals("DeleteMarker");
                if (!marque && !nom.equals("Version")) continue;
                Element e = (Element) n;
                Version v = new Version();
                v.cle = texte(e, "Key");
                v.versionId = texte(e, "VersionId");
                v.derniere = "true".equalsIgnoreCase(texte(e, "IsLatest"));
                v.date = date(texte(e, "LastModified"));
                v.suppression = marque;
                if (!marque) { v.taille = parseLong(texte(e, "Size")); v.etag = sansGuillemets(texte(e, "ETag")); }
                res.add(v);
            }
            Element r = d.getDocumentElement();
            boolean suite = "true".equalsIgnoreCase(texte(r, "IsTruncated"));
            marqueCle = suite ? texte(r, "NextKeyMarker") : null;
            marqueVersion = suite ? texte(r, "NextVersionIdMarker") : null;
            if (marqueCle != null && marqueCle.isEmpty()) marqueCle = null;
            if (marqueVersion != null && marqueVersion.isEmpty()) marqueVersion = null;
        } while (marqueCle != null);
        return res;
    }

    /** « Enabled », « Suspended » ou « » (jamais activé). */
    @Override public String versioning(String bucket) throws IOException {
        TreeMap<String, String> q = new TreeMap<>();
        q.put("versioning", "");
        Document d = xml(requete("GET", bucket, "", q, null, null, null));
        return d == null ? "" : texte(d.getDocumentElement(), "Status");
    }

    @Override public void activerVersioning(String bucket) throws IOException {
        TreeMap<String, String> q = new TreeMap<>();
        q.put("versioning", "");
        String corps = "<VersioningConfiguration xmlns=\"http://s3.amazonaws.com/doc/2006-03-01/\"><Status>Enabled</Status></VersioningConfiguration>";
        requete("PUT", bucket, "", q, corps.getBytes("UTF-8"), "application/xml", null);
    }

    // ------------------------------------------------------------------ requêtes signées

    private static final class Reponse {
        int code;
        byte[] corps;
        Map<String, List<String>> entetes;
        String entete(String n) {
            if (entetes == null) return null;
            for (Map.Entry<String, List<String>> e : entetes.entrySet())
                if (e.getKey() != null && e.getKey().equalsIgnoreCase(n) && !e.getValue().isEmpty()) return e.getValue().get(0);
            return null;
        }
    }

    /** Requête complète en mémoire, avec 3 nouveaux essais sur les coupures réseau et les erreurs 5xx. */
    private Reponse requete(String methode, String bucket, String cle, TreeMap<String, String> q, byte[] corps,
                            String type, TreeMap<String, String> plus) throws IOException {
        IOException derniere = null;
        for (int essai = 0; essai < 4; essai++) {
            try {
                return requeteUneFois(methode, bucket, cle, q, corps, type, plus);
            } catch (Erreur e) {
                if (e.http < 500 && !"SlowDown".equals(e.code)) throw e;
                derniere = e;
            } catch (InterruptedIOException e) {
                if (!(e instanceof java.net.SocketTimeoutException)) throw e;
                derniere = e;
            } catch (java.net.UnknownHostException e) {
                throw e;
            } catch (IOException e) {
                derniere = e;
            }
            pause(essai);
        }
        throw derniere;
    }

    private Reponse requeteUneFois(String methode, String bucket, String cle, TreeMap<String, String> q, byte[] corps,
                                   String type, TreeMap<String, String> plus) throws IOException {
        String hash = corps == null ? sha256Hex(new byte[0]) : sha256Hex(corps);
        HttpURLConnection c = ouvrir(methode, bucket, cle, q, type, hash, plus);
        try {
            if (corps != null && (methode.equals("PUT") || methode.equals("POST"))) {
                c.setDoOutput(true);
                c.setFixedLengthStreamingMode(corps.length);
                try (OutputStream o = c.getOutputStream()) { o.write(corps); }
            }
            int code = c.getResponseCode();
            if (code >= 300) throw erreur(c, code);
            Reponse r = new Reponse();
            r.code = code;
            r.entetes = c.getHeaderFields();
            if (!methode.equals("HEAD")) {
                try (InputStream in = c.getInputStream()) { r.corps = toutLire(in); }
            }
            return r;
        } finally { c.disconnect(); }
    }

    private HttpURLConnection ouvrir(String methode, String bucket, String cle, TreeMap<String, String> q,
                                     String type, String hashCorps) throws IOException {
        return ouvrir(methode, bucket, cle, q, type, hashCorps, null);
    }

    private HttpURLConnection ouvrir(String methode, String bucket, String cle, TreeMap<String, String> q,
                                     String type, String hashCorps, TreeMap<String, String> plus) throws IOException {
        String chemin = "/";
        if (bucket != null && !bucket.isEmpty()) {
            chemin += bucket;
            if (cle != null && !cle.isEmpty()) chemin += "/" + encoder(cle, false);
            else chemin += "/";
        }
        StringBuilder requeteCanon = new StringBuilder();
        if (q != null) for (Map.Entry<String, String> e : q.entrySet()) {
            if (requeteCanon.length() > 0) requeteCanon.append('&');
            requeteCanon.append(encoder(e.getKey(), true)).append('=').append(encoder(e.getValue(), true));
        }
        URL url = new URL(endpoint + chemin + (requeteCanon.length() > 0 ? "?" + requeteCanon : ""));
        String hote = url.getHost() + (url.getPort() > 0 && url.getPort() != url.getDefaultPort() ? ":" + url.getPort() : "");

        SimpleDateFormat f = new SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        String amzDate = f.format(new Date());
        String jour = amzDate.substring(0, 8);

        TreeMap<String, String> h = new TreeMap<>();
        h.put("host", hote);
        h.put("x-amz-content-sha256", hashCorps);
        h.put("x-amz-date", amzDate);
        if (plus != null) for (Map.Entry<String, String> e : plus.entrySet()) h.put(e.getKey().toLowerCase(Locale.US), e.getValue());

        StringBuilder canonEntetes = new StringBuilder(), signes = new StringBuilder();
        for (Map.Entry<String, String> e : h.entrySet()) {
            canonEntetes.append(e.getKey()).append(':').append(e.getValue().trim()).append('\n');
            if (signes.length() > 0) signes.append(';');
            signes.append(e.getKey());
        }
        String canon = methode + "\n" + chemin + "\n" + requeteCanon + "\n" + canonEntetes + "\n" + signes + "\n" + hashCorps;
        String portee = jour + "/" + region + "/s3/aws4_request";
        String aSigner = "AWS4-HMAC-SHA256\n" + amzDate + "\n" + portee + "\n" + sha256Hex(canon.getBytes("UTF-8"));
        byte[] k = hmac(("AWS4" + cleSecrete).getBytes("UTF-8"), jour);
        k = hmac(k, region);
        k = hmac(k, "s3");
        k = hmac(k, "aws4_request");
        String signature = hex(hmac(k, aSigner));

        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        c.setRequestMethod(methode);
        c.setConnectTimeout(delaiConnexion);
        c.setReadTimeout(delaiLecture);
        c.setUseCaches(false);
        c.setInstanceFollowRedirects(false);
        for (Map.Entry<String, String> e : h.entrySet()) if (!e.getKey().equals("host")) c.setRequestProperty(e.getKey(), e.getValue());
        c.setRequestProperty("Authorization", "AWS4-HMAC-SHA256 Credential=" + cleAcces + "/" + portee
                + ", SignedHeaders=" + signes + ", Signature=" + signature);
        if (type != null) c.setRequestProperty("Content-Type", type);
        c.setRequestProperty("User-Agent", "Cirrova-Android");
        return c;
    }

    private static Erreur erreur(HttpURLConnection c, int code) {
        String cd = "", msg = "";
        try {
            InputStream es = c.getErrorStream();
            if (es != null) {
                byte[] b = toutLire(es);
                if (b.length > 0) {
                    Document d = parser(b);
                    if (d != null) { cd = texte(d.getDocumentElement(), "Code"); msg = texte(d.getDocumentElement(), "Message"); }
                }
            }
        } catch (Exception ignored) { }
        if (cd.isEmpty()) cd = code == 404 ? "NoSuchKey" : code == 403 ? "AccessDenied" : "HTTP" + code;
        return new Erreur(code, cd, msg);
    }

    private static void vider(HttpURLConnection c) {
        try (InputStream in = c.getInputStream()) { toutLire(in); } catch (IOException ignored) { }
    }

    // ------------------------------------------------------------------ outils

    /** Message d'erreur en français, comme l'appli Windows. */
    public static String traduire(Throwable e) {
        if (e instanceof Erreur) {
            Erreur s = (Erreur) e;
            switch (s.code) {
                case "NoSuchBucket": return "Ce bucket n'existe pas (vérifie le nom et la région).";
                case "InvalidAccessKeyId": return "Clé d'accès inconnue : vérifie l'Access Key.";
                case "SignatureDoesNotMatch": return "Clé secrète incorrecte (ou mauvaise région).";
                case "AccessDenied": return "Accès refusé : cette clé n'a pas les droits sur ce bucket.";
                case "DossierIntrouvable": return "Ce dossier est introuvable sur le service.";
                case "NoSuchKey": return "Fichier introuvable dans le cloud (supprimé par un autre appareil ?).";
                case "AuthorizationHeaderMalformed": return "Région incorrecte pour ce compte.";
                case "RequestTimeTooSkewed": return "L'heure du téléphone est décalée : active l'heure automatique.";
                case "EntityTooLarge": return "Fichier trop gros pour cette opération.";
                case "QuotaExceeded": return "Quota du compte dépassé.";
                default: return s.getMessage();
            }
        }
        if (e instanceof java.net.UnknownHostException) return "Pas de connexion Internet (ou adresse du serveur incorrecte).";
        if (e instanceof java.net.SocketTimeoutException) return "Le serveur ne répond pas (délai dépassé).";
        if (e instanceof javax.net.ssl.SSLException) return "Connexion sécurisée impossible : " + e.getMessage();
        if (e instanceof InterruptedIOException) return "Annulé.";
        return e.getMessage() == null ? e.toString() : e.getMessage();
    }

    static String encoder(String s, boolean slash) {
        try {
            String e = URLEncoder.encode(s, "UTF-8").replace("+", "%20").replace("*", "%2A").replace("%7E", "~");
            return slash ? e : e.replace("%2F", "/");
        } catch (UnsupportedEncodingException x) { throw new RuntimeException(x); }
    }

    private static void pause(int essai) {
        try { Thread.sleep(500L * (1L << essai)); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
    }

    private static byte[] hmac(byte[] cle, String donnees) {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(cle, "HmacSHA256"));
            return m.doFinal(donnees.getBytes("UTF-8"));
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    /** Empreinte d'un fichier (« MD5 » : l'ETag d'un objet envoyé en une fois ; « SHA-256 » : les mises à jour). */
    public static String empreinte(File f, String algorithme) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            MessageDigest md = MessageDigest.getInstance(algorithme);
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            return hex(md.digest());
        } catch (java.security.NoSuchAlgorithmException e) { throw new IOException(e); }
    }

    public static String sha256Hex(byte[] b) {
        try { return hex(MessageDigest.getInstance("SHA-256").digest(b)); }
        catch (Exception e) { throw new RuntimeException(e); }
    }

    public static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x & 0xff));
        return sb.toString();
    }

    static byte[] toutLire(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        return b.toByteArray();
    }

    private static Document xml(Reponse r) throws IOException {
        if (r.corps == null || r.corps.length == 0) return null;
        Document d = parser(r.corps);
        if (d == null) throw new IOException("Réponse illisible du serveur");
        return d;
    }

    private static Document parser(byte[] b) {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(false);
            return f.newDocumentBuilder().parse(new ByteArrayInputStream(b));
        } catch (Exception e) { return null; }
    }

    /** Texte d'un enfant direct. */
    private static String texte(Element e, String nom) {
        if (e == null) return "";
        NodeList l = e.getChildNodes();
        for (int i = 0; i < l.getLength(); i++) {
            Node n = l.item(i);
            if (n instanceof Element && n.getNodeName().equals(nom)) return n.getTextContent();
        }
        return "";
    }

    private static long parseLong(String s) {
        try { return Long.parseLong(s.trim()); } catch (Exception e) { return 0; }
    }

    static String sansGuillemets(String s) {
        if (s == null) return "";
        return s.replace("\"", "").replace("&quot;", "").trim();
    }

    static long date(String s) {
        if (s == null || s.isEmpty()) return 0;
        String[] formats = {"yyyy-MM-dd'T'HH:mm:ss.SSSX", "yyyy-MM-dd'T'HH:mm:ssX"};
        for (String fm : formats) {
            try {
                SimpleDateFormat f = new SimpleDateFormat(fm, Locale.US);
                f.setTimeZone(TimeZone.getTimeZone("UTC"));
                return f.parse(s).getTime();
            } catch (ParseException ignored) { }
        }
        return 0;
    }

    private static SimpleDateFormat httpDate() {
        SimpleDateFormat f = new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("GMT"));
        return f;
    }
}
