package app.cirrova;

import android.content.Context;
import java.util.*;
import org.json.JSONException;
import org.json.JSONObject;

/** Un lecteur : un compte, un ou plusieurs buckets (ou un dossier de départ), un nom. Les clés sont à part (Cles). */
public final class Lecteur {
    public static final String TOUS = "(tous les buckets)";
    public static final String OVH = "OVH", STORJ = "Storj", AUTRE = "AutreS3", B2 = "BackblazeB2", AWS = "AmazonS3", GOOGLE_CLOUD = "GoogleCloud",
            AZURE = "Azure", GOOGLE_DRIVE = "GoogleDrive", ONEDRIVE = "OneDrive", DROPBOX = "Dropbox", BOX = "Box",
            WEBDAV = "WebDav", SFTP = "Sftp", FTP = "Ftp", SMB = "Smb";
    /** Tous les services, dans l'ordre de la liste, avec leur nom affiché. */
    public static final Map<String, String> SERVICES = new LinkedHashMap<>();
    static {
        String[] s = {OVH, "OVHcloud", STORJ, "Storj", B2, "Backblaze B2", AWS, "Amazon S3", GOOGLE_CLOUD, "Google Cloud Storage", AUTRE, "Autre S3",
            AZURE, "Microsoft Azure", GOOGLE_DRIVE, "Google Drive", ONEDRIVE, "OneDrive", DROPBOX, "Dropbox", BOX, "Box",
            WEBDAV, "WebDAV (Nextcloud, ownCloud…)", SFTP, "SFTP", FTP, "FTP / FTPS", SMB, "SMB (partage Windows, NAS)"};
        for (int i = 0; i < s.length; i += 2) SERVICES.put(s[i], s[i + 1]);
    }
    private static final Set<String> SERVICES_S3 = new HashSet<>(Arrays.asList(OVH, STORJ, B2, AWS, GOOGLE_CLOUD, AUTRE));
    public static final String SANS_VERSIONS = "Les anciennes versions et la corbeille de Cirrova marchent avec les clouds S3 (OVHcloud, Storj, Backblaze B2, "
            + "Amazon S3…). Pour ce service, utilise la corbeille et l'historique de son propre site, s'il en a.";
    public static final String[] REGIONS_OVH = {
        "gra", "rbx", "sbg", "eu-west-par", "eu-south-mil", "de", "uk", "waw",
        "bhs", "ca-east-tor", "sgp", "ap-southeast-syd", "ap-south-mum"
    };
    public static final String[] REGIONS_B2 = {"eu-central-003", "us-west-000", "us-west-001", "us-west-002", "us-west-004", "us-east-005", "ca-east-006"};
    public static final String[] REGIONS_AWS = {
        "eu-west-3", "eu-west-1", "eu-west-2", "eu-central-1", "eu-south-1", "eu-north-1", "us-east-1", "us-east-2", "us-west-1", "us-west-2", "ca-central-1"
    };

    /** Régions proposées, vide si le service n'en a pas. */
    public static String[] regions(String fournisseur) {
        switch (fournisseur) {
            case OVH: return REGIONS_OVH;
            case B2: return REGIONS_B2;
            case AWS: return REGIONS_AWS;
            default: return new String[0];
        }
    }

    public String id = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    public String fournisseur = OVH;
    public String region = "gra";
    public String endpointPerso = "";
    public String regionPerso = "";
    public String bucket = "";
    public String nom = "Cirrova";
    public int rafraichissement = 30;
    // Services autres que S3
    public String compte = "";          // nom dans le fichier du moteur (Comptes)
    public String hote = "", utilisateur = "", racine = "";
    public int port;                    // 0 = celui par défaut
    public String securiteFtp = "explicite", typeWebDav = "nextcloud", connexionSftp = "mot de passe";

    private transient S3 client;
    private transient String empreinteClient;

    public boolean estS3() { return SERVICES_S3.contains(fournisseur); }
    /** Vrai si le compte contient des buckets (ou des conteneurs Azure) ; sinon il est montré comme un seul, Compte.BUCKET. */
    public boolean avecBuckets() { return estS3() || fournisseur.equals(AZURE); }
    public boolean parNavigateur() { return Arrays.asList(GOOGLE_DRIVE, ONEDRIVE, DROPBOX, BOX).contains(fournisseur); }
    public boolean parCle() { return fournisseur.equals(SFTP) && connexionSftp.equals("clé"); }
    /** Corbeille et anciennes versions : le versioning S3, que Google Cloud ne propose pas de façon compatible. */
    public boolean versionsDisponibles() { return estS3() && !fournisseur.equals(GOOGLE_CLOUD); }

    public boolean tous() { return avecBuckets() && TOUS.equals(bucket.trim()); }

    public List<String> buckets() {
        List<String> l = new ArrayList<>();
        if (!avecBuckets()) { l.add(Compte.BUCKET); return l; }
        if (tous()) return l;
        for (String b : bucket.split(",")) if (!b.trim().isEmpty()) l.add(b.trim());
        return l;
    }

    public boolean multi() { return !tous() && buckets().size() > 1; }

    /** Ce bucket fait-il partie du lecteur ? */
    public boolean montre(String b) { return tous() || buckets().contains(b); }

    /** Bucket où la 0.2.0 rangeait son historique (le premier choisi) : sert à la conversion. */
    public String bucketJournal() { List<String> b = buckets(); return b.isEmpty() ? null : b.get(0); }

    public String endpoint() {
        switch (fournisseur) {
            case OVH: return "https://s3." + region.trim().toLowerCase(Locale.ROOT) + ".io.cloud.ovh.net";
            case STORJ: return "https://gateway.storjshare.io";
            case B2: return "https://s3." + region.trim().toLowerCase(Locale.ROOT) + ".backblazeb2.com";
            case AWS: return "https://s3." + region.trim().toLowerCase(Locale.ROOT) + ".amazonaws.com";
            case GOOGLE_CLOUD: return "https://storage.googleapis.com";
            default: return endpointPerso.trim();
        }
    }

    public String regionSignature() {
        switch (fournisseur) {
            case OVH: case B2: case AWS: return region.trim().toLowerCase(Locale.ROOT);
            case STORJ: return "us-east-1";
            case GOOGLE_CLOUD: return "auto";
            default: return regionPerso.trim().isEmpty() ? "us-east-1" : regionPerso.trim();
        }
    }

    public String nomFournisseur() {
        String n = SERVICES.get(fournisseur);
        return n == null ? fournisseur : n;
    }

    public String resume() {
        if (!avecBuckets()) {
            String lieu = hote + (racine.isEmpty() || racine.startsWith("/") ? racine : "/" + racine);
            return nomFournisseur() + " · " + (lieu.isEmpty() ? "tout le compte" : hote.isEmpty() ? lieu.substring(1) : lieu);
        }
        return nomFournisseur() + " · " + (tous() ? "tous les buckets" : String.join(", ", buckets()));
    }

    /** Identifiant du dossier racine dans le fournisseur de documents. */
    public String racine() { return id + ":" + (tous() || multi() ? "" : buckets().get(0) + "/"); }

    /** Chemin tel qu'affiché dans le lecteur (et dans l'historique, comme rclone) : sans le bucket s'il est unique. */
    public String relatif(String chemin) {
        if (tous() || multi()) return chemin;
        String b = buckets().get(0) + "/";
        return chemin.startsWith(b) ? chemin.substring(b.length()) : chemin;
    }

    public synchronized Cloud client(Context ctx) throws java.io.IOException {
        if (!estS3()) {
            if (compte.isEmpty()) throw new java.io.IOException("Compte absent pour « " + nom + " » : ouvre « Modifier » et connecte-toi à nouveau.");
            return new Compte(Comptes.rclone(ctx), compte, racine, avecBuckets());
        }
        String[] c = Cles.lire(ctx, id);
        if (c == null) throw new java.io.IOException("Clés absentes pour « " + nom + " » : ouvre « Gérer les lecteurs » et saisis-les à nouveau.");
        String emp = endpoint() + "|" + regionSignature() + "|" + c[0] + "|" + c[1].hashCode();
        if (client == null || !emp.equals(empreinteClient)) {
            client = new S3(endpoint(), regionSignature(), c[0], c[1]);
            empreinteClient = emp;
        }
        return client;
    }

    /** Les 4 derniers caractères de la clé d'accès, comme l'appli Windows (jamais la clé secrète). */
    public String suffixeCle(Context ctx) {
        if (!estS3()) return "—";
        String[] c = Cles.lire(ctx, id);
        return c != null && c[0].length() >= 4 ? "…" + c[0].substring(c[0].length() - 4) : "?";
    }

    public JSONObject json() {
        JSONObject o = new JSONObject();
        try {
            o.put("id", id).put("fournisseur", fournisseur).put("region", region).put("endpointPerso", endpointPerso)
             .put("regionPerso", regionPerso).put("bucket", bucket).put("nom", nom).put("rafraichissement", rafraichissement);
            if (!estS3()) o.put("compte", compte).put("hote", hote).put("port", port).put("utilisateur", utilisateur).put("racine", racine)
                .put("securiteFtp", securiteFtp).put("typeWebDav", typeWebDav).put("connexionSftp", connexionSftp);
        } catch (JSONException e) { throw new RuntimeException(e); }
        return o;
    }

    public static Lecteur depuis(JSONObject o) {
        Lecteur l = new Lecteur();
        l.id = o.optString("id", l.id);
        l.fournisseur = o.optString("fournisseur", OVH);
        l.region = o.optString("region", "gra");
        l.endpointPerso = o.optString("endpointPerso", "");
        l.regionPerso = o.optString("regionPerso", "");
        l.bucket = o.optString("bucket", "");
        l.nom = o.optString("nom", "Cloud");
        l.rafraichissement = Math.max(15, o.optInt("rafraichissement", 30));
        l.compte = o.optString("compte", "");
        l.hote = o.optString("hote", "");
        l.port = o.optInt("port", 0);
        l.utilisateur = o.optString("utilisateur", "");
        l.racine = o.optString("racine", "");
        l.securiteFtp = o.optString("securiteFtp", l.securiteFtp);
        l.typeWebDav = o.optString("typeWebDav", l.typeWebDav);
        l.connexionSftp = o.optString("connexionSftp", l.connexionSftp);
        return l;
    }

    public Lecteur copie() { Lecteur l = depuis(json()); return l; }
}
