package app.cirrova;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.*;
import java.util.*;

/** Ajouter ou modifier un lecteur (même fenêtre que « Gérer les lecteurs > Ajouter » sur le PC). */
public final class LecteurActivity extends Activity {
    private Lecteur origine;
    private boolean nouveau;
    private Spinner fournisseur, region;
    private EditText endpoint, regionPerso, acces, secrete, bucket, nom, rafraichissement;
    private LinearLayout blocOvh, blocAutre;
    private TextView etat;

    private static final String[] FOURNISSEURS = {"OVHcloud", "Storj", "Autre S3 (Wasabi, Scaleway, MinIO, AWS…)"};
    private static final String[] CODES = {Lecteur.OVH, Lecteur.STORJ, Lecteur.AUTRE};

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        String id = getIntent().getStringExtra("lecteur");
        origine = id == null ? null : Reglages.lecteur(this, id);
        nouveau = origine == null;
        if (nouveau) {
            origine = new Lecteur();
            if (!Reglages.lecteurs(this).isEmpty()) origine.nom = "";
        }
        setTitle(nouveau ? "Ajouter un lecteur" : "Modifier « " + origine.nom + " »");

        LinearLayout c = Ui.colonne(this);
        c.addView(Ui.etiquette(this, "Fournisseur"));
        fournisseur = new Spinner(this);
        fournisseur.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, FOURNISSEURS));
        c.addView(fournisseur);

        blocOvh = new LinearLayout(this);
        blocOvh.setOrientation(LinearLayout.VERTICAL);
        blocOvh.addView(Ui.etiquette(this, "Région OVH (celle du bucket, ex. gra = Gravelines)"));
        region = new Spinner(this);
        region.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, Lecteur.REGIONS_OVH));
        blocOvh.addView(region);
        c.addView(blocOvh);

        blocAutre = new LinearLayout(this);
        blocAutre.setOrientation(LinearLayout.VERTICAL);
        blocAutre.addView(Ui.etiquette(this, "Adresse S3 (endpoint)"));
        endpoint = Ui.champ(this, "https://s3.exemple.com", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        blocAutre.addView(endpoint);
        blocAutre.addView(Ui.etiquette(this, "Région (facultatif, us-east-1 par défaut)"));
        regionPerso = Ui.champTexte(this, "us-east-1");
        blocAutre.addView(regionPerso);
        c.addView(blocAutre);

        c.addView(Ui.etiquette(this, "Clé d'accès (Access Key)"));
        acces = Ui.champ(this, nouveau ? "" : "(inchangée, " + origine.suffixeCle(this) + ")", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        c.addView(acces);
        c.addView(Ui.etiquette(this, "Clé secrète (Secret Key)"));
        LinearLayout ls = Ui.ligne(this);
        secrete = Ui.champ(this, nouveau ? "" : "(inchangée)", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        ls.addView(secrete, Ui.poids(1));
        CheckBox voir = new CheckBox(this);
        voir.setText("Afficher");
        voir.setOnCheckedChangeListener((v, coche) -> {
            secrete.setInputType(InputType.TYPE_CLASS_TEXT | (coche ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD : InputType.TYPE_TEXT_VARIATION_PASSWORD));
            secrete.setSelection(secrete.getText().length());
        });
        ls.addView(voir);
        c.addView(ls);
        c.addView(Ui.petit(this, "Les clés sont chiffrées par le coffre sécurisé du téléphone et ne quittent jamais l'appareil, sauf vers ton fournisseur."));

        c.addView(Ui.etiquette(this, "Bucket"));
        LinearLayout lb = Ui.ligne(this);
        bucket = Ui.champTexte(this, "mes-fichiers");
        lb.addView(bucket, Ui.poids(1));
        lb.addView(Ui.bouton(this, "Lister mes buckets", v -> listerBuckets()));
        c.addView(lb);
        c.addView(Ui.petit(this, "Plusieurs buckets : séparés par des virgules (un dossier par bucket), ou « " + Lecteur.TOUS + " »."));

        c.addView(Ui.etiquette(this, "Nom affiché"));
        nom = Ui.champTexte(this, "Cirrova");
        c.addView(nom);
        c.addView(Ui.etiquette(this, "Voir les changements des autres appareils sous (secondes, 15 minimum)"));
        rafraichissement = Ui.champ(this, "30", InputType.TYPE_CLASS_NUMBER);
        c.addView(rafraichissement);

        etat = Ui.texte(this, "");
        etat.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 4));
        c.addView(etat);
        LinearLayout boutons = Ui.ligne(this);
        boutons.addView(Ui.bouton(this, "Tester la connexion", v -> tester(false)), Ui.poids(1));
        boutons.addView(Ui.bouton(this, "Enregistrer", v -> tester(true)), Ui.poids(1));
        c.addView(boutons);
        if (!nouveau) c.addView(Ui.bouton(this, "Supprimer ce lecteur de ce téléphone", v -> supprimer()));
        setContentView(Ui.defilant(c));

        int f = Arrays.asList(CODES).indexOf(origine.fournisseur);
        fournisseur.setSelection(Math.max(0, f));
        int r = Arrays.asList(Lecteur.REGIONS_OVH).indexOf(origine.region);
        region.setSelection(Math.max(0, r));
        endpoint.setText(origine.endpointPerso);
        regionPerso.setText(origine.regionPerso);
        bucket.setText(origine.bucket);
        nom.setText(origine.nom);
        rafraichissement.setText(String.valueOf(origine.rafraichissement));
        fournisseur.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { majBlocs(); }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });
        majBlocs();
    }

    private void majBlocs() {
        String code = CODES[fournisseur.getSelectedItemPosition()];
        blocOvh.setVisibility(code.equals(Lecteur.OVH) ? View.VISIBLE : View.GONE);
        blocAutre.setVisibility(code.equals(Lecteur.AUTRE) ? View.VISIBLE : View.GONE);
        String actuel = nom.getText().toString().trim();
        if (nouveau && (actuel.isEmpty() || actuel.equals("Cirrova") || actuel.equals("Cloud Storj") || actuel.equals("Cloud S3")))
            nom.setText(code.equals(Lecteur.OVH) ? "Cirrova" : code.equals(Lecteur.STORJ) ? "Cloud Storj" : "Cloud S3");
    }

    private void afficher(String t, boolean ok) {
        etat.setText(t);
        etat.setTextColor(ok ? 0xFF2E7D32 : 0xFFC62828);
    }

    /** Lecteur tel que saisi (sans les clés). */
    private Lecteur saisi() {
        Lecteur l = origine.copie();
        l.fournisseur = CODES[fournisseur.getSelectedItemPosition()];
        l.region = Lecteur.REGIONS_OVH[region.getSelectedItemPosition()];
        l.endpointPerso = endpoint.getText().toString().trim();
        l.regionPerso = regionPerso.getText().toString().trim();
        l.bucket = bucket.getText().toString().trim();
        l.nom = nom.getText().toString().trim();
        try { l.rafraichissement = Math.max(15, Integer.parseInt(rafraichissement.getText().toString().trim())); } catch (NumberFormatException e) { l.rafraichissement = 30; }
        return l;
    }

    /** { accès, secrète } saisies ou existantes. */
    private String[] cles() {
        String a = acces.getText().toString().trim(), s = secrete.getText().toString().trim();
        String[] existantes = nouveau ? null : Cles.lire(this, origine.id);
        if (a.isEmpty() && existantes != null) a = existantes[0];
        if (s.isEmpty() && existantes != null) s = existantes[1];
        if (a.isEmpty() || s.isEmpty()) return null;
        return new String[]{a, s};
    }

    private String erreurConnexion(Lecteur l) {
        if (l.fournisseur.equals(Lecteur.AUTRE) && !l.endpointPerso.startsWith("http")) return "Indique l'adresse S3 (elle commence par https://).";
        if (cles() == null) return "Saisis la clé d'accès et la clé secrète.";
        return null;
    }

    private String erreurBucket(Lecteur l) {
        if (l.bucket.isEmpty()) return "Indique le bucket, ou utilise « Lister mes buckets ».";
        if (l.bucket.contains("://") || l.bucket.contains("storjshare") || l.bucket.contains("/"))
            return "« " + l.bucket + " » est une adresse, pas un nom de bucket. Mets seulement le nom du bucket (ex. mes-fichiers), ou utilise « Lister mes buckets ».";
        return null;
    }

    private S3 client(Lecteur l) {
        String[] k = cles();
        return new S3(l.endpoint(), l.regionSignature(), k[0], k[1]);
    }

    private void listerBuckets() {
        final Lecteur l = saisi();
        String err = erreurConnexion(l);
        if (err != null) { afficher(err, false); return; }
        afficher("Recherche des buckets…", true);
        Ui.tache(this, () -> client(l).buckets(), buckets -> {
            if (buckets.isEmpty()) { afficher("Connexion réussie, mais aucun bucket sur ce compte. Crée-en un dans la console du fournisseur.", false); return; }
            afficher(buckets.size() + " bucket(s) trouvé(s).", true);
            List<String> choix = new ArrayList<>(buckets);
            choix.add(0, Lecteur.TOUS);
            new AlertDialog.Builder(this).setTitle("Choisis ton bucket")
                    .setItems(choix.toArray(new String[0]), (d, w) -> bucket.setText(choix.get(w)))
                    .setNeutralButton("Choisir plusieurs…", (d, w) -> choisirPlusieurs(buckets))
                    .setNegativeButton("Annuler", null).show();
        }, e -> afficher("Échec : " + S3.traduire(e), false));
    }

    private void choisirPlusieurs(List<String> buckets) {
        Set<String> actuels = new HashSet<>(saisi().buckets());
        boolean[] coches = new boolean[buckets.size()];
        for (int i = 0; i < coches.length; i++) coches[i] = actuels.contains(buckets.get(i));
        new AlertDialog.Builder(this).setTitle("Coche les buckets à afficher dans ce lecteur")
                .setMultiChoiceItems(buckets.toArray(new String[0]), coches, (d, w, c) -> coches[w] = c)
                .setPositiveButton("OK", (d, w) -> {
                    List<String> l = new ArrayList<>();
                    for (int i = 0; i < coches.length; i++) if (coches[i]) l.add(buckets.get(i));
                    if (l.isEmpty()) { afficher("Coche au moins un bucket.", false); return; }
                    bucket.setText(String.join(", ", l));
                    afficher(l.size() == 1 ? "Bucket choisi : " + l.get(0) + "." : l.size() + " buckets choisis : un dossier par bucket dans ce lecteur.", true);
                })
                .setNegativeButton("Annuler", null).show();
    }

    private void tester(boolean enregistrer) {
        final Lecteur l = saisi();
        String err = erreurConnexion(l);
        if (err == null) err = erreurBucket(l);
        if (err == null && enregistrer) {
            if (l.nom.isEmpty() || l.nom.contains("/")) err = "Indique un nom affiché.";
            else for (Lecteur a : Reglages.lecteurs(this))
                if (!a.id.equals(l.id) && a.nom.equalsIgnoreCase(l.nom)) err = "Un autre lecteur s'appelle déjà « " + l.nom + " ».";
        }
        if (err != null) { afficher(err, false); return; }
        afficher(enregistrer ? "Vérification avant d'enregistrer…" : "Test en cours…", true);
        final String[] k = cles();
        Ui.tache(this, () -> {
            S3 s3 = client(l);
            if (l.tous()) s3.buckets();
            else for (String b : l.buckets()) {
                try { s3.lister(b, Chemins.INTERNE + "/", true); }
                catch (S3.Erreur e) { throw new java.io.IOException(b + " : " + S3.traduire(e)); }
            }
            return true;
        }, ok -> {
            afficher(l.tous() ? "Connexion réussie à tous les buckets du compte." : "Connexion réussie à " + String.join(", ", l.buckets()) + ".", true);
            if (!enregistrer) return;
            Cles.enregistrer(this, l.id, k[0], k[1]);
            Reglages.enregistrer(this, l);
            Index.invaliderLecteur(l.id);
            Ui.travail.execute(() -> Presence.publier(getApplicationContext(), l));
            Ui.toast(this, "« " + l.nom + " » enregistré. Il apparaît aussi dans l'appli Fichiers d'Android.");
            finish();
        }, e -> afficher("Échec : " + S3.traduire(e), false));
    }

    private void supprimer() {
        Ui.confirmer(this, "Supprimer « " + origine.nom + " » ?", "Le lecteur et ses clés sont retirés de ce téléphone. Rien n'est supprimé dans le cloud.",
                "Supprimer", () -> { Base.get(this).oublierLecteur(origine.id); Reglages.supprimer(this, origine.id); finish(); });
    }
}
