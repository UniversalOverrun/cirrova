import app.cirrova.S3;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Client S3 de l'appli contre un serveur S3 d'essai (moto) qui gère les versions. Usage : TestS3 ADRESSE, avec un bucket « essai » vide. */
public class TestS3 {
    static void ok(boolean c, String m) { if (!c) throw new RuntimeException("ÉCHEC " + m); System.out.println("ok      " + m); }
    static byte[] o(String s) { return s.getBytes(StandardCharsets.UTF_8); }
    static final String B = "essai";

    public static void main(String[] a) throws Exception {
        S3 s = new S3(a[0], "us-east-1", "essai", "essai");
        ok(s.buckets().contains(B), "buckets");
        ok(!s.contient(B, ".cirrova/"), "contient : non");
        String nom = "Dossier é/fichier (1)+test.txt";
        s.ecrire(B, nom, o("bonjour"), "text/plain");
        s.ecrire(B, "Dossier é/sous/b.txt", o("b"), null);
        s.ecrire(B, "racine.txt", o("r"), null);
        ok(s.contient(B, "Dossier é/"), "contient : oui");
        S3.Liste l = s.lister(B, "", true);
        ok(l.prefixes.contains("Dossier é/") && l.objets.size() == 1, "lister la racine");
        l = s.lister(B, "Dossier é/", true);
        ok(l.objets.get(0).cle.equals(nom) && l.prefixes.contains("Dossier é/sous/"), "lister un dossier");
        ok(new String(s.lire(B, nom), StandardCharsets.UTF_8).equals("bonjour"), "lire");
        ok(s.info(B, "racine.txt").taille == 1 && s.info(B, "absent") == null, "info");

        File f = File.createTempFile("gros", ".bin");
        byte[] buf = new byte[1 << 20];
        new Random(1).nextBytes(buf);
        try (FileOutputStream fo = new FileOutputStream(f)) { for (int i = 0; i < 40; i++) fo.write(buf); }
        long[] dernier = {0};
        s.envoyer(B, "gros/vidéo.bin", f, "application/octet-stream", new S3.Progression() {
            public void avance(long x, long t) { dernier[0] = x; }
            public boolean annule() { return false; }
        });
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        s.telecharger(B, "gros/vidéo.bin", null, b, null);
        ok(dernier[0] == f.length() && b.size() == f.length() && Arrays.equals(Arrays.copyOf(b.toByteArray(), buf.length), buf), "gros fichier en morceaux");
        f.delete();

        ok(s.versioning(B).isEmpty(), "versioning absent");
        s.activerVersioning(B);
        ok(s.versioning(B).equals("Enabled"), "versioning activé");
        s.ecrire(B, "v.txt", o("v1"), null);
        s.ecrire(B, "v.txt", o("v2"), null);
        S3.Version ancienne = null, marque = null;
        for (S3.Version v : s.versions(B, "v.txt")) if (!v.derniere) ancienne = v;
        s.copier(B, "v.txt", ancienne.versionId, B, "v.txt");
        ok(new String(s.lire(B, "v.txt")).equals("v1"), "restaurer une version");
        s.supprimer(B, "v.txt", null);
        ok(s.info(B, "v.txt") == null, "supprimer");
        for (S3.Version v : s.versions(B, "v.txt")) if (v.suppression && v.derniere) marque = v;
        s.supprimer(B, "v.txt", marque.versionId);
        ok(new String(s.lire(B, "v.txt")).equals("v1"), "corbeille : restaurer");
        s.copier(B, nom, null, B, "renommé ü.txt");
        ok(new String(s.lire(B, "renommé ü.txt"), StandardCharsets.UTF_8).equals("bonjour"), "copier avec des accents");
        try { s.lister("inexistant", "", true); ok(false, "erreur attendue"); }
        catch (S3.Erreur e) { ok(S3.traduire(e).startsWith("Ce bucket n'existe pas"), "erreur traduite"); }
        System.out.println("Tout est bon.");
    }
}
