package app.cirrova;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Le moteur et les services autres que S3, face aux serveurs lancés par moteur.sh.
 * Usage : TestCompte MOTEUR DOSSIER service=…,hote=…,port=…,utilisateur=…,secret=… (une description par service)
 */
public class TestCompte {
    static int echecs;
    static void ok(boolean c, String m) { System.out.println((c ? "ok      " : "ÉCHEC   ") + m); if (!c) echecs++; }
    static byte[] o(String s) { return s.getBytes(StandardCharsets.UTF_8); }
    interface Action { void faire() throws Exception; }
    static String refus(Action a) { try { a.faire(); return "(accepté)"; } catch (Exception e) { return S3.traduire(e); } }
    static void refuse(String attendu, String quoi, Action a) { String r = refus(a); ok(r.startsWith(attendu), quoi + (r.startsWith(attendu) ? "" : " : " + r)); }
    static String fichier(File f) throws IOException { try (InputStream in = new FileInputStream(f)) { return new String(S3.toutLire(in), StandardCharsets.UTF_8); } }

    public static void main(String[] a) throws Exception {
        File dossier = new File(a[1]), temp = new File(dossier, "temporaire");
        Rclone r = new Rclone(new File(a[0]), dossier, temp, "essai");
        for (int i = 2; i < a.length; i++) {
            Properties p = new Properties();
            p.load(new StringReader(a[i].replace(',', '\n')));
            Lecteur l = new Lecteur();
            l.fournisseur = p.getProperty("service");
            l.hote = p.getProperty("hote", "127.0.0.1");
            l.port = Integer.parseInt(p.getProperty("port", "0"));
            l.utilisateur = p.getProperty("utilisateur", "");
            l.racine = p.getProperty("racine", "");
            l.securiteFtp = p.getProperty("securite", "aucune");
            l.typeWebDav = "other";
            l.bucket = "essai";
            Comptes.Secrets s = new Comptes.Secrets();
            s.motDePasse = p.getProperty("secret", "");
            if (p.getProperty("cle") != null) { l.connexionSftp = "clé"; s.cle = fichier(new File(p.getProperty("cle"))); s.phrase = p.getProperty("phrase", ""); }
            System.out.println("== " + p.getProperty("titre", l.fournisseur));
            if (l.parNavigateur()) navigateur(r, l, s, p.getProperty("refus") != null, p.getProperty("contenu"));
            else if (p.getProperty("usurpe") != null) usurpe(r, l, s, new File(p.getProperty("usurpe")));
            else service(r, l, s, p.getProperty("faux") != null);
        }
        String comptes = fichier(new File(dossier, "comptes.conf"));
        ok(comptes.contains("RCLONE_ENCRYPT_V0") && !comptes.contains("host"), "fichier des comptes chiffré");
        r.arreter();
        ok(new Compte(new Rclone(new File(a[0]), dossier, temp, "essai"), "absent", "", false).toString() != null && echecs == 0, "terminé");
        System.exit(echecs == 0 ? 0 : 1);
    }

    static void service(Rclone r, Lecteur l, Comptes.Secrets s, boolean faux) throws Exception {
        if (l.fournisseur.equals(Lecteur.AZURE)) {
            l.compte = Comptes.creer(r, l, s, null);
            // L'émulateur n'a pas la même adresse que le vrai Azure.
            r.appeler("config/update", Rclone.objet("name", l.compte, "parameters", Rclone.objet("endpoint", l.hote)));
            r.appeler("operations/mkdir", Rclone.objet("fs", l.compte + ":essai", "remote", ""));
        } else l.compte = Comptes.creer(r, l, s, null);
        Comptes.tester(r, l);
        String avant = l.compte;
        if (faux) {
            Comptes.Secrets f = new Comptes.Secrets();
            f.motDePasse = "faux";
            l.compte = Comptes.creer(r, l, f, null);
            refuse("Identifiant ou mot de passe refusé", "mauvais mot de passe", () -> Comptes.tester(r, l));
            l.compte = avant;
        }
        Cloud c = l.avecBuckets() ? new Compte(r, l.compte, l.racine, true) : new Compte(r, l.compte, l.racine, false);
        String B = l.buckets().get(0), nom = "Dossier é/fichier (1)+#100%.txt";
        ok(c.buckets().contains(B), "buckets : " + B);
        ok(!c.contient(B, ".cirrova/") && c.lister(B, ".cirrova/verrous/", false).objets.isEmpty(), "dossier absent : vide");
        c.ecrire(B, nom, o("bonjour"), "text/plain");
        c.ecrire(B, "Dossier é/sous/b.txt", o("b"), null);
        c.ecrire(B, "Dossier é/vide/", new byte[0], null);
        c.ecrire(B, "racine.txt", o("r"), null);
        ok(c.contient(B, "Dossier é/"), "contient : oui");
        S3.Liste x = c.lister(B, "", true);
        ok(x.prefixes.contains("Dossier é/") && x.objets.stream().anyMatch(y -> y.cle.equals("racine.txt")), "lister la racine");
        x = c.lister(B, "Dossier é/", true);
        ok(x.objets.size() == 1 && x.objets.get(0).cle.equals(nom) && x.prefixes.size() == 2, "lister un dossier");
        ok(c.lister(B, "Dossier é/fich", false).objets.size() == 1, "lister par début de nom");
        ok(new String(c.lire(B, nom), StandardCharsets.UTF_8).equals("bonjour"), "lire");
        ok(c.info(B, "racine.txt").taille == 1 && c.info(B, "absent") == null && c.info(B, "rien/absent") == null && c.info(B, "Dossier é") == null && c.info(B, "Dossier é/") != null, "info");
        refuse("Fichier introuvable", "lire un fichier absent", () -> c.lire(B, "absent.txt"));

        // Même taille, écrit dans la même seconde : doit partir quand même.
        c.ecrire(B, nom, o("bonsoir"), null);
        ok(new String(c.lire(B, nom), StandardCharsets.UTF_8).equals("bonsoir"), "remplacer par un fichier de même taille");

        File f = File.createTempFile("gros", ".bin"), g = File.createTempFile("recu", ".bin");
        byte[] buf = new byte[1 << 20];
        new Random(1).nextBytes(buf);
        try (FileOutputStream fo = new FileOutputStream(f)) { for (int i = 0; i < 40; i++) fo.write(buf); }
        f.setLastModified(1_700_000_000_000L);
        long[] dernier = {0, 0};
        S3.Progression p = new S3.Progression() {
            public void avance(long n, long t) { dernier[0] = n; dernier[1] = t; }
            public boolean annule() { return false; }
        };
        c.envoyer(B, "gros/vidéo.bin", f, "video/mp4", p);
        S3.Objet info = c.info(B, "gros/vidéo.bin");
        dernier[0] = 0;
        String etag;
        try (OutputStream out = new FileOutputStream(g)) { etag = c.telecharger(B, "gros/vidéo.bin", null, out, p); }
        ok(dernier[0] == f.length() && dernier[1] == f.length() && S3.empreinte(f, "MD5").equals(S3.empreinte(g, "MD5")), "gros fichier, aller et retour");
        ok(etag.equals(info.etag) && c.lister(B, "gros/", true).objets.get(0).etag.equals(etag), "même repère de version partout : " + etag);
        System.out.println("        date gardée : " + (c.memeContenu(info, f) ? "oui" : "non"));
        r.appeler("core/bwlimit", Rclone.objet("rate", "10M"));   // sinon, fini avant d'être annulé
        refuse("Annulé", "annuler un envoi", () -> c.envoyer(B, "gros/annule.bin", f, null, new S3.Progression() {
            public void avance(long n, long t) { }
            public boolean annule() { return true; }
        }));
        r.appeler("core/bwlimit", Rclone.objet("rate", "off"));
        f.delete(); g.delete();

        c.deplacer(B, "racine.txt", B, "Dossier é/Racine 2.txt");
        ok(c.info(B, "racine.txt") == null && c.info(B, "Dossier é/Racine 2.txt").taille == 1, "déplacer un fichier");
        c.copier(B, "Dossier é/Racine 2.txt", null, B, "copie.txt");
        ok(c.info(B, "copie.txt") != null && c.info(B, "Dossier é/Racine 2.txt") != null, "copier un fichier");
        c.deplacer(B, "Dossier é/", B, "Autre/Déplacé/");
        ok(c.info(B, "Dossier é/") == null, "déplacer un dossier : l'ancien a disparu");
        ok(c.info(B, "Autre/Déplacé/sous/b.txt") != null && c.info(B, "Autre/Déplacé/vide/") != null, "déplacer un dossier : tout est arrivé");
        c.copier(B, "Autre/Déplacé/", null, B, "Copie/");
        ok(c.info(B, "Copie/sous/b.txt") != null && c.info(B, "Autre/Déplacé/sous/b.txt") != null, "copier un dossier");
        c.supprimer(B, "copie.txt", null);
        c.supprimer(B, "copie.txt", null);
        for (String d : new String[]{"Copie/", "Autre/", "gros/", "gros/"}) c.supprimer(B, d, null);
        x = c.lister(B, "", false);
        ok(x.objets.isEmpty(), "tout supprimer" + (x.objets.isEmpty() ? "" : " : reste " + x.objets.get(0).cle));
        refuse("Les anciennes versions", "versions : expliqué", () -> c.versions(B, ""));

        // Moteur tué par Android : relancé à la demande suivante, compte toujours là.
        r.arreter();
        ok(c.lister(B, "", true).objets.isEmpty(), "moteur relancé");
        if (l.port > 0) {
            Lecteur m = l.copie();
            m.port = 9;
            m.compte = Comptes.creer(r, m, s, null);
            refuse("Serveur injoignable", "serveur éteint", () -> Comptes.tester(r, m));
        }
        Comptes.oublier(r, l.compte);
        refuse("La connexion au compte a expiré", "compte oublié", () -> c.lister(B, "", true));
    }

    /** Un autre serveur SFTP prend la même adresse : refusé, sauf si le mot de passe est saisi de nouveau. */
    static void usurpe(Rclone r, Lecteur l, Comptes.Secrets s, File signal) throws Exception {
        l.compte = Comptes.creer(r, l, s, null);
        Comptes.tester(r, l);
        r.arreter();   // connexions fermées
        signal.createNewFile();
        while (signal.exists()) Thread.sleep(100);
        refuse("Le serveur ne présente plus la même identité", "autre serveur refusé", () -> Comptes.tester(r, l));
        String garde = Comptes.creer(r, l, s, l.compte), avant = l.compte;
        l.compte = garde;
        refuse("Le serveur ne présente plus la même identité", "toujours refusé après un changement de réglage", () -> Comptes.tester(r, l));
        l.compte = Comptes.creer(r, l, s, null);
        Comptes.tester(r, l);
        ok(!avant.equals(l.compte), "accepté après nouvelle saisie");
    }

    /** Joue le navigateur face au faux service, puis vérifie que le compte est là. */
    static void navigateur(Rclone r, Lecteur l, Comptes.Secrets s, boolean refus, String contenu) throws Exception {
        r.oublierLien();
        Thread t = new Thread(() -> {
            try {
                while (r.lien() == null) Thread.sleep(100);
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(r.lien()).openConnection(java.net.Proxy.NO_PROXY);
                c.getResponseCode();
            } catch (Exception e) { System.out.println("ÉCHEC   navigateur : " + e); }
        });
        t.start();
        // Pendant ce temps, les autres lecteurs restent utilisables.
        if (refus) { String e = refus(() -> Comptes.creer(r, l, s, null)); ok(e.contains("refusé"), "refus dans le navigateur : " + e); return; }
        String nom = Comptes.creer(r, l, s, null);
        ok(r.appeler("config/get", Rclone.objet("name", nom)).optString("token").contains("renouveler"), "connecté par le navigateur");
        if (contenu != null) {
            l.compte = nom;
            Comptes.tester(r, l);
            ok(true, "connexion testée");
            List<String> noms = new ArrayList<>();
            for (S3.Objet o : new Compte(r, nom, "", false).lister(Compte.BUCKET, "", false).objets) noms.add(o.cle);
            ok(noms.contains("note.txt") && noms.contains(contenu), "contenu complet : " + noms);
            if (l.fournisseur.equals(Lecteur.ONEDRIVE)) {
                // Compte tout neuf, sans dossier .cirrova : la première fiche doit le créer.
                Cloud k = new Compte(r, nom, "", false);
                for (String f : new String[]{".cirrova/pc/A.json", ".cirrova/verrous/A.json", ".cirrova/pc/A.json"}) k.ecrire(Compte.BUCKET, f, o("{}"), null);
                ok(new String(k.lire(Compte.BUCKET, ".cirrova/pc/A.json"), StandardCharsets.UTF_8).equals("{}") && k.contient(Compte.BUCKET, ".cirrova/verrous/"), "première fiche dans un compte neuf");
            }
        }
        Comptes.oublier(r, nom);
        // Annuler : le moteur est arrêté, la demande en attente se termine et la suivante marche.
        r.oublierLien();
        String[] fin = {null};
        Thread u = new Thread(() -> fin[0] = refus(() -> Comptes.creer(r, l, s, null)));
        u.start();
        while (r.lien() == null) Thread.sleep(50);
        ok(r.appeler("config/listremotes", new org.json.JSONObject()) != null, "moteur disponible pendant la connexion");
        r.arreter();
        u.join(20_000);
        ok(fin[0] != null && !fin[0].equals("(accepté)"), "connexion annulée : " + fin[0]);
    }
}
