package app.cirrova;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Mises à jour depuis GitHub. Les versions Android ont l'étiquette « android-vX.Y.Z » : la page des versions contient aussi
 * celles de Windows, que l'appli ignore. Une version n'est installée que si elle est plus récente et signée avec le même
 * certificat que l'appli déjà installée (Android le vérifie de nouveau à l'installation).
 */
public final class MiseAJour {
    private static final Pattern ETIQUETTE = Pattern.compile("android-v(\\d{1,4})\\.(\\d{1,4})\\.(\\d{1,4})");
    private static final long PERIODE = 6 * 3600_000L, REESSAI = 50 * 60_000L, RAPPEL = 24 * 3600_000L;
    public static volatile String etat = "";

    static final class Annonce { int[] numero; String version, etiquette, fichier, sha256; long taille; }

    public static String page(Context c) { return c.getString(R.string.maj_page) + "/releases"; }

    // ------------------------------------------------------------------ recherche

    /** La plus récente des versions Android publiées, ou null. */
    static Annonce derniere(String json) throws JSONException {
        JSONArray versions = new JSONArray(json);
        Annonce res = null;
        for (int i = 0; i < versions.length(); i++) {
            JSONObject v = versions.getJSONObject(i);
            Matcher m = ETIQUETTE.matcher(v.optString("tag_name"));
            if (!m.matches() || v.optBoolean("draft") || v.optBoolean("prerelease")) continue;
            Annonce a = new Annonce();
            a.numero = new int[]{Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3))};
            a.version = a.numero[0] + "." + a.numero[1] + "." + a.numero[2];
            a.etiquette = m.group();
            a.fichier = "Cirrova-Android-" + a.version + ".apk";
            JSONArray fs = v.optJSONArray("assets");
            boolean trouve = false;
            for (int j = 0; fs != null && j < fs.length(); j++) {
                JSONObject f = fs.getJSONObject(j);
                if (!f.optString("name").equals(a.fichier)) continue;
                trouve = true;
                a.taille = f.optLong("size");
                String d = f.optString("digest", "");
                a.sha256 = d.startsWith("sha256:") ? d.substring(7) : null;
            }
            if (trouve && (res == null || comparer(a.numero, res.numero) > 0)) res = a;
        }
        return res;
    }

    static int[] numero(String version) {
        int[] n = new int[3];
        String[] t = version.split("\\.");
        for (int i = 0; i < 3 && i < t.length; i++) try { n[i] = Integer.parseInt(t[i]); } catch (NumberFormatException ignored) { }
        return n;
    }

    static int comparer(int[] a, int[] b) {
        for (int i = 0; i < 3; i++) if (a[i] != b[i]) return Integer.compare(a[i], b[i]);
        return 0;
    }

    private static HttpURLConnection ouvrir(Context c, String url) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(20000);
        h.setReadTimeout(60000);
        h.setRequestProperty("User-Agent", "Cirrova-Android/" + App.version(c));
        return h;
    }

    private static Annonce interroger(Context c) throws IOException {
        HttpURLConnection h = ouvrir(c, c.getString(R.string.maj_api) + "/releases?per_page=100");
        h.setRequestProperty("Accept", "application/vnd.github+json");
        try {
            int code = h.getResponseCode();
            if (code == 403 || code == 429) throw new IOException("GitHub limite les demandes depuis ce réseau : réessaie dans une heure.");
            if (code != 200) throw new IOException("GitHub ne répond pas correctement (HTTP " + code + ").");
            try (InputStream in = h.getInputStream()) { return derniere(new String(S3.toutLire(in), StandardCharsets.UTF_8)); }
        } catch (JSONException e) {
            throw new IOException("Réponse illisible de GitHub.");
        } finally { h.disconnect(); }
    }

    private static File dossier(Context c) {
        File d = new File(c.getFilesDir(), "maj");
        d.mkdirs();
        return d;
    }

    /** Télécharge et vérifie une version plus récente. Renvoie le fichier, ou null s'il n'y en a pas. */
    public static synchronized File chercher(Context c) throws IOException {
        Annonce a = interroger(c);
        if (a == null || comparer(a.numero, numero(App.version(c))) <= 0) {
            etat = "Tu as la dernière version (" + App.version(c) + ").";
            return null;
        }
        File f = new File(dossier(c), a.fichier);
        if (!intact(f, a)) {
            nettoyer(c);
            File temp = new File(dossier(c), "telechargement.partiel");
            HttpURLConnection h = ouvrir(c, page(c) + "/download/" + a.etiquette + "/" + a.fichier);
            try {
                if (h.getResponseCode() != 200) throw new IOException("Téléchargement impossible (HTTP " + h.getResponseCode() + ").");
                try (InputStream in = h.getInputStream(); OutputStream out = new FileOutputStream(temp)) {
                    byte[] buf = new byte[1 << 16];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
            } finally { h.disconnect(); }
            if (!intact(temp, a)) { temp.delete(); throw new IOException("La mise à jour téléchargée est abîmée (empreinte différente) : refusée."); }
            if (!temp.renameTo(f)) throw new IOException("Impossible d'enregistrer la mise à jour.");
        }
        String refus = refus(c, f);
        if (refus != null) { f.delete(); throw new IOException(refus); }
        etat = "Version " + a.version + " prête à installer.";
        return f;
    }

    private static boolean intact(File f, Annonce a) throws IOException {
        return f.exists() && f.length() == a.taille && (a.sha256 == null || a.sha256.equalsIgnoreCase(S3.empreinte(f, "SHA-256")));
    }

    /** Pourquoi cet APK ne peut pas remplacer l'appli (null s'il convient). */
    static String refus(Context c, File apk) {
        try {
            PackageManager pm = c.getPackageManager();
            PackageInfo nouveau = pm.getPackageArchiveInfo(apk.getPath(), PackageManager.GET_SIGNING_CERTIFICATES);
            PackageInfo actuel = pm.getPackageInfo(c.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
            Signature[] a = nouveau == null || nouveau.signingInfo == null ? null : nouveau.signingInfo.getApkContentsSigners();
            Signature[] b = actuel.signingInfo.getApkContentsSigners();
            if (a == null || a.length == 0 || !Arrays.equals(a, b) || !c.getPackageName().equals(nouveau.packageName))
                return "Mise à jour refusée : elle n'est pas signée avec le même certificat que cette appli.";
            if (nouveau.getLongVersionCode() <= actuel.getLongVersionCode()) return "Mise à jour refusée : elle n'est pas plus récente que cette appli.";
            return null;
        } catch (PackageManager.NameNotFoundException e) { return "Mise à jour refusée : " + e.getMessage(); }
    }

    /** Efface les fichiers déjà installés ou abandonnés. */
    public static void nettoyer(Context c) {
        File[] fs = dossier(c).listFiles();
        if (fs != null) for (File f : fs) f.delete();
    }

    // ------------------------------------------------------------------ mises à jour automatiques

    /**
     * Passage automatique : ne fait rien si l'option est coupée ou hors des plages. L'installation attend que l'appli ne
     * serve pas (envois finis, aucun fichier ouvert, écran fermé). Android peut quand même demander une confirmation :
     * elle arrive alors dans une notification.
     */
    public static void automatique(Context c) throws IOException {
        if (!Reglages.maj(c).autorise(LocalDateTime.now())) return;
        long t = System.currentTimeMillis();
        if (t < Reglages.valeur(c, "majProchaine") && Reglages.valeur(c, "majProchaine") - t <= PERIODE) return;
        Reglages.valeur(c, "majProchaine", t + REESSAI);   // pas de réseau, ou version prête mais appli utilisée : dans l'heure
        File f = chercher(c);
        if (f == null) Reglages.valeur(c, "majProchaine", t + PERIODE);
        if (f == null) return;
        boolean occupe = App.visible > 0 || Fournisseur.fichiersOuverts() || !Base.get(c).tousLesEnvois().isEmpty()
                || t - Moteur.derniereUtilisation < 5 * 60_000L;
        boolean seule = Build.VERSION.SDK_INT >= 31 && c.getPackageManager().canRequestPackageInstalls();
        if (seule && occupe) return;   // nouvel essai dans l'heure
        // Une seule tentative ou notification par version et par jour.
        if (f.getName().equals(Reglages.texte(c, "majProposee")) && Math.abs(t - Reglages.valeur(c, "majProposeeQuand")) < RAPPEL) return;
        Reglages.texte(c, "majProposee", f.getName());
        Reglages.valeur(c, "majProposeeQuand", t);
        if (seule) installer(c, f, true); else annoncer(c, null);
    }

    static void annoncer(Context c, Intent confirmation) {
        Intent i = confirmation != null ? confirmation
                : new Intent(c, MainActivity.class).putExtra(MainActivity.EXTRA_MAJ, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        App.notifications(c).notify(3, new Notification.Builder(c, App.CANAL_ALERTES)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("Mise à jour de Cirrova disponible")
                .setContentText(etat + " Touche pour installer.")
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(c, 7, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
                .build());
    }

    // ------------------------------------------------------------------ installation

    /** Lance l'installation. « seule » : sans rien demander si Android l'accepte (Android 12 et plus, appli qui se met à jour elle-même). */
    public static void installer(Context c, File apk, boolean seule) throws IOException {
        PackageInstaller pi = c.getPackageManager().getPackageInstaller();
        for (PackageInstaller.SessionInfo s : pi.getMySessions()) try { pi.abandonSession(s.getSessionId()); } catch (SecurityException ignored) { }
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setAppPackageName(c.getPackageName());
        if (seule && Build.VERSION.SDK_INT >= 31) p.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        int id = pi.createSession(p);
        try (PackageInstaller.Session s = pi.openSession(id)) {
            try (InputStream in = new FileInputStream(apk); OutputStream out = s.openWrite("appli", 0, apk.length())) {
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                s.fsync(out);
            }
            Intent i = new Intent(c, Retour.class).putExtra("seule", seule);
            int modifiable = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
            s.commit(PendingIntent.getBroadcast(c, id, i, modifiable | PendingIntent.FLAG_UPDATE_CURRENT).getIntentSender());
        }
    }

    /** Réponse de l'installateur : ouvre l'écran de confirmation d'Android, ou le propose dans une notification. */
    public static final class Retour extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent i) {
            int statut = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (statut == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirmer = i.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirmer == null) return;
                confirmer.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (i.getBooleanExtra("seule", false)) { annoncer(c, confirmer); return; }
                try { c.startActivity(confirmer); } catch (RuntimeException e) { annoncer(c, confirmer); }
            } else if (statut != PackageInstaller.STATUS_SUCCESS && statut != PackageInstaller.STATUS_FAILURE_ABORTED) {
                App.alerte(c, "Mise à jour non installée", String.valueOf(i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)));
            }
        }
    }
}
