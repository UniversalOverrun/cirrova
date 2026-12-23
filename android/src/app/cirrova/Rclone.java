package app.cirrova;

import java.io.*;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Le moteur rclone, livré avec l'appli (dossier android/moteur). Il tourne à côté d'elle et ne répond qu'à elle : adresse
 * interne au téléphone, mot de passe tiré au hasard à chaque lancement. Lancé à la première demande, relancé s'il s'arrête.
 * Les comptes sont dans un fichier chiffré. Sans classe d'Android : les essais tournent aussi sur un PC.
 */
public final class Rclone {
    private static final Pattern LIEN = Pattern.compile("go to the following link: (http://\\S+)");
    private static final int COURT = 120_000;

    private final File programme, dossier, temporaire;
    private final String motDePasseComptes;
    private Process processus;
    private String adresse, autorisation;
    private volatile String lien, derniereErreur = "";

    /** programme : l'exécutable ; dossier : où garder les comptes ; motDePasseComptes : celui de leur fichier chiffré. */
    public Rclone(File programme, File dossier, File temporaire, String motDePasseComptes) {
        this.programme = programme;
        this.dossier = dossier;
        this.temporaire = temporaire;
        this.motDePasseComptes = motDePasseComptes;
    }

    static String hasard() {
        byte[] b = new byte[24];
        new SecureRandom().nextBytes(b);
        return S3.hex(b);
    }

    private static boolean tourne(Process p) {
        if (p == null) return false;
        try { p.exitValue(); return false; } catch (IllegalThreadStateException e) { return true; }
    }

    private synchronized void demarrer() throws IOException {
        if (tourne(processus)) return;
        dossier.mkdirs();
        temporaire.mkdirs();
        // Restes d'un moteur arrêté pendant un envoi.
        File[] restes = temporaire.listFiles();
        if (restes != null) for (File f : restes) f.delete();
        int port;
        try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) { port = s.getLocalPort(); }
        String mdp = hasard();
        ProcessBuilder b = new ProcessBuilder(programme.getPath(), "rcd", "--rc-addr", "127.0.0.1:" + port, "--rc-serve",
                "--contimeout", "20s", "--timeout", "60s", "--low-level-retries", "3", "--retries", "1");
        Map<String, String> env = b.environment();
        env.put("RCLONE_CONFIG", new File(dossier, "comptes.conf").getPath());
        env.put("RCLONE_CONFIG_PASS", motDePasseComptes);
        env.put("RCLONE_RC_USER", "cirrova");
        env.put("RCLONE_RC_PASS", mdp);
        env.put("RCLONE_CACHE_DIR", temporaire.getPath());
        env.put("TMPDIR", temporaire.getPath());
        env.put("HOME", dossier.getPath());
        b.redirectErrorStream(true);
        final Process p = b.start();
        processus = p;
        adresse = "http://127.0.0.1:" + port + "/";
        autorisation = "Basic " + Base64.getEncoder().encodeToString(("cirrova:" + mdp).getBytes(StandardCharsets.UTF_8));
        Thread t = new Thread(() -> suivre(p), "moteur");
        t.setDaemon(true);
        t.start();
        for (int i = 0; ; i++) {
            try { poster("rc/noopauth", new JSONObject(), 5000); break; }
            catch (ConnectException e) {
                if (!tourne(p) || i > 100) { arreter(); throw new IOException("Le moteur ne démarre pas : " + derniereErreur); }
                try { Thread.sleep(100); } catch (InterruptedException x) { throw new InterruptedIOException("Annulé"); }
            }
        }
        // Sans cela, un nouveau fichier de comptes serait écrit en clair.
        poster("config/unlock", objet("configPassword", motDePasseComptes), COURT);
    }

    /** Lit les messages du moteur : le lien de connexion à ouvrir, et la dernière erreur. */
    private void suivre(Process p) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String s;
            while ((s = r.readLine()) != null) {
                Matcher m = LIEN.matcher(s);
                if (m.find()) lien = m.group(1);
                else if (!s.isEmpty()) derniereErreur = s;
            }
        } catch (IOException ignored) { }
    }

    /** Page où l'utilisateur accepte la connexion, dès que le moteur la donne ; sinon null. */
    public String lien() { return lien; }
    public void oublierLien() { lien = null; }

    public synchronized void arreter() {
        if (processus != null) processus.destroy();
        processus = null;
    }

    File temporaire() throws IOException { demarrer(); return temporaire; }

    static JSONObject objet(Object... nomsEtValeurs) {
        try {
            JSONObject o = new JSONObject();
            for (int i = 0; i < nomsEtValeurs.length; i += 2) o.put((String) nomsEtValeurs[i], nomsEtValeurs[i + 1]);
            return o;
        } catch (JSONException e) { throw new IllegalArgumentException(e); }
    }

    // ------------------------------------------------------------------ demandes

    public JSONObject appeler(String commande, JSONObject corps) throws IOException { return appeler(commande, corps, COURT); }

    /** delai = 0 : attend sans limite (connexion dans le navigateur). */
    public JSONObject appeler(String commande, JSONObject corps, int delai) throws IOException {
        demarrer();
        try { return poster(commande, corps, delai); }
        catch (ConnectException e) {      // moteur arrêté par Android entre-temps
            demarrer();
            return poster(commande, corps, delai);
        }
    }

    private JSONObject poster(String commande, JSONObject corps, int delai) throws IOException {
        HttpURLConnection c = ouvrir(commande, delai);
        try {
            byte[] b = corps.toString().getBytes(StandardCharsets.UTF_8);
            c.setRequestMethod("POST");
            c.setRequestProperty("Content-Type", "application/json");
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(b.length);
            try (OutputStream o = c.getOutputStream()) { o.write(b); }
            int code = c.getResponseCode();
            try (InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream()) {
                String r = in == null ? "" : new String(S3.toutLire(in), StandardCharsets.UTF_8);
                JSONObject o;
                try { o = new JSONObject(r); } catch (JSONException e) { throw new IOException("Réponse illisible du moteur (" + code + ")"); }
                if (code >= 400) throw erreur(o.optString("error", r));
                return o;
            }
        } finally { c.disconnect(); }
    }

    private HttpURLConnection ouvrir(String chemin, int delai) throws IOException {
        String a, u;
        synchronized (this) { a = adresse; u = autorisation; }
        HttpURLConnection c = (HttpURLConnection) new URL(a + chemin).openConnection(java.net.Proxy.NO_PROXY);
        c.setConnectTimeout(10_000);
        c.setReadTimeout(delai);
        c.setUseCaches(false);
        c.setRequestProperty("Authorization", u);
        return c;
    }

    /** Contenu d'un fichier, servi au fur et à mesure. L'appelant vérifie le code de réponse et ferme. */
    public HttpURLConnection telecharger(String fs, String cle) throws IOException {
        demarrer();
        String chemin = S3.encoder("[" + fs + "]", true) + "/" + S3.encoder(cle, false);
        HttpURLConnection c = ouvrir(chemin, COURT);
        c.setRequestProperty("Accept-Encoding", "identity");
        try { c.getResponseCode(); }
        catch (ConnectException e) { demarrer(); c = ouvrir(chemin, COURT); c.setRequestProperty("Accept-Encoding", "identity"); }
        return c;
    }

    /** Travail long (envoi, copie, déplacement, suppression d'un dossier), suivi jusqu'à sa fin et annulable. */
    public void travailler(String commande, JSONObject corps, S3.Progression prog) throws IOException {
        try {
            corps.put("_async", true);
            int id = appeler(commande, corps).getInt("jobid");
            JSONObject travail = objet("jobid", id), groupe = objet("group", "job/" + id);
            for (int i = 0; ; i++) {
                try { Thread.sleep(Math.min(500, 50 + 25 * i)); }
                catch (InterruptedException e) { poster("job/stop", travail, COURT); throw new InterruptedIOException("Annulé"); }
                // Moteur arrêté : le travail est perdu, l'erreur part et l'appli réessaiera.
                JSONObject s = poster("job/status", travail, COURT);
                if (s.optBoolean("finished")) {
                    if (s.optBoolean("success")) return;
                    throw erreur(s.optString("error"));
                }
                if (prog == null) continue;
                if (prog.annule()) { poster("job/stop", travail, COURT); throw new InterruptedIOException("Annulé"); }
                JSONObject st = poster("core/stats", groupe, COURT);
                prog.avance(st.optLong("bytes"), Math.max(st.optLong("bytes"), st.optLong("totalBytes")));
            }
        } catch (JSONException e) { throw new IOException("Réponse illisible du moteur"); }
        catch (ConnectException e) { throw new ConnexionImpossible("Le moteur s'est arrêté : recommence."); }
    }

    // ------------------------------------------------------------------ erreurs

    static boolean contient(String s, String... mots) {
        String m = s.toLowerCase(java.util.Locale.ROOT);
        for (String x : mots) if (m.contains(x)) return true;
        return false;
    }

    /** Erreurs courantes en français, comme Comptes.Traduire de l'appli Windows. */
    static IOException erreur(String e) {
        if (contient(e, "object not found")) return new S3.Erreur(404, "NoSuchKey", "");
        if (contient(e, "directory not found", "containernotfound", "blobnotfound")) return new S3.Erreur(404, "DossierIntrouvable", "");
        if (contient(e, "failed to start auth webserver")) return new IOException("Une autre connexion est déjà en cours dans le navigateur. Termine-la ou annule-la, puis recommence.");
        if (contient(e, "host key mismatch", "no key is pinned")) return new IOException("Le serveur ne présente plus la même identité qu'à la première connexion. Si tu l'as réinstallé, saisis de nouveau le mot de passe pour l'accepter.");
        if (contient(e, "invalid_grant", "empty token", "token expired", "couldn't fetch token", "invalid_client", "didn't find section in config file"))
            return new IOException("La connexion au compte a expiré ou a été refusée : ouvre « Modifier » sur ce lecteur, puis connecte-toi de nouveau.");
        if (contient(e, "unable to authenticate", "530 ", "401 unauthorized", "logon is invalid", "logon failure", "authenticationfailed", "bad username or authentication", "access_denied"))
            return new IOException("Identifiant ou mot de passe refusé.");
        if (contient(e, "illegal base64")) return new IOException("Clé du compte Azure incomplète.");
        if (contient(e, "certificate")) return new IOException("Le certificat du serveur n'est pas valide.");
        if (contient(e, "bad network name", "share name cannot be found")) return new IOException("Ce partage n'existe pas sur le serveur.");
        if (contient(e, "failed to parse private key", "couldn't parse private key", "ssh: no key found")) return new IOException("Clé privée illisible, ou phrase secrète incorrecte.");
        if (contient(e, "connection refused", "no such host", "dial tcp", "i/o timeout", "network is unreachable", "connection reset", "couldn't connect ssh"))
            return new ConnexionImpossible("Serveur injoignable (adresse, port ou connexion Internet).");
        return new IOException(e.isEmpty() ? "Erreur inconnue du moteur" : e);
    }

    /** Service injoignable : à part, pour qu'un lot s'arrête au premier échec (voir Operations.lot). */
    static final class ConnexionImpossible extends IOException {
        ConnexionImpossible(String m) { super(m); }
    }
}
