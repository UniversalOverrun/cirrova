package app.cirrova;

import android.app.Activity;
import android.accessibilityservice.AccessibilityService;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.view.accessibility.AccessibilityNodeInfo;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Essais sur un vrai Android, pilotés par tests/essayer.sh (am instrument -e cas …). N'existe que dans la copie d'essai.
 * Les fichiers passent par le fournisseur de documents, comme avec n'importe quelle appli du téléphone.
 */
public final class Essai extends Instrumentation {
    private Bundle args;
    private final StringBuilder sortie = new StringBuilder();
    private Context c;

    @Override public void onCreate(Bundle b) { args = b; start(); }

    private void dire(String s) { sortie.append('\n').append(s); }
    private void verifier(boolean ok, String quoi) { dire((ok ? "ok      " : "ÉCHEC   ") + quoi); }
    private String[] liste(String nom) { String s = args.getString(nom, ""); return s.isEmpty() ? new String[0] : s.split("\\|"); }

    @Override public void onStart() {
        super.onStart();
        c = getTargetContext();
        try {
            switch (args.getString("cas")) {
                case "lecteur": lecteur(args.getString("bucket")); break;
                case "compte": compte(); break;
                case "moteur": moteur(); break;
                case "ecrire": for (String f : liste("fichiers")) ecrire(f, args.getString("contenu", f)); fin(); break;
                case "coupure":
                    for (String f : liste("fichiers")) {
                        File local = Cache.fichier(c, l().id, f);
                        try (OutputStream o = new FileOutputStream(local)) { o.write(f.getBytes(StandardCharsets.UTF_8)); }
                        Envois.ajouter(c, l(), f, local, true);
                        for (int i = 0; i < 90 && Base.get(c).envoi(l().id, f) != null && Base.get(c).envoi(l().id, f).erreur == null; i++) Thread.sleep(500);
                        Base.Envoi e = Base.get(c).envoi(l().id, f);
                        dire(e == null ? "ÉCHEC   envoyé malgré la coupure" : "EN ATTENTE " + f + " : " + e.erreur);
                    }
                    break;
                case "relancer": Envois.relancer(c); fin(); break;
                case "ouvrir": for (String f : liste("fichiers")) dire("LU " + new String(lireDoc(f), StandardCharsets.UTF_8)); break;
                case "supprimer": for (String f : liste("fichiers")) tenter(f, () -> DocumentsContract.deleteDocument(c.getContentResolver(), uri(f))); fin(); break;
                case "renommer": tenter(args.getString("de"), () -> DocumentsContract.renameDocument(c.getContentResolver(), uri(args.getString("de")), args.getString("vers"))); fin(); break;
                case "dossier": Operations.creerDossier(c, l(), args.getString("parent"), args.getString("nom")); fin(); break;
                case "seul": seul(); break;
                case "ancien": ancien(); break;
                case "publier": publier(); break;
                case "lire": lire(); break;
                case "unitaires": unitaires(); break;
                case "ecrans": ecrans(); break;
                case "nom": dire("NOM " + l().nom); break;
                case "gestes": gestes(); fin(); break;
                case "maj": maj(); break;
                default: throw new IllegalArgumentException(args.getString("cas"));
            }
        } catch (Throwable e) {
            StringWriter w = new StringWriter();
            e.printStackTrace(new PrintWriter(w));
            dire("ÉCHEC   " + w);
        }
        // finish() tue l'appli aussitôt : les réglages doivent déjà être sur le disque.
        for (String f : new String[]{"reglages", "cles", "journal-envoye"}) c.getSharedPreferences(f, Context.MODE_PRIVATE).edit().commit();
        Bundle r = new Bundle();
        r.putString(REPORT_KEY_STREAMRESULT, sortie + "\n");
        finish(Activity.RESULT_OK, r);
    }

    private Lecteur l() { return Reglages.lecteurs(c).get(0); }
    private Uri uri(String chemin) { return DocumentsContract.buildDocumentUri(Fournisseur.AUTORITE, Chemins.doc(l(), chemin)); }

    /** Ajoute le lecteur, ou change son bucket (comme « Modifier »). */
    private void lecteur(String bucket) {
        List<Lecteur> ls = Reglages.lecteurs(c);
        Lecteur l = ls.isEmpty() ? new Lecteur() : ls.get(0).copie();
        l.fournisseur = Lecteur.AUTRE;
        l.endpointPerso = "http://127.0.0.1:5588";
        l.bucket = bucket;
        Cles.enregistrer(c, l.id, "essai", "essai");
        Reglages.enregistrer(c, l);
        Reglages.appareil(c, "TELEPHONE");
        dire("LECTEUR " + l().bucket + " " + Cles.lire(c, l.id)[0]);
    }

    private <T> T champ(Activity a, String nom) throws Exception {
        java.lang.reflect.Field f = LecteurActivity.class.getDeclaredField(nom);
        f.setAccessible(true);
        @SuppressWarnings("unchecked") T t = (T) f.get(a);
        return t;
    }

    private static android.widget.Button bouton(android.view.View v, String texte) {
        if (v instanceof android.widget.Button && ((android.widget.Button) v).getText().toString().equals(texte)) return (android.widget.Button) v;
        if (v instanceof android.view.ViewGroup) for (int i = 0; i < ((android.view.ViewGroup) v).getChildCount(); i++) {
            android.widget.Button b = bouton(((android.view.ViewGroup) v).getChildAt(i), texte);
            if (b != null) return b;
        }
        return null;
    }

    /** Remplace le lecteur par un serveur SFTP, en remplissant le vrai écran d'ajout. */
    private void compte() throws Exception {
        Lecteur ancien = l();
        Activity a = startActivitySync(new Intent(c, LecteurActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        android.widget.Spinner service = champ(a, "fournisseur");
        for (int i = 0; i < service.getCount(); i++) {   // chaque service montre ses champs, sans erreur
            final int n = i;
            runOnMainSync(() -> service.setSelection(n));
            waitForIdleSync();
            StringBuilder s = new StringBuilder();
            for (String x : new String[]{"region", "typeDav", "endpoint", "port", "securite", "acces", "secrete", "choisirCle", "connecter", "bucket", "racine"})
                if (((android.view.View) champ(a, x)).isShown()) s.append(' ').append(x);
            dire("CHAMPS " + service.getSelectedItem() + " :" + s + " : « " + ((android.widget.TextView) champ(a, "nom")).getText() + " »");
        }
        runOnMainSync(() -> service.setSelection(Arrays.asList(Lecteur.SERVICES.keySet().toArray()).indexOf(Lecteur.SFTP)));
        waitForIdleSync();
        String[] champs = {"endpoint", "127.0.0.1", "port", "5589", "acces", "essai", "secrete", "faux", "racine", "Mes docs", "nom", "NAS"};
        for (int i = 0; i < champs.length; i += 2) {
            android.widget.EditText e = champ(a, champs[i]);
            final String v = champs[i + 1];
            runOnMainSync(() -> e.setText(v));
        }
        String r = toucher(a, "Tester la connexion");
        verifier(r.equals("Échec : Identifiant ou mot de passe refusé."), "mauvais mot de passe : " + r);
        android.widget.EditText secrete = champ(a, "secrete");
        runOnMainSync(() -> secrete.setText("essai"));
        r = toucher(a, "Tester la connexion");
        verifier(r.equals("Connexion réussie."), "test : " + r);
        r = toucher(a, "Enregistrer");
        for (int i = 0; i < 20 && !a.isFinishing(); i++) Thread.sleep(250);
        verifier(a.isFinishing(), "enregistré : " + r);
        Reglages.supprimer(c, ancien.id);
        dire("LECTEUR " + l().nom + " " + l().resume());
    }

    private String toucher(Activity a, String bouton) throws Exception {
        android.widget.Button b = bouton(a.getWindow().getDecorView(), bouton);
        android.widget.TextView etat = champ(a, "etat");
        runOnMainSync(b::performClick);
        for (int i = 0; i < 240 && !a.isFinishing(); i++) { Thread.sleep(250); if (!etat.getText().toString().endsWith("…")) break; }
        return etat.getText().toString();
    }

    /** Ce qui dépend d'Android dans le moteur : noms de domaine, certificats, page de connexion. */
    private void moteur() throws Exception {
        Rclone r = Comptes.rclone(c);
        Lecteur l = new Lecteur();
        l.fournisseur = Lecteur.WEBDAV;
        l.typeWebDav = "other";
        l.hote = "https://github.com";
        l.compte = Comptes.creer(r, l, new Comptes.Secrets(), null);
        String e = "(accepté)";
        try { Comptes.tester(r, l); } catch (IOException x) { e = x.getMessage(); }
        verifier(!e.startsWith("Serveur injoignable") && !e.contains("certificat"), "nom de domaine et certificat : " + e);
        l.fournisseur = Lecteur.DROPBOX;
        r.oublierLien();
        Thread t = new Thread(() -> { try { Comptes.creer(r, l, new Comptes.Secrets(), null); } catch (IOException ignored) { } });
        t.start();
        for (int i = 0; i < 60 && r.lien() == null; i++) Thread.sleep(250);
        verifier(r.lien() != null, "page de connexion annoncée");
        if (r.lien() != null) {
            java.net.HttpURLConnection h = (java.net.HttpURLConnection) new java.net.URL(r.lien()).openConnection();
            h.setInstanceFollowRedirects(false);
            verifier(h.getResponseCode() / 100 == 3 && h.getHeaderField("Location").startsWith("https://www.dropbox.com/"), "page de connexion : envoie vers Dropbox");
        }
        r.arreter();
    }

    private interface Action { void faire() throws Exception; }

    private void tenter(String quoi, Action a) {
        try { a.faire(); dire("FAIT " + quoi); } catch (Exception e) { dire("REFUSE " + quoi + " : " + e.getMessage()); }
    }

    /** Écrit un fichier comme une autre appli : création si besoin, puis ouverture en écriture. */
    private void ecrire(String chemin, String contenu) {
        tenter(chemin, () -> {
            Uri u = uri(chemin);
            if (args.getString("nouveau") != null)
                u = DocumentsContract.createDocument(c.getContentResolver(), uri(Chemins.parent(chemin)), "application/octet-stream", Chemins.nom(chemin));
            try (OutputStream o = c.getContentResolver().openOutputStream(u, "wt")) { o.write(contenu.getBytes(StandardCharsets.UTF_8)); }
        });
    }

    private byte[] lireDoc(String chemin) throws IOException {
        try (InputStream in = c.getContentResolver().openInputStream(uri(chemin))) { return S3.toutLire(in); }
    }

    /** Attend la fin des envois, puis échange avec les autres appareils. */
    private void fin() throws Exception {
        Thread.sleep(1000);
        for (int i = 0; i < 60 && !Base.get(c).tousLesEnvois().isEmpty(); i++) Thread.sleep(500);
        for (Base.Envoi e : Base.get(c).tousLesEnvois()) dire("ÉCHEC   pas envoyé : " + e.chemin + " " + e.erreur);
        publier();
    }

    /**
     * Crée et supprime des dossiers et un fichier juste après un envoi de l'historique, sans rien publier ensuite : l'appli
     * doit le faire d'elle-même. « attente » : secondes laissées à l'appli avant d'être arrêtée.
     */
    private void seul() throws Exception {
        String nom = args.getString("nom");
        publier();
        Operations.creerDossier(c, l(), "docs/", nom);
        for (String f : liste("fichiers")) tenter(f, () -> DocumentsContract.deleteDocument(c.getContentResolver(), uri(f)));
        Operations.creerDossier(c, l(), "docs/", nom + "-vide");
        Operations.supprimer(c, l(), "docs/" + nom + "-vide/");
        Thread.sleep(1000L * Integer.parseInt(args.getString("attente")));
    }

    private void publier() {
        Verrous.tour(c, l(), true);
        Presence.publier(c, l());
        String e = Journal.publier(c, l(), true);
        if (e != null) dire("ERREUR journal " + e);
        if (Presence.derniereErreur(l()) != null) dire("ERREUR fiche " + Presence.derniereErreur(l()));
        if (Verrous.derniereErreur != null) dire("ERREUR verrou " + Verrous.derniereErreur);
    }

    /** Ce que ce téléphone voit des autres, présenté comme tests/partage/Pc.cs. */
    private void lire() throws Exception {
        Verrous.tour(c, l(), true);
        for (Verrous.Verrou v : Verrous.autres(l())) {
            dire("VERROU " + v.pc + " " + v.fichier);
            if (Verrous.bloque(c, l(), v.fichier) != null) dire("BLOQUE " + l().relatif(v.fichier));
        }
        for (Presence.Fiche f : Presence.lire(c, l())) dire("PC " + f.pc + " " + f.version);
        Journal.recupererTous(c, l());
        for (Journal.Evenement e : Journal.lire(c, l(), true, 7)) dire(("HISTORIQUE " + e.pc + " " + e.action + " " + l().relatif(e.fichier)).trim());
        if (Verrous.derniereErreur != null) dire("ERREUR verrou " + Verrous.derniereErreur);
    }

    /** Journal laissé par la 0.2.0, sur le téléphone. */
    private void ancien() throws IOException {
        File d = new File(new File(c.getFilesDir(), "journal"), l().id);
        d.mkdirs();
        try (Writer w = new FileWriter(new File(d, "android-" + Dates.isoLocal(System.currentTimeMillis()).substring(0, 10) + ".log"))) {
            w.write("{\"time\":\"" + Dates.isoLocal(System.currentTimeMillis()) + "\",\"level\":\"info\",\"msg\":\"Copied (new)\",\"object\":\"" + args.getString("objet") + "\"}\n");
        }
    }

    private void unitaires() throws Exception {
        long midi = java.time.LocalDateTime.of(2026, 1, 1, 12, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(), min = 60_000L;
        verifier(EtatAppareil.texte(false, midi - 11 * min, midi).equals("En ligne"), "appareil en ligne");
        verifier(EtatAppareil.texte(false, midi - 125 * min, midi).equals("Hors ligne depuis 9 h 55"), "PC éteint");
        verifier(EtatAppareil.texte(true, midi - 1440 * min, midi).equals("Pas utilisé depuis hier à 12 h 00"), "téléphone pas utilisé depuis hier");
        verifier(EtatAppareil.texte(false, midi - 2880 * min, midi).equals("Hors ligne depuis le 30/12/2025 à 12 h 00"), "PC éteint l'année d'avant");
        PlagesMaj p = PlagesMaj.lire("1|6|1320-360");   // samedi 22:00 → 06:00
        LocalDateTime samedi = LocalDateTime.of(2026, 1, 31, 23, 0);
        verifier(p.autorise(samedi), "plage : samedi 23:00");
        verifier(p.autorise(samedi.plusHours(6)), "plage : dimanche 05:00");
        verifier(!p.autorise(samedi.plusHours(8)), "plage : dimanche 07:00 refusé");
        verifier(!p.autorise(samedi.minusDays(1)), "plage : vendredi refusé");
        verifier(PlagesMaj.lire(p.ecrire()).ecrire().equals(p.ecrire()) && !PlagesMaj.lire("1||").autorise(samedi), "plage : relue à l'identique, aucune plage = jamais");
        verifier(PlagesMaj.lire("").autorise(samedi), "sans réglage : à tout moment");
        verifier(Chemins.recupere("docs/a.b/note.txt", 0).matches("docs/a\\.b/note \\(récupéré 19(69|70)-.*\\)\\.txt"), "nom d'un fichier récupéré");
        String apk = "\"assets\":[{\"name\":\"Cirrova-Android-%s.apk\",\"size\":5,\"digest\":\"sha256:ab\"}]}";
        String json = "[{\"tag_name\":\"v9.0.0\"," + String.format(apk, "9.0.0") + ",{\"tag_name\":\"android-v0.9.0\"," + String.format(apk, "0.9.0")
                + ",{\"tag_name\":\"android-v0.10.0\"," + String.format(apk, "0.10.0") + ",{\"tag_name\":\"android-v3.0.0\",\"draft\":true," + String.format(apk, "3.0.0")
                + ",{\"tag_name\":\"android-v2.0.0\",\"assets\":[]}]";
        MiseAJour.Annonce a = MiseAJour.derniere(json);
        verifier(a != null && a.version.equals("0.10.0") && a.taille == 5 && a.sha256.equals("ab"), "GitHub : dernière version Android, sans celles de Windows");
        verifier(MiseAJour.derniere("[]") == null, "GitHub : aucune version");
        List<String> trois = Arrays.asList("a", "b", "c");
        Operations.Bilan refus = Operations.lot(trois, (i, n, ch) -> true, ch -> { if (ch.equals("b")) throw new IOException("non"); });
        verifier(refus.faits == 2 && refus.refus.keySet().equals(Collections.singleton("b")) && !refus.arrete, "lot : un refus n'arrête pas les autres");
        Operations.Bilan coupe = Operations.lot(trois, (i, n, ch) -> true, ch -> { throw new java.net.UnknownHostException(); });
        verifier(coupe.faits == 0 && coupe.refus.size() == 1 && coupe.arrete, "lot : réseau coupé, arrêt au premier");
        Operations.Bilan annule = Operations.lot(trois, (i, n, ch) -> i < 1, ch -> { });
        verifier(annule.faits == 1 && annule.refus.isEmpty() && annule.arrete, "lot : annulé en route");
        Destinations.utiliser(c, l(), "docs/Projet/");
        Destinations.utiliser(c, l(), "docs/");
        Destinations.utiliser(c, l(), "docs/Projet/");
        List<Destinations.Destination> d = Destinations.recentes(c);
        verifier(d.size() == 2 && d.get(0).chemin.equals("docs/Projet/"), "derniers dossiers utilisés");
        verifier(c.getSystemService(ShortcutManager.class).getDynamicShortcuts().size() == 2, "dossiers proposés dans la fenêtre Partager");
    }

    /** Ouvre chaque écran : aucun ne doit planter. */
    private void ecrans() throws Exception {
        Class<?>[] ecrans = {MainActivity.class, LecteurActivity.class, EtatActivity.class, HistoriqueActivity.class, CorbeilleActivity.class,
                OptionsActivity.class, MisesAJourActivity.class};
        for (Class<?> e : ecrans) {
            Activity a = startActivitySync(new Intent(c, e).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Thread.sleep(1500);
            verifier(!a.isFinishing(), "écran " + e.getSimpleName());
            runOnMainSync(a::finish);
        }
        Activity v = startActivitySync(new Intent(c, VersionsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("lecteur", l().id).putExtra("chemin", "docs/PC/note.txt"));
        Thread.sleep(1500);
        runOnMainSync(v::finish);
    }

    /**
     * Se sert de l'écran principal comme un utilisateur. gestes = « long a.txt|touche b.txt|voir 2 sélectionnés|retour|… » :
     * touche et long visent un texte exact, voir et absent un début de texte.
     */
    private void gestes() throws Exception {
        getUiAutomation();   // avant l'écran : une liste affichée sans accessibilité ne déclare pas ses lignes comme cliquables
        for (int i = 0; i < 20 && !c.getSystemService(android.view.accessibility.AccessibilityManager.class).isEnabled(); i++) Thread.sleep(250);
        Activity a = startActivitySync(new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        for (String g : liste("gestes")) {
            String[] x = g.split(" ", 2);
            boolean ok = false;
            for (int i = 0; i < 60 && !ok; i++) {
                Thread.sleep(500);
                if (x[0].equals("retour")) { ok = getUiAutomation().performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK); continue; }
                AccessibilityNodeInfo n = chercher(getUiAutomation().getRootInActiveWindow(), x[0], x[1]);
                if (x[0].equals("defile")) {   // fait défiler la liste jusqu'à ce texte
                    if (!(ok = n != null)) defiler(getUiAutomation().getRootInActiveWindow());
                } else if (x[0].equals("voir")) ok = n != null;
                else if (x[0].equals("absent")) ok = n == null;
                else ok = n != null && n.isEnabled()
                        && n.performAction(x[0].equals("long") ? AccessibilityNodeInfo.ACTION_LONG_CLICK : AccessibilityNodeInfo.ACTION_CLICK);
            }
            verifier(ok, "geste : " + g);
            if (!ok) { textes(getUiAutomation().getRootInActiveWindow()); break; }
        }
        runOnMainSync(a::finish);
    }

    private static boolean defiler(AccessibilityNodeInfo n) {
        if (n == null) return false;
        if (n.isScrollable() && n.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) return true;
        for (int i = 0; i < n.getChildCount(); i++) if (defiler(n.getChild(i))) return true;
        return false;
    }

    /** voir, absent, defile : l'élément dont le texte commence ainsi. touche, long : ce qui réagit au toucher et porte ce texte exact. */
    private static AccessibilityNodeInfo chercher(AccessibilityNodeInfo n, String geste, String texte) {
        if (n == null) return null;
        boolean touche = geste.equals("touche"), appuiLong = geste.equals("long");
        for (CharSequence t : new CharSequence[]{n.getText(), n.getContentDescription()}) {
            if (t == null || !(touche || appuiLong ? t.toString().equalsIgnoreCase(texte) : t.toString().startsWith(texte))) continue;
            AccessibilityNodeInfo x = n;
            while (x != null && (touche && !x.isClickable() || appuiLong && !x.isLongClickable())) x = x.getParent();
            if (x != null) return x;
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo r = chercher(n.getChild(i), geste, texte);
            if (r != null) return r;
        }
        return null;
    }

    /** Ce qui est affiché, pour comprendre un échec. */
    private void textes(AccessibilityNodeInfo n) {
        if (n == null) return;
        if (n.getText() != null) dire("        à l'écran : " + n.getText());
        for (int i = 0; i < n.getChildCount(); i++) textes(n.getChild(i));
    }

    private void maj() throws Exception {
        PlagesMaj m = new PlagesMaj();
        m.actives = args.getString("actives", "oui").equals("oui");
        Reglages.maj(c, m);
        Reglages.valeur(c, "majProchaine", 0);
        Reglages.texte(c, "majProposee", "");
        Moteur.derniereUtilisation = 0;
        MiseAJour.automatique(c);
        dire("ETAT " + MiseAJour.etat);
        Thread.sleep(15000);   // l'installation arrête l'appli avant la fin
        dire("TOUJOURS LA");
    }
}
