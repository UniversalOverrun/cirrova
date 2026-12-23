package app.cirrova;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Comptes des services autres que S3, gardés dans le fichier chiffré du moteur, qui doit y réécrire les jetons renouvelés.
 * Le mot de passe de ce fichier et les secrets saisis sont protégés par Cles. Même réglages que Comptes.cs sur Windows.
 *
 * Chaque compte a un nom tiré au hasard (Lecteur.compte). Modifier un lecteur en crée un nouveau : l'ancien sert jusqu'à
 * « Enregistrer ».
 */
public final class Comptes {
    private static final String MOTEUR = "moteur";
    private static Rclone rclone;

    /** Secrets saisis. Vide = inchangé. */
    public static final class Secrets {
        public String motDePasse = "", cle = "", phrase = "";

        String json() { return Rclone.objet("motDePasse", motDePasse, "cle", cle, "phrase", phrase).toString(); }

        static Secrets lire(Context c, Lecteur l) {
            Secrets s = new Secrets();
            String[] k = Cles.lire(c, l.id);
            if (k == null) return s;
            try {
                JSONObject o = new JSONObject(k[1]);
                s.motDePasse = o.optString("motDePasse");
                s.cle = o.optString("cle");
                s.phrase = o.optString("phrase");
            } catch (JSONException ignored) { }   // clés S3 : le lecteur change de service
            return s;
        }
    }

    public static synchronized Rclone rclone(Context c) {
        if (rclone != null) return rclone;
        String[] k = Cles.lire(c, MOTEUR);
        if (k == null) {
            k = new String[]{"moteur", Rclone.hasard()};
            Cles.enregistrer(c, MOTEUR, k[0], k[1]);
            new File(c.getNoBackupFilesDir(), "comptes.conf").delete();   // illisible sans son mot de passe
        }
        rclone = new Rclone(new File(c.getApplicationInfo().nativeLibraryDir, "librclone.so"), c.getNoBackupFilesDir(), new File(c.getCacheDir(), "moteur"), k[1]);
        return rclone;
    }

    static String type(String fournisseur) {
        switch (fournisseur) {
            case Lecteur.AZURE: return "azureblob";
            case Lecteur.GOOGLE_DRIVE: return "drive";
            default: return fournisseur.toLowerCase(Locale.ROOT);
        }
    }

    static JSONObject parametres(Lecteur l, Secrets s) {
        JSONObject p = new JSONObject();
        try {
            switch (l.fournisseur) {
                case Lecteur.AZURE:
                    return p.put("account", l.utilisateur).put("key", s.motDePasse).put("directory_markers", "true");
                case Lecteur.GOOGLE_DRIVE:
                    // Un document Google apparaît comme une page qui l'ouvre dans le navigateur.
                    return p.put("client_id", l.utilisateur).put("client_secret", s.motDePasse).put("scope", "drive").put("export_formats", "link.html");
                case Lecteur.ONEDRIVE: case Lecteur.DROPBOX: case Lecteur.BOX: return p;
                case Lecteur.WEBDAV:
                    return p.put("url", l.hote).put("vendor", l.typeWebDav).put("user", l.utilisateur).put("pass", s.motDePasse);
            }
            p.put("host", l.hote).put("port", l.port > 0 ? String.valueOf(l.port) : "").put("user", l.utilisateur);
            if (!l.parCle()) p.put("pass", s.motDePasse);
            switch (l.fournisseur) {
                case Lecteur.SFTP:
                    p.put("shell_type", "none");   // fichiers seulement, aucune commande lancée sur le serveur
                    if (l.parCle()) p.put("key_pem", s.cle.replace("\r", "").trim().replace("\n", "\\n")).put("key_file_pass", s.phrase);
                    break;
                case Lecteur.FTP:
                    p.put("explicit_tls", String.valueOf(l.securiteFtp.equals("explicite"))).put("tls", String.valueOf(l.securiteFtp.equals("implicite")));
                    break;
                case Lecteur.SMB:                  // « DOMAINE\\utilisateur », comme dans Windows
                    int i = l.utilisateur.indexOf('\\');
                    p.put("domain", i > 0 ? l.utilisateur.substring(0, i).trim() : "WORKGROUP").put("user", l.utilisateur.substring(i + 1).trim());
                    break;
            }
            return p;
        } catch (JSONException e) { throw new IllegalStateException(e); }
    }

    /**
     * Crée le compte et renvoie son nom. Pour Google Drive, Dropbox, OneDrive et Box, attend que l'utilisateur ait accepté sur
     * la page donnée par Rclone.lien(). ancien : compte dont garder l'identité du serveur SFTP, ou null.
     */
    static String creer(Rclone r, Lecteur l, Secrets s, String ancien) throws IOException {
        String nom = "c" + Rclone.hasard().substring(0, 12);
        try {
            JSONObject p = parametres(l, s);
            if (ancien != null && l.fournisseur.equals(Lecteur.SFTP)) {
                String connu = r.appeler("config/get", Rclone.objet("name", ancien)).optString("host_keys");
                if (!connu.isEmpty()) p.put("host_keys", connu);
            }
            if (l.fournisseur.equals(Lecteur.ONEDRIVE)) connecterOneDrive(r, nom);
            else r.appeler("config/create", Rclone.objet("name", nom, "type", type(l.fournisseur), "parameters", p, "opt", Rclone.objet("obscure", true)),
                    l.parNavigateur() ? 0 : 120_000);
            return nom;
        } catch (JSONException e) { throw new IOException(e); }
        catch (IOException e) { oublier(r, nom); throw e; }
    }

    /**
     * OneDrive : certains comptes ont plusieurs espaces, dont des espaces techniques illisibles. Laissé seul, rclone prend le
     * premier. On répond donc à ses questions, avec l'espace que Microsoft désigne comme celui de l'utilisateur.
     */
    private static void connecterOneDrive(Rclone r, String nom) throws IOException, JSONException {
        JSONObject etape = r.appeler("config/create", Rclone.objet("name", nom, "type", "onedrive", "parameters", new JSONObject(), "opt", Rclone.objet("nonInteractive", true)), 0);
        for (int i = 0; !etape.optString("State").isEmpty(); i++) {
            if (!etape.optString("Error").isEmpty()) throw Rclone.erreur(etape.optString("Error"));
            if (i > 20) throw new IOException("OneDrive : trop de questions");
            String reponse = etape.optString("Result");
            JSONObject question = etape.optJSONObject("Option");
            if (question != null) {
                reponse = question.isNull("Default") ? "" : question.optString("Default");
                if (question.optString("Name").equals("config_driveid")) {
                    JSONObject jeton = new JSONObject(r.appeler("config/get", Rclone.objet("name", nom)).optString("token"));
                    String principal = espacePrincipal(jeton.optString("access_token"));
                    JSONArray choix = question.optJSONArray("Examples");
                    for (int k = 0; choix != null && k < choix.length(); k++) if (choix.getJSONObject(k).optString("Value").equals(principal)) reponse = principal;
                }
            }
            etape = r.appeler("config/update", Rclone.objet("name", nom, "parameters", new JSONObject(),
                    "opt", Rclone.objet("nonInteractive", true, "continue", true, "state", etape.optString("State"), "result", reponse)), 0);
        }
    }

    private static String espacePrincipal(String jeton) {
        try {
            HttpURLConnection h = (HttpURLConnection) new URL("https://graph.microsoft.com/v1.0/me/drive?$select=id").openConnection();
            h.setConnectTimeout(20_000);
            h.setReadTimeout(30_000);
            h.setRequestProperty("Authorization", "Bearer " + jeton);
            try (InputStream in = h.getInputStream()) { return new JSONObject(new String(S3.toutLire(in), StandardCharsets.UTF_8)).optString("id", "?"); }
            finally { h.disconnect(); }
        } catch (IOException | JSONException e) { return "?"; }   // rclone garde alors son choix
    }

    /** Vérifie que le compte répond. L'identité d'un serveur SFTP est retenue à la première connexion ; une autre est ensuite refusée. */
    static void tester(Rclone r, Lecteur l) throws IOException {
        if (l.fournisseur.equals(Lecteur.SFTP) && r.appeler("config/get", Rclone.objet("name", l.compte)).optString("host_keys").isEmpty())
            r.appeler("operations/list", Rclone.objet("fs", l.compte + ",pin_host_key=true:", "remote", "", "opt", Rclone.objet("noMimeType", true)), 60_000);
        Cloud c = new Compte(r, l.compte, l.racine, l.avecBuckets());
        if (l.tous()) { c.buckets(); return; }
        for (String b : l.buckets()) c.lister(b, "", true);
    }

    static void oublier(Rclone r, String nom) {
        if (nom.isEmpty()) return;
        try { r.appeler("config/delete", Rclone.objet("name", nom)); r.appeler("fscache/clear", new JSONObject()); } catch (IOException ignored) { }
    }

    /** Efface le compte de ce téléphone. Rien n'est supprimé dans le cloud. */
    public static void supprimer(Context c, Lecteur l) {
        if (l.compte.isEmpty()) return;
        final Context app = c.getApplicationContext();
        Ui.travail.execute(() -> oublier(rclone(app), l.compte));
    }
}
