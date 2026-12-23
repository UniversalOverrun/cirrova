package app.cirrova;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Predicate;

/** Ajouter ou modifier un lecteur (même fenêtre que « Gérer les lecteurs > Ajouter » sur le PC). */
public final class LecteurActivity extends Activity {
    private static final int CHOIX_CLE = 1;
    private static final long DELAI_CONNEXION = 5 * 60_000L;
    private static final String GUIDE_GOOGLE = "https://github.com/UniversalOverrun/cirrova/blob/main/GOOGLE-DRIVE.md";
    private static final String[] CODES = Lecteur.SERVICES.keySet().toArray(new String[0]);
    private static final String[][] SECURITES = {{"explicite", "FTPS (TLS explicite, recommandé)"}, {"implicite", "FTPS implicite (ancien, port 990)"}, {"aucune", "Aucune (FTP simple)"}};
    private static final String[][] TYPES_DAV = {{"nextcloud", "Nextcloud"}, {"owncloud", "ownCloud"}, {"other", "Autre"}};
    private static final String[][] CONNEXIONS_SFTP = {{"mot de passe", "Mot de passe"}, {"clé", "Fichier de clé privée"}};

    private Lecteur origine;
    private boolean nouveau;
    private LinearLayout colonne;
    private Spinner fournisseur, region, securite, typeDav, connexionSftp;
    private EditText endpoint, regionPerso, port, acces, secrete, phrase, bucket, racine, nom, rafraichissement;
    private TextView libEndpoint, libAcces, libSecrete, libBucket, aide, etat;
    private Button lister, connecter, choisirCle;
    private String nomAuto = "", cleChoisie = "";
    /** Ce qui dépend du service choisi. */
    private final Map<View, Predicate<String>> selonService = new LinkedHashMap<>();

    /** Compte créé par cet écran, effacé si on le quitte sans enregistrer. etatEssai : les réglages dont il vient. */
    private String compteEssai = "", etatEssai = "";
    private volatile int connexion;          // numéro de la connexion en cours dans le navigateur, 0 si aucune
    private static int numero;

    private static boolean serveur(String f) { return f.equals(Lecteur.SFTP) || f.equals(Lecteur.FTP) || f.equals(Lecteur.SMB); }
    private static Lecteur service(String f) { Lecteur l = new Lecteur(); l.fournisseur = f; return l; }
    private static boolean avecCles(String f) { return !service(f).parNavigateur() || f.equals(Lecteur.GOOGLE_DRIVE); }

    /** Ajoute un élément visible seulement pour certains services. */
    private <V extends View> V si(Predicate<String> services, V v) { colonne.addView(v); selonService.put(v, services); return v; }

    private Spinner liste(String[][] choix, String valeur) {
        Spinner s = new Spinner(this);
        String[] noms = new String[choix.length];
        for (int i = 0; i < choix.length; i++) noms[i] = choix[i][1];
        s.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, noms));
        for (int i = 0; i < choix.length; i++) if (choix[i][0].equals(valeur)) s.setSelection(i);
        return s;
    }

    private void auChoix(Spinner s) {
        s.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { majService(); }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });
    }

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

        colonne = Ui.colonne(this);
        LinearLayout c = colonne;
        Predicate<String> s3 = f -> service(f).estS3(), autres = f -> !service(f).avecBuckets();
        c.addView(Ui.etiquette(this, "Service"));
        fournisseur = new Spinner(this);
        fournisseur.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, Lecteur.SERVICES.values().toArray(new String[0])));
        c.addView(fournisseur);
        aide = Ui.petit(this, "");
        c.addView(aide);
        si(f -> f.equals(Lecteur.GOOGLE_DRIVE), Ui.bouton(this, "Comment obtenir ces identifiants ?", v -> ouvrirPage(GUIDE_GOOGLE)));

        Predicate<String> avecRegion = f -> Lecteur.regions(f).length > 0;
        si(avecRegion, Ui.etiquette(this, "Région (celle du bucket)"));
        region = si(avecRegion, new Spinner(this));

        Predicate<String> avecAdresse = f -> f.equals(Lecteur.AUTRE) || f.equals(Lecteur.WEBDAV) || serveur(f);
        si(f -> f.equals(Lecteur.WEBDAV), Ui.etiquette(this, "Type de serveur"));
        typeDav = si(f -> f.equals(Lecteur.WEBDAV), liste(TYPES_DAV, origine.typeWebDav));
        libEndpoint = si(avecAdresse, Ui.etiquette(this, ""));
        endpoint = si(avecAdresse, Ui.champ(this, "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI));
        si(f -> f.equals(Lecteur.AUTRE), Ui.etiquette(this, "Région (facultatif, us-east-1 par défaut)"));
        regionPerso = si(f -> f.equals(Lecteur.AUTRE), Ui.champTexte(this, "us-east-1"));
        si(LecteurActivity::serveur, Ui.etiquette(this, "Port (facultatif)"));
        port = si(LecteurActivity::serveur, Ui.champ(this, "celui par défaut", InputType.TYPE_CLASS_NUMBER));
        si(f -> f.equals(Lecteur.FTP), Ui.etiquette(this, "Chiffrement"));
        securite = si(f -> f.equals(Lecteur.FTP), liste(SECURITES, origine.securiteFtp));

        libAcces = si(LecteurActivity::avecCles, Ui.etiquette(this, ""));
        acces = si(LecteurActivity::avecCles, Ui.champ(this, "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD));
        si(f -> f.equals(Lecteur.SFTP), Ui.etiquette(this, "Se connecter avec"));
        connexionSftp = si(f -> f.equals(Lecteur.SFTP), liste(CONNEXIONS_SFTP, origine.connexionSftp));
        Predicate<String> avecSecret = f -> avecCles(f) && !(f.equals(Lecteur.SFTP) && parCle());
        Predicate<String> avecCle = f -> f.equals(Lecteur.SFTP) && parCle();
        libSecrete = si(avecSecret, Ui.etiquette(this, ""));
        secrete = secret(avecSecret);
        choisirCle = si(avecCle, Ui.bouton(this, "Choisir le fichier de clé…", v -> choisirCle()));
        si(avecCle, Ui.etiquette(this, "Phrase secrète de la clé (si elle en a une)"));
        phrase = secret(avecCle);
        si(LecteurActivity::avecCles, Ui.petit(this, "Les clés et mots de passe sont chiffrés par le coffre sécurisé du téléphone et ne quittent jamais l'appareil, sauf vers ton service."));
        connecter = si(f -> service(f).parNavigateur(), Ui.bouton(this, "", v -> connecter()));

        Predicate<String> avecBuckets = f -> service(f).avecBuckets();
        libBucket = si(avecBuckets, Ui.etiquette(this, ""));
        LinearLayout lb = si(avecBuckets, Ui.ligne(this));
        bucket = Ui.champTexte(this, "mes-fichiers");
        lb.addView(bucket, Ui.poids(1));
        lister = Ui.bouton(this, "", v -> listerBuckets());
        lb.addView(lister);
        si(avecBuckets, Ui.petit(this, "Plusieurs : séparés par des virgules (un dossier pour chacun), ou « " + Lecteur.TOUS + " »."));
        si(autres, Ui.etiquette(this, "Dossier de départ"));
        racine = si(autres, Ui.champTexte(this, ""));
        si(autres, Ui.petit(this, "Mets le même dossier de départ sur tous tes appareils : l'historique et les verrous y sont rangés."));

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

        fournisseur.setSelection(Math.max(0, Arrays.asList(CODES).indexOf(origine.fournisseur)));
        endpoint.setText(origine.estS3() ? origine.endpointPerso : origine.hote);
        regionPerso.setText(origine.regionPerso);
        if (origine.port > 0) port.setText(String.valueOf(origine.port));
        acces.setText(origine.utilisateur);
        bucket.setText(origine.bucket);
        racine.setText(origine.racine);
        nom.setText(origine.nom);
        nomAuto = nouveau ? origine.nom : null;
        rafraichissement.setText(String.valueOf(origine.rafraichissement));
        majService();
        auChoix(fournisseur);
        auChoix(connexionSftp);
    }

    /** Champ masqué, avec sa case « Afficher ». */
    private EditText secret(Predicate<String> services) {
        LinearLayout l = si(services, Ui.ligne(this));
        EditText e = Ui.champ(this, "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        l.addView(e, Ui.poids(1));
        CheckBox voir = new CheckBox(this);
        voir.setText("Afficher");
        voir.setOnCheckedChangeListener((v, coche) -> {
            e.setInputType(InputType.TYPE_CLASS_TEXT | (coche ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD : InputType.TYPE_TEXT_VARIATION_PASSWORD));
            e.setSelection(e.getText().length());
        });
        l.addView(voir);
        return e;
    }

    private String code() { return CODES[fournisseur.getSelectedItemPosition()]; }
    private boolean parCle() { return connexionSftp.getSelectedItemPosition() == 1; }
    private boolean memeService() { return !nouveau && code().equals(origine.fournisseur); }
    private static String texte(EditText e) { return e.getText().toString().trim(); }

    private void majService() {
        String f = code();
        for (Map.Entry<View, Predicate<String>> e : selonService.entrySet()) e.getKey().setVisibility(e.getValue().test(f) ? View.VISIBLE : View.GONE);
        List<String> regions = new ArrayList<>(Arrays.asList(Lecteur.regions(f)));
        if (!regions.isEmpty() && !regions.equals(region.getTag())) {
            region.setTag(new ArrayList<>(regions));
            int r = memeService() || nouveau && f.equals(Lecteur.OVH) ? regions.indexOf(origine.region) : 0;
            region.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, regions));
            region.setSelection(Math.max(0, r));
        }
        libEndpoint.setText(f.equals(Lecteur.AUTRE) ? "Adresse S3 (endpoint)" : f.equals(Lecteur.WEBDAV) ? "Adresse WebDAV" : "Serveur");
        endpoint.setHint(f.equals(Lecteur.AUTRE) ? "https://s3.exemple.com" : f.equals(Lecteur.WEBDAV) ? "https://…/remote.php/dav/files/utilisateur"
                : f.equals(Lecteur.SMB) ? "192.168.1.10" : "serveur.exemple.com");
        String[] libelles = service(f).estS3() ? new String[]{"Clé d'accès (Access Key)", "Clé secrète (Secret Key)"} : new String[]{"Utilisateur", "Mot de passe"};
        switch (f) {
            case Lecteur.AZURE: libelles = new String[]{"Compte de stockage", "Clé du compte"}; break;
            case Lecteur.GOOGLE_DRIVE: libelles = new String[]{"Client ID", "Client secret"}; break;
            case Lecteur.B2: libelles = new String[]{"keyID", "applicationKey"}; break;
            case Lecteur.GOOGLE_CLOUD: libelles = new String[]{"Clé d'accès HMAC", "Code secret HMAC"}; break;
        }
        libAcces.setText(libelles[0]);
        libSecrete.setText(libelles[1]);
        boolean deja = memeService();
        acces.setHint(deja && service(f).estS3() ? "(inchangée, " + origine.suffixeCle(this) + ")" : "");
        secrete.setHint(deja ? "(inchangé)" : "");
        phrase.setHint(deja ? "(inchangée)" : "");
        choisirCle.setText(!cleChoisie.isEmpty() ? "Clé choisie. En choisir une autre…" : deja && origine.parCle() ? "Clé déjà enregistrée. La changer…" : "Choisir le fichier de clé…");
        libBucket.setText(f.equals(Lecteur.AZURE) ? "Conteneur" : "Bucket");
        lister.setText(f.equals(Lecteur.AZURE) ? "Lister mes conteneurs" : "Lister mes buckets");
        racine.setHint(f.equals(Lecteur.SMB) ? "partage, ou partage/dossier" : "facultatif, ex. Travail/Projets");
        aide.setText(aide(f));
        majConnecter();
        // Nom proposé, tant qu'il n'a pas été choisi à la main.
        String actuel = texte(nom);
        if (nomAuto != null && (actuel.isEmpty() || actuel.equals(nomAuto))) {
            nomAuto = f.equals(Lecteur.OVH) ? "Cirrova" : "Cloud " + Lecteur.SERVICES.get(f).split(" \\(")[0].replace(" / FTPS", "");
            nom.setText(nomAuto);
        }
    }

    private static String aide(String f) {
        String sans = Lecteur.SANS_VERSIONS;
        switch (f) {
            case Lecteur.OVH: return "Clés S3 : espace client OVHcloud > Public Cloud > Object Storage > Utilisateurs S3.";
            case Lecteur.STORJ: return "Clés S3 : console Storj > Access Keys > « S3 Credentials ».";
            case Lecteur.B2: return "Clé : console Backblaze > Application Keys > « Add a New Application Key » (pas la clé principale). La région est dans l'« Endpoint » affiché sur la page du bucket.";
            case Lecteur.AWS: return "Clé : console AWS > IAM > Utilisateurs > Informations d'identification de sécurité. La région est celle du bucket.";
            case Lecteur.GOOGLE_CLOUD: return "Clé HMAC : console Google Cloud > Cloud Storage > Paramètres > Interopérabilité. " + sans;
            case Lecteur.AUTRE: return "Tout service compatible Amazon S3 (Wasabi, Scaleway, Cloudflare R2, MinIO…).";
            case Lecteur.AZURE: return "Clé : portail Azure > ton compte de stockage > Clés d'accès. " + sans;
            case Lecteur.GOOGLE_DRIVE: return "Google demande à chacun de créer ses propres identifiants (gratuit, une seule fois). " + sans;
            case Lecteur.DROPBOX: case Lecteur.ONEDRIVE: case Lecteur.BOX:
                return "La connexion se fait sur le site du service, dans ton navigateur. Il demande d'autoriser « rclone », le moteur de Cirrova. " + sans;
            case Lecteur.WEBDAV: return "Nextcloud : l'adresse est dans Fichiers > Paramètres des fichiers, et un « mot de passe d'application » se crée dans Paramètres > Sécurité. " + sans;
            case Lecteur.FTP: return "FTP simple envoie le mot de passe et les fichiers en clair : à réserver à ton réseau local. " + sans;
            case Lecteur.SMB: return "Le serveur doit être sur ton réseau local ou ton VPN : hors de chez toi, ce lecteur ne répond pas. Compte d'un domaine : DOMAINE\\utilisateur. " + sans;
            default: return sans;
        }
    }

    private void afficher(String t, boolean ok) {
        etat.setText(t);
        etat.setTextColor(ok ? 0xFF2E7D32 : 0xFFC62828);
    }

    /** Lecteur tel que saisi (sans les clés). */
    private Lecteur saisi() {
        Lecteur l = origine.copie();
        l.fournisseur = code();
        if (region.getSelectedItem() != null && Lecteur.regions(l.fournisseur).length > 0) l.region = region.getSelectedItem().toString();
        l.bucket = l.avecBuckets() ? texte(bucket) : Compte.BUCKET;
        if (l.estS3()) {
            l.endpointPerso = texte(endpoint);
            l.regionPerso = texte(regionPerso);
            l.compte = "";
        } else {
            l.hote = l.fournisseur.equals(Lecteur.WEBDAV) || serveur(l.fournisseur) ? texte(endpoint) : "";
            try { l.port = serveur(l.fournisseur) ? Integer.parseInt(texte(port)) : 0; } catch (NumberFormatException e) { l.port = texte(port).isEmpty() ? 0 : -1; }
            l.utilisateur = avecCles(l.fournisseur) ? texte(acces) : "";
            String r = l.avecBuckets() ? "" : texte(racine).replace('\\', '/');
            // SFTP et FTP : « / » au début part de la racine du serveur, sinon du dossier de l'utilisateur.
            boolean absolu = r.startsWith("/") && (l.fournisseur.equals(Lecteur.SFTP) || l.fournisseur.equals(Lecteur.FTP));
            l.racine = (absolu ? "/" : "") + r.replaceAll("^/+|/+$", "");
            l.securiteFtp = SECURITES[securite.getSelectedItemPosition()][0];
            l.typeWebDav = TYPES_DAV[typeDav.getSelectedItemPosition()][0];
            l.connexionSftp = CONNEXIONS_SFTP[connexionSftp.getSelectedItemPosition()][0];
        }
        l.nom = texte(nom);
        try { l.rafraichissement = Math.max(15, Integer.parseInt(texte(rafraichissement))); } catch (NumberFormatException e) { l.rafraichissement = 30; }
        return l;
    }

    // ------------------------------------------------------------------ clés et comptes

    /** S3 : { accès, secrète } saisies ou existantes. */
    private String[] cles() {
        String a = texte(acces), s = texte(secrete);
        String[] existantes = memeService() || origine.estS3() && !nouveau ? Cles.lire(this, origine.id) : null;
        if (a.isEmpty() && existantes != null) a = existantes[0];
        if (s.isEmpty() && existantes != null) s = existantes[1];
        if (a.isEmpty() || s.isEmpty()) return null;
        return new String[]{a, s};
    }

    /** Autres services : secrets saisis, complétés par ceux déjà enregistrés. */
    private Comptes.Secrets secrets() {
        Comptes.Secrets s = memeService() ? Comptes.Secrets.lire(this, origine) : new Comptes.Secrets();
        if (secrete.getText().length() > 0) s.motDePasse = secrete.getText().toString();
        if (!cleChoisie.isEmpty()) { s.cle = cleChoisie; s.phrase = ""; }
        if (phrase.getText().length() > 0) s.phrase = phrase.getText().toString();
        return s;
    }

    private boolean secretSaisi() { return secrete.getText().length() > 0 || phrase.getText().length() > 0 || !cleChoisie.isEmpty(); }

    private boolean memeServeur(Lecteur l) {
        return memeService() && l.hote.equals(origine.hote) && l.port == origine.port && l.utilisateur.equals(origine.utilisateur);
    }

    private String erreurConnexion(Lecteur l) {
        String f = l.fournisseur;
        if (f.equals(Lecteur.AUTRE) && !l.endpointPerso.startsWith("http")) return "Indique l'adresse S3 (elle commence par https://).";
        if (l.estS3()) return cles() == null ? "Remplis « " + libAcces.getText() + " » et « " + libSecrete.getText() + " »." : null;
        if (f.equals(Lecteur.WEBDAV) && !l.hote.startsWith("https://") && !l.hote.startsWith("http://")) return "Indique l'adresse WebDAV complète, elle commence par https://.";
        if (serveur(f) && (l.hote.isEmpty() || l.hote.matches(".*[/\\\\ ].*"))) return "Indique seulement le nom ou l'adresse IP du serveur, sans ftp:// ni dossier.";
        if (l.port < 0 || l.port > 65535) return "Le port est un nombre entre 1 et 65535 (vide = celui par défaut).";
        if (f.equals(Lecteur.SMB) && l.racine.isEmpty()) return "Dossier de départ : indique le nom du partage (ex. public, ou public/Documents).";
        if (l.racine.contains("]")) return "Le dossier de départ ne peut pas contenir « ] ».";
        if (l.parNavigateur()) return compte(l).isEmpty() ? "Touche d'abord « Se connecter… »." : null;
        if (l.utilisateur.isEmpty()) return "Remplis « " + libAcces.getText() + " ».";
        Comptes.Secrets s = secrets();
        if (l.parCle() ? s.cle.isEmpty() : s.motDePasse.isEmpty()) return l.parCle() ? "Choisis le fichier de clé privée." : "Remplis « " + libSecrete.getText() + " ».";
        if (memeService() && !secretSaisi() && !memeServeur(l)) return "Le serveur ou l'utilisateur a changé : saisis de nouveau le mot de passe ou la clé.";
        return null;
    }

    private String erreurBucket(Lecteur l) {
        if (l.bucket.isEmpty()) return "Indique « " + libBucket.getText() + " », ou utilise « " + lister.getText() + " ».";
        if (l.bucket.contains("://") || l.bucket.contains("storjshare") || l.bucket.contains("/"))
            return "« " + l.bucket + " » est une adresse, pas un nom de bucket. Mets seulement le nom du bucket (ex. mes-fichiers), ou utilise « Lister mes buckets ».";
        return null;
    }

    /** Compte qui sert à ce lecteur : celui que cet écran vient de créer, sinon celui déjà enregistré. Vide si aucun. */
    private String compte(Lecteur l) {
        if (!compteEssai.isEmpty() && (!l.parNavigateur() || etatEssai.equals(l.fournisseur))) return compteEssai;
        return memeService() ? origine.compte : "";
    }

    /** Hors de l'écran : crée le compte si les réglages ont changé, et donne le cloud à interroger. */
    private Cloud ouvrir(Lecteur l, String[] cles, Comptes.Secrets s, boolean saisi) throws IOException {
        if (l.estS3()) return new S3(l.endpoint(), l.regionSignature(), cles[0], cles[1]);
        Rclone r = Comptes.rclone(this);
        if (!l.parNavigateur()) {
            String etat = l.fournisseur + Comptes.parametres(l, s);
            boolean inchange = memeServeur(l) && !saisi && !origine.compte.isEmpty()
                    && etat.equals(origine.fournisseur + Comptes.parametres(origine, Comptes.Secrets.lire(this, origine)));
            if (inchange) remplacerEssai("", "");
            else if (compteEssai.isEmpty() || !etat.equals(etatEssai))
                // Secret saisi de nouveau : l'identité du serveur SFTP est relue elle aussi (serveur réinstallé).
                remplacerEssai(Comptes.creer(r, l, s, memeServeur(l) && !saisi && !origine.compte.isEmpty() ? origine.compte : null), etat);
        }
        l.compte = compte(l);
        return new Compte(r, l.compte, l.racine, l.avecBuckets());
    }

    private synchronized void remplacerEssai(String compte, String etat) {
        String avant = compteEssai;
        compteEssai = compte;
        etatEssai = etat;
        if (!avant.isEmpty()) { final Rclone r = Comptes.rclone(this); Ui.travail.execute(() -> Comptes.oublier(r, avant)); }
    }

    private void choisirCle() {
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), CHOIX_CLE);
    }

    @Override protected void onActivityResult(int code, int resultat, Intent d) {
        super.onActivityResult(code, resultat, d);
        if (code != CHOIX_CLE || resultat != RESULT_OK || d == null || d.getData() == null) return;
        final Uri u = d.getData();
        Ui.tache(this, () -> {
            try (InputStream in = getContentResolver().openInputStream(u)) {
                if (in == null) throw new IOException("Fichier illisible");
                byte[] b = new byte[65536];
                int n = 0, k;
                while (n < b.length && (k = in.read(b, n, b.length - n)) > 0) n += k;
                String t = new String(b, 0, n, StandardCharsets.UTF_8);
                if (!t.contains("PRIVATE KEY-----")) throw new IOException(t.startsWith("PuTTY")
                        ? "Clé au format PuTTY : exporte-la au format OpenSSH depuis PuTTYgen (Conversions)." : "Ce fichier n'est pas une clé privée SSH.");
                return t;
            }
        }, t -> { cleChoisie = t; majService(); afficher("Clé choisie.", true); }, e -> afficher("Échec : " + S3.traduire(e), false));
    }

    // ------------------------------------------------------------------ connexion dans le navigateur

    private void majConnecter() {
        boolean oui = service(code()).parNavigateur() && !compte(service(code())).isEmpty();
        connecter.setText(connexion != 0 ? "Annuler la connexion" : oui ? "Connecté. Changer de compte…" : "Se connecter…");
        fournisseur.setEnabled(connexion == 0);
    }

    private boolean ouvrirPage(String adresse) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(adresse))); return true; }
        catch (ActivityNotFoundException e) { afficher("Aucun navigateur sur ce téléphone.", false); return false; }
    }

    private void connecter() {
        if (connexion != 0) { finConnexion("Connexion annulée."); return; }
        final Lecteur l = saisi();
        final Comptes.Secrets s = secrets();
        if (l.fournisseur.equals(Lecteur.GOOGLE_DRIVE) && (l.utilisateur.isEmpty() || s.motDePasse.isEmpty())) {
            afficher("Colle d'abord le Client ID et le Client secret (« Comment obtenir ces identifiants ? »).", false);
            return;
        }
        final Rclone r = Comptes.rclone(this);
        final int n = connexion = ++numero;
        final long fin = System.currentTimeMillis() + DELAI_CONNEXION;
        r.oublierLien();
        majConnecter();
        afficher("Ton navigateur s'ouvre : connecte-toi, accepte, puis reviens ici.", true);
        TransfertService.connexion(this, true);
        new Thread(() -> {
            String nomCompte = "";
            IOException erreur = null;
            try { nomCompte = Comptes.creer(r, l, s, null); } catch (IOException e) { erreur = e; }
            final String cree = nomCompte;
            final IOException e = erreur;
            Ui.principal.post(() -> {
                if (connexion != n) { if (!cree.isEmpty()) Ui.travail.execute(() -> Comptes.oublier(r, cree)); return; }
                connexion = 0;
                TransfertService.connexion(this, false);
                if (e == null) { remplacerEssai(cree, l.fournisseur); Ui.toast(this, "Compte connecté."); }
                majConnecter();
                afficher(e == null ? "Compte " + l.nomFournisseur() + " connecté. Touche « Enregistrer »." : "Échec : " + S3.traduire(e), e == null);
            });
        }, "connexion").start();
        Ui.principal.post(new Runnable() {
            @Override public void run() {
                if (connexion != n) return;
                String lien = r.lien();
                if (lien != null) { r.oublierLien(); if (!ouvrirPage(lien)) { finConnexion("Aucun navigateur sur ce téléphone."); return; } }
                if (System.currentTimeMillis() > fin) finConnexion("Pas de réponse du navigateur au bout de 5 minutes.");
                else Ui.principal.postDelayed(this, 300);
            }
        });
    }

    /** Le moteur attend le navigateur : l'arrêter est la seule façon d'annuler. Il redémarre à la prochaine demande. */
    private void finConnexion(String message) {
        connexion = 0;
        final Rclone r = Comptes.rclone(this);
        new Thread(r::arreter).start();
        TransfertService.connexion(this, false);
        majConnecter();
        afficher(message, false);
    }

    @Override protected void onDestroy() {
        if (connexion != 0) finConnexion("");
        remplacerEssai("", "");
        super.onDestroy();
    }

    // ------------------------------------------------------------------ buckets, test, enregistrement

    private void listerBuckets() {
        final Lecteur l = saisi();
        String err = erreurConnexion(l);
        if (err != null) { afficher(err, false); return; }
        afficher("Recherche des buckets…", true);
        final String[] k = l.estS3() ? cles() : null;
        final Comptes.Secrets s = secrets();
        final boolean saisi = secretSaisi();
        Ui.tache(this, () -> ouvrir(l, k, s, saisi).buckets(), buckets -> {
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
        String err = connexion != 0 ? "Termine d'abord la connexion dans le navigateur, ou annule-la." : erreurConnexion(l);
        if (err == null) err = erreurBucket(l);
        if (err == null && enregistrer) {
            if (l.nom.isEmpty() || l.nom.contains("/")) err = "Indique un nom affiché.";
            else for (Lecteur a : Reglages.lecteurs(this))
                if (!a.id.equals(l.id) && a.nom.equalsIgnoreCase(l.nom)) err = "Un autre lecteur s'appelle déjà « " + l.nom + " ».";
        }
        // Autre serveur ou autre dossier de départ : les mêmes chemins désigneraient d'autres fichiers.
        final boolean ailleurs = !nouveau && !(l.estS3() && origine.estS3()) && !(memeServeur(l) && l.racine.equals(origine.racine));
        if (err == null && enregistrer && ailleurs && !Base.get(this).envois("lecteur=?", new String[]{l.id}).isEmpty())
            err = "Des fichiers de ce lecteur attendent d'être envoyés : attends la fin des envois avant de changer d'emplacement.";
        if (err != null) { afficher(err, false); return; }
        afficher(enregistrer ? "Vérification avant d'enregistrer…" : "Test en cours…", true);
        final String[] k = l.estS3() ? cles() : null;
        final Comptes.Secrets secrets = secrets();
        final boolean saisi = secretSaisi();
        Ui.tache(this, () -> {
            Cloud cloud = ouvrir(l, k, secrets, saisi);
            if (!l.estS3()) Comptes.tester(Comptes.rclone(this), l);
            else if (l.tous()) cloud.buckets();
            else for (String b : l.buckets()) {
                try { cloud.lister(b, Chemins.INTERNE + "/", true); }
                catch (S3.Erreur e) { throw new IOException(b + " : " + S3.traduire(e)); }
            }
            return true;
        }, ok -> {
            afficher(!l.avecBuckets() ? "Connexion réussie." : l.tous() ? "Connexion réussie à tous les buckets du compte." : "Connexion réussie à " + String.join(", ", l.buckets()) + ".", true);
            if (!enregistrer) return;
            if (l.estS3()) Cles.enregistrer(this, l.id, k[0], k[1]); else Cles.enregistrer(this, l.id, "compte", secrets.json());
            if (ailleurs) Base.get(this).oublierLecteur(l.id);
            Reglages.enregistrer(this, l);
            if (!origine.compte.isEmpty() && !origine.compte.equals(l.compte)) Comptes.supprimer(this, origine);
            compteEssai = "";   // il est maintenant celui du lecteur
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
