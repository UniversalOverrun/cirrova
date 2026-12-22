package app.cirrova;

import android.content.Context;
import java.util.*;
import org.json.JSONException;
import org.json.JSONObject;

/** Un lecteur : un compte S3, un ou plusieurs buckets, un nom. Les clés sont à part (Cles). */
public final class Lecteur {
    public static final String TOUS = "(tous les buckets)";
    public static final String OVH = "OVH", STORJ = "Storj", AUTRE = "AutreS3";
    public static final String[] REGIONS_OVH = {
        "gra", "rbx", "sbg", "eu-west-par", "eu-south-mil", "de", "uk", "waw",
        "bhs", "ca-east-tor", "sgp", "ap-southeast-syd", "ap-south-mum"
    };

    public String id = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    public String fournisseur = OVH;
    public String region = "gra";
    public String endpointPerso = "";
    public String regionPerso = "";
    public String bucket = "";
    public String nom = "Cirrova";
    public int rafraichissement = 30;

    private transient S3 client;
    private transient String empreinteClient;

    public boolean tous() { return TOUS.equals(bucket.trim()); }

    public List<String> buckets() {
        List<String> l = new ArrayList<>();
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
            default: return endpointPerso.trim();
        }
    }

    public String regionSignature() {
        switch (fournisseur) {
            case OVH: return region.trim().toLowerCase(Locale.ROOT);
            case STORJ: return "us-east-1";
            default: return regionPerso.trim().isEmpty() ? "us-east-1" : regionPerso.trim();
        }
    }

    public String nomFournisseur() {
        switch (fournisseur) {
            case OVH: return "OVHcloud";
            case STORJ: return "Storj";
            default: return "Autre S3";
        }
    }

    public String resume() {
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

    public synchronized S3 client(Context ctx) throws java.io.IOException {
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
        String[] c = Cles.lire(ctx, id);
        return c != null && c[0].length() >= 4 ? "…" + c[0].substring(c[0].length() - 4) : "?";
    }

    public JSONObject json() {
        JSONObject o = new JSONObject();
        try {
            o.put("id", id).put("fournisseur", fournisseur).put("region", region).put("endpointPerso", endpointPerso)
             .put("regionPerso", regionPerso).put("bucket", bucket).put("nom", nom).put("rafraichissement", rafraichissement);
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
        return l;
    }

    public Lecteur copie() { Lecteur l = depuis(json()); return l; }
}
