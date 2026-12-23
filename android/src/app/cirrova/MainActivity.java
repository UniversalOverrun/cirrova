package app.cirrova;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;

/** Écran principal : la liste des lecteurs (comme « Ce PC »), puis l'explorateur de chaque lecteur. */
public final class MainActivity extends Activity {
    public static final String EXTRA_MAJ = "maj", EXTRA_DOSSIER = "dossier";
    private static final int CHOIX_ENVOI = 1, CHOIX_ENREGISTRER = 2, CAPTURE = 3;

    private Lecteur lecteur;           // null = liste des lecteurs
    private String dossier = "";
    private final List<Ligne> lignes = new ArrayList<>();
    private Adaptateur adaptateur;
    private TextView chemin, etatEnvois, vide;
    private LinearLayout barreChoix;
    private TextView texteChoix;
    private ListView liste;
    private Button plus;
    private String capture;            // fichier où l'appareil photo enregistre

    // Mode « choisir un dossier » : envoi de fichiers partagés, ou déplacement
    private ArrayList<Uri> aEnvoyer;
    private String aDeplacer, lecteurDeplacement;
    private File aEnregistrer;
    private final Runnable surEnvois = () -> Ui.principal.post(this::majEtatEnvois);
    private long generation;

    static final class Ligne {
        Lecteur lecteur;           // ligne « lecteur » de l'accueil
        Index.Element element;
        String icone, nom, detail;
        boolean alerte;
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout racine = new LinearLayout(this);
        racine.setOrientation(LinearLayout.VERTICAL);
        chemin = Ui.petit(this, "");
        int p = Ui.dp(this, 12);
        chemin.setPadding(p, Ui.dp(this, 6), p, Ui.dp(this, 6));
        chemin.setSingleLine(true);
        chemin.setEllipsize(TextUtils.TruncateAt.START);
        racine.addView(chemin);

        FrameLayout centre = new FrameLayout(this);
        liste = new ListView(this);
        adaptateur = new Adaptateur();
        liste.setAdapter(adaptateur);
        liste.setOnItemClickListener((parent, v, pos, id) -> clic(lignes.get(pos)));
        liste.setOnItemLongClickListener((parent, v, pos, id) -> { menuLigne(lignes.get(pos)); return true; });
        centre.addView(liste);
        vide = Ui.texte(this, "");
        vide.setGravity(Gravity.CENTER);
        vide.setPadding(Ui.dp(this, 32), 0, Ui.dp(this, 32), 0);
        centre.addView(vide, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        plus = Ui.boutonRond(this, "+", "Ajouter : fichiers, photos, appareil photo ou nouveau dossier", v -> menuAjouter());
        int t = Ui.dp(this, 60), m = Ui.dp(this, 20);
        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(t, t, Gravity.BOTTOM | Gravity.END);
        pp.setMargins(m, m, m, m);
        centre.addView(plus, pp);
        liste.setPadding(0, 0, 0, t + 2 * m);   // la dernière ligne reste accessible sous le bouton
        liste.setClipToPadding(false);
        racine.addView(centre, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        barreChoix = Ui.ligne(this);
        barreChoix.setPadding(p, p / 2, p, p / 2);
        texteChoix = Ui.texte(this, "");
        barreChoix.addView(texteChoix, Ui.poids(1));
        barreChoix.addView(Ui.bouton(this, "Annuler", v -> quitterChoix()));
        barreChoix.addView(Ui.bouton(this, "Ici", v -> validerChoix()));
        barreChoix.setVisibility(View.GONE);
        racine.addView(barreChoix);

        etatEnvois = Ui.petit(this, "");
        etatEnvois.setPadding(p, Ui.dp(this, 8), p, Ui.dp(this, 8));
        etatEnvois.setOnClickListener(v -> startActivity(new Intent(this, EtatActivity.class)));
        racine.addView(etatEnvois);
        setContentView(racine);

        if (b != null) {
            String id = b.getString("lecteur");
            lecteur = id == null ? null : Reglages.lecteur(this, id);
            dossier = b.getString("dossier", "");
            capture = b.getString("capture");
            aEnvoyer = b.getParcelableArrayList("aEnvoyer");
            majBarreChoix();
        }
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 9);
        if (b == null) traiterIntent(getIntent());
    }

    @Override protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        if (lecteur != null) b.putString("lecteur", lecteur.id);
        b.putString("dossier", dossier);
        b.putString("capture", capture);
        b.putParcelableArrayList("aEnvoyer", aEnvoyer);
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        traiterIntent(i);
    }

    private void traiterIntent(Intent i) {
        if (i == null) return;
        if (i.getBooleanExtra(EXTRA_MAJ, false)) { i.removeExtra(EXTRA_MAJ); MisesAJourActivity.chercher(this, false); }
        String action = i.getAction();
        Destinations.Destination direct = Destinations.lire(this, i.getStringExtra(Intent.EXTRA_SHORTCUT_ID));
        Destinations.Destination montrer = Destinations.lire(this, i.getStringExtra(EXTRA_DOSSIER));
        if (montrer != null) { lecteur = montrer.lecteur; dossier = montrer.chemin; }
        ArrayList<Uri> uris = new ArrayList<>();
        if (Intent.ACTION_SEND.equals(action)) {
            Uri u = i.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) uris.add(u);
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            ArrayList<Uri> l = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (l != null) uris.addAll(l);
        }
        if (Intent.ACTION_SEND.equals(action) || Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            setIntent(new Intent(this, MainActivity.class));
            if (uris.isEmpty()) { Ui.toast(this, "Rien à envoyer (seuls les fichiers sont acceptés)."); return; }
            if (direct != null) envoyerVers(direct, uris); else choisirDestination(uris);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        Moteur.utilise();
        Envois.ecouter(surEnvois);
        if (lecteur != null && Reglages.lecteur(this, lecteur.id) == null) { lecteur = null; dossier = ""; }
        if (lecteur != null) lecteur = Reglages.lecteur(this, lecteur.id);
        afficher(false);
        majEtatEnvois();
    }

    @Override protected void onPause() {
        super.onPause();
        Envois.oublier(surEnvois);
    }

    // ------------------------------------------------------------------ affichage

    private void afficher(boolean forcer) {
        invalidateOptionsMenu();
        majPlus();
        if (lecteur == null) { afficherAccueil(); return; }
        setTitle(lecteur.nom);
        String rel = dossier.isEmpty() ? "" : lecteur.relatif(dossier);
        chemin.setText("☁ " + lecteur.nom + (rel.isEmpty() ? "" : " › " + rel.replace("/", " › ").replaceAll(" › $", "")));
        chemin.setVisibility(View.VISIBLE);
        final Lecteur l = lecteur;
        final String d = dossier;
        final long gen = ++generation;
        List<Index.Element> connus = forcer ? null : Index.connu(this, l, d);
        if (connus != null) remplir(l, construire(l, connus));
        else { lignes.clear(); adaptateur.notifyDataSetChanged(); vide.setText("Chargement…"); vide.setVisibility(View.VISIBLE); }
        if (connus == null || !Index.frais(l, d)) {
            Ui.tache(this, () -> construire(l, Index.lister(this, l, d, true)),
                    r -> { if (gen == generation) remplir(l, r); },
                    e -> {
                        if (gen != generation) return;
                        if (lignes.isEmpty()) { vide.setText("Impossible d'afficher ce dossier :\n" + S3.traduire(e) + "\n\nMenu ⋮ > Actualiser pour réessayer."); vide.setVisibility(View.VISIBLE); }
                        else Ui.toast(this, S3.traduire(e));
                    });
        }
    }

    private void afficherAccueil() {
        setTitle("Cirrova");
        chemin.setVisibility(View.GONE);
        lignes.clear();
        for (Lecteur l : Reglages.lecteurs(this)) {
            Ligne x = new Ligne();
            x.lecteur = l;
            x.icone = "☁️";
            x.nom = l.nom;
            x.detail = l.resume();
            lignes.add(x);
        }
        adaptateur.notifyDataSetChanged();
        if (lignes.isEmpty()) {
            vide.setText("Aucun lecteur pour l'instant.\n\nMenu ⋮ > « Ajouter un lecteur » : choisis OVHcloud ou Storj, colle tes clés S3 et choisis ton bucket, comme sur le PC.");
            vide.setVisibility(View.VISIBLE);
        } else vide.setVisibility(View.GONE);
    }

    /** Prépare les lignes (accès à la base : hors de l'écran). */
    private List<Ligne> construire(Lecteur l, List<Index.Element> elements) {
        List<Ligne> res = new ArrayList<>();
        for (Index.Element e : elements) {
            Ligne x = new Ligne();
            x.element = e;
            x.nom = e.nom;
            x.icone = Chemins.icone(e.nom, e.dossier);
            StringBuilder s = new StringBuilder();
            Verrous.Verrou v = e.dossier && Chemins.cle(e.chemin).isEmpty() && !l.tous() && !l.multi() ? null : Verrous.bloque(this, l, e.chemin);
            if (e.dossier) {
                if (Chemins.cle(e.chemin).isEmpty()) s.append("Bucket");
                if (e.enAttente) s.append(s.length() > 0 ? " · " : "").append("⏳ envois en attente");
                if (v != null) s.append(s.length() > 0 ? " · " : "").append("🔒 contient un fichier utilisé sur ").append(v.pc);
            } else {
                s.append(Chemins.taille(e.taille));
                if (e.date > 0) s.append(" · ").append(Dates.court(e.date));
                if (v != null) { s.append(" · 🔒 lecture seule, utilisé sur ").append(v.pc); x.alerte = true; }
                else if (e.enAttente) {
                    if (e.erreurEnvoi != null) { s.append(" · ⚠ envoi en échec : ").append(e.erreurEnvoi); x.alerte = true; }
                    else s.append(" · ⏳ en attente d'envoi");
                } else if (Cache.present(this, l, e.chemin, e)) s.append(" · ✓ sur le téléphone");
            }
            x.detail = s.toString();
            res.add(x);
        }
        final String tri = Reglages.tri(this);
        Collections.sort(res, (a, b) -> {
            if (a.element.dossier != b.element.dossier) return a.element.dossier ? -1 : 1;
            if (tri.equals("date") && !a.element.dossier) return Long.compare(b.element.date, a.element.date);
            if (tri.equals("taille") && !a.element.dossier) return Long.compare(b.element.taille, a.element.taille);
            return a.nom.compareToIgnoreCase(b.nom);
        });
        return res;
    }

    private void remplir(Lecteur l, List<Ligne> r) {
        if (lecteur == null || !lecteur.id.equals(l.id)) return;
        lignes.clear();
        lignes.addAll(r);
        adaptateur.notifyDataSetChanged();
        if (lignes.isEmpty()) { vide.setText("Dossier vide.\n\nTouche « + » pour y ajouter des fichiers."); vide.setVisibility(View.VISIBLE); }
        else vide.setVisibility(View.GONE);
    }

    private void majEtatEnvois() {
        List<Base.Envoi> attente = Base.get(this).tousLesEnvois();
        Envois.Etat e = Envois.enCours;
        if (attente.isEmpty()) { etatEnvois.setText("✓ Tout est synchronisé"); return; }
        StringBuilder s = new StringBuilder("⏳ ").append(attente.size()).append(" fichier(s) à envoyer");
        if (e != null && e.total > 0) s.append(" · « ").append(Chemins.nom(e.chemin)).append(" » ").append(e.fait * 100 / e.total).append(" %");
        else if (Envois.attenteReseau != null) s.append(" · ").append(Envois.attenteReseau);
        else for (Base.Envoi x : attente) if (x.erreur != null) { s.append(" · ⚠ ").append(x.erreur); break; }
        etatEnvois.setText(s);
    }

    private final class Adaptateur extends BaseAdapter {
        @Override public int getCount() { return lignes.size(); }
        @Override public Object getItem(int i) { return lignes.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public View getView(int i, View v, ViewGroup parent) {
            LinearLayout l = (LinearLayout) v;
            if (l == null) {
                l = Ui.ligne(MainActivity.this);
                int p = Ui.dp(MainActivity.this, 12);
                l.setPadding(p, p, p, p);
                TextView icone = new TextView(MainActivity.this);
                icone.setTextSize(26);
                icone.setPadding(0, 0, p, 0);
                LinearLayout textes = new LinearLayout(MainActivity.this);
                textes.setOrientation(LinearLayout.VERTICAL);
                TextView nom = Ui.texte(MainActivity.this, "");
                nom.setTextSize(16);
                TextView detail = Ui.petit(MainActivity.this, "");
                textes.addView(nom);
                textes.addView(detail);
                l.addView(icone);
                l.addView(textes, Ui.poids(1));
            }
            Ligne x = lignes.get(i);
            ((TextView) l.getChildAt(0)).setText(x.icone);
            LinearLayout textes = (LinearLayout) l.getChildAt(1);
            TextView nom = (TextView) textes.getChildAt(0);
            nom.setText(x.nom);
            nom.setTypeface(x.lecteur != null ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            TextView detail = (TextView) textes.getChildAt(1);
            detail.setText(x.detail);
            detail.setTextColor(x.alerte ? 0xFFD32F2F : nom.getCurrentTextColor());
            detail.setVisibility(x.detail == null || x.detail.isEmpty() ? View.GONE : View.VISIBLE);
            return l;
        }
    }

    // ------------------------------------------------------------------ navigation

    private void clic(Ligne x) {
        if (x.lecteur != null) { ouvrirLecteur(x.lecteur); return; }
        if (x.element.dossier) { dossier = x.element.chemin; afficher(false); return; }
        if (enModeChoix()) { Ui.toast(this, "Choisis un dossier, puis touche « Ici »."); return; }
        ouvrirFichier(x.element, false);
    }

    private void ouvrirLecteur(Lecteur l) {
        if (Cles.lire(this, l.id) == null) {
            Ui.message(this, l.nom, "Les clés de ce lecteur sont illisibles sur ce téléphone. Appui long sur le lecteur > Modifier, puis saisis-les à nouveau.");
            return;
        }
        lecteur = l;
        dossier = Chemins.chemin(l.racine());
        afficher(false);
    }

    @Override public void onBackPressed() {
        if (lecteur == null) { super.onBackPressed(); return; }
        String racine = Chemins.chemin(lecteur.racine());
        if (dossier.equals(racine)) { lecteur = null; dossier = ""; afficher(false); return; }
        dossier = Chemins.parent(dossier);
        afficher(false);
    }

    // ------------------------------------------------------------------ fichiers

    private String docUri(Index.Element e) { return Chemins.doc(lecteur, e.chemin); }

    private void ouvrirFichier(Index.Element e, boolean avec) {
        final Lecteur l = lecteur;
        Ui.tache(this, () -> new Verrous.Verrou[]{Verrous.bloqueAJour(this, l, e.chemin)}, r -> {
            if (lecteur == null || !lecteur.id.equals(l.id)) return;
            Verrous.Verrou v = r[0];
            if (v == null) { telechargerPuis(e, f -> lancer(e, avec, false)); return; }
            new AlertDialog.Builder(this).setTitle("Utilisé sur " + v.pc)
                    .setMessage("« " + e.nom + " » est utilisé sur " + v.pc + " depuis " + Dates.heure(v.depuis) + ".\n\n" +
                            "Tu peux l'ouvrir en lecture seule. Il redevient modifiable quelques minutes après la dernière modification sur " + v.pc + ".")
                    .setPositiveButton("Ouvrir en lecture seule", (d, w) -> telechargerPuis(e, f -> lancer(e, avec, true)))
                    .setNegativeButton("Annuler", null).show();
        }, null);
    }

    private void telechargerPuis(Index.Element e, java.util.function.Consumer<File> suite) {
        final Lecteur l = lecteur;
        if (Index.frais(l, Chemins.parent(e.chemin)) && Cache.present(this, l, e.chemin, e)) {
            Ui.tache(this, () -> Cache.obtenir(this, l, e.chemin, null), suite, null);
            return;
        }
        final Ui.Attente a = new Ui.Attente(this, "Téléchargement de « " + e.nom + " »");
        Ui.tache(this, () -> Cache.obtenir(this, l, e.chemin, a),
                f -> { a.fermer(); suite.accept(f); afficher(false); },
                ex -> { a.fermer(); if (!a.annule) Ui.erreur(this, ex); });
    }

    private void lancer(Index.Element e, boolean avec, boolean lectureSeule) {
        Uri u = DocumentsContract.buildDocumentUri(Fournisseur.AUTORITE, docUri(e));
        Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(u, Chemins.mime(e.nom))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | (lectureSeule ? 0 : Intent.FLAG_GRANT_WRITE_URI_PERMISSION));
        try { startActivity(avec ? Intent.createChooser(i, "Ouvrir avec") : i); }
        catch (ActivityNotFoundException ex) {
            if (!avec) { lancer(e, true, lectureSeule); return; }
            Ui.toast(this, "Aucune appli installée ne sait ouvrir ce type de fichier.");
        }
    }

    private void partager(Index.Element e) {
        telechargerPuis(e, f -> {
            Uri u = DocumentsContract.buildDocumentUri(Fournisseur.AUTORITE, docUri(e));
            Intent i = new Intent(Intent.ACTION_SEND).setType(Chemins.mime(e.nom)).putExtra(Intent.EXTRA_STREAM, u)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            i.setClipData(ClipData.newRawUri(e.nom, u));
            startActivity(Intent.createChooser(i, "Partager « " + e.nom + " »"));
        });
    }

    private void enregistrerSurTelephone(Index.Element e) {
        telechargerPuis(e, f -> {
            aEnregistrer = f;
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(Chemins.mime(e.nom)).putExtra(Intent.EXTRA_TITLE, e.nom);
            startActivityForResult(i, CHOIX_ENREGISTRER);
        });
    }

    private void menuLigne(Ligne x) {
        if (x.lecteur != null) { menuLecteur(x.lecteur); return; }
        final Index.Element e = x.element;
        boolean bucket = e.dossier && Chemins.cle(e.chemin).isEmpty();
        List<String> choix = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (e.dossier) {
            choix.add("Ouvrir"); actions.add(() -> { dossier = e.chemin; afficher(false); });
            if (bucket) { choix.add("Corbeille de ce bucket"); actions.add(this::ouvrirCorbeille); }
        } else {
            choix.add("Ouvrir"); actions.add(() -> ouvrirFichier(e, false));
            choix.add("Ouvrir avec…"); actions.add(() -> ouvrirFichier(e, true));
            choix.add("Partager…"); actions.add(() -> partager(e));
            choix.add("Enregistrer sur le téléphone…"); actions.add(() -> enregistrerSurTelephone(e));
        }
        if (!bucket) {
            choix.add("Renommer…"); actions.add(() -> renommer(e));
            choix.add("Déplacer…"); actions.add(() -> { aDeplacer = e.chemin; lecteurDeplacement = lecteur.id; aEnvoyer = null; majBarreChoix(); });
            choix.add("Copier ici une seconde fois"); actions.add(() -> operation("Copie…", () -> Operations.copier(this, lecteur, e.chemin, Chemins.parent(e.chemin))));
            choix.add("Supprimer"); actions.add(() -> supprimer(e));
        }
        if (!e.dossier) {
            choix.add("Anciennes versions…");
            actions.add(() -> startActivity(new Intent(this, VersionsActivity.class).putExtra("lecteur", lecteur.id).putExtra("chemin", e.chemin)));
            choix.add("Propriétés"); actions.add(() -> proprietes(e));
        }
        new AlertDialog.Builder(this).setTitle(e.nom).setItems(choix.toArray(new String[0]), (d, w) -> actions.get(w).run()).show();
    }

    private void menuLecteur(Lecteur l) {
        String[] choix = {"Ouvrir", "Ouvrir dans l'appli Fichiers", "Modifier…", "Supprimer ce lecteur"};
        new AlertDialog.Builder(this).setTitle(l.nom).setItems(choix, (d, w) -> {
            if (w == 0) ouvrirLecteur(l);
            else if (w == 1) ouvrirDansFichiers(l);
            else if (w == 2) startActivity(new Intent(this, LecteurActivity.class).putExtra("lecteur", l.id));
            else Ui.confirmer(this, "Supprimer « " + l.nom + " » ?",
                        "Le lecteur et ses clés sont retirés de ce téléphone. Rien n'est supprimé dans le cloud." +
                        (Base.get(this).envois("lecteur=?", new String[]{l.id}).isEmpty() ? "" : "\n\n⚠ Des fichiers de ce lecteur ne sont pas encore envoyés : ils seront perdus."),
                        "Supprimer", () -> { Base.get(this).oublierLecteur(l.id); Reglages.supprimer(this, l.id); afficher(false); });
        }).show();
    }

    private void renommer(Index.Element e) {
        final Lecteur l = lecteur;
        Ui.saisir(this, "Renommer", e.nom, nom -> {
            if (nom.isEmpty() || nom.equals(e.nom)) return;
            operation("Renommage…", () -> Operations.deplacer(this, l, e.chemin, Chemins.parent(e.chemin), nom));
        });
    }

    private void supprimer(Index.Element e) {
        Ui.confirmer(this, "Supprimer « " + e.nom + " » ?",
                (e.dossier ? "Le dossier et tout son contenu seront supprimés du cloud, sur tous les appareils." : "Le fichier sera supprimé du cloud, sur tous les appareils.") +
                "\n\nSi le versioning est activé sur le bucket, tu pourras le récupérer dans la corbeille cloud.",
                "Supprimer", () -> operation("Suppression…", () -> { Operations.supprimer(this, lecteur, e.chemin); return null; }));
    }

    private void proprietes(Index.Element e) {
        StringBuilder s = new StringBuilder();
        s.append("Emplacement : ").append(lecteur.nom).append(" › ").append(lecteur.relatif(e.chemin)).append('\n');
        s.append("Taille : ").append(Chemins.taille(e.taille)).append(" (").append(e.taille).append(" octets)\n");
        if (e.date > 0) s.append("Modifié (envoi sur le cloud) : ").append(Dates.complet(e.date)).append('\n');
        s.append("Type : ").append(Chemins.mime(e.nom)).append('\n');
        s.append("Sur le téléphone : ").append(Cache.present(this, lecteur, e.chemin, e) ? "oui (copie à jour)" : "non (téléchargé à l'ouverture)").append('\n');
        if (e.enAttente) s.append("Envoi : en attente").append(e.erreurEnvoi != null ? " (" + e.erreurEnvoi + ")" : "").append('\n');
        Verrous.Verrou v = Verrous.bloque(this, lecteur, e.chemin);
        if (v != null) s.append("Lecture seule, utilisé sur : ").append(v.pc).append(" depuis ").append(Dates.heure(v.depuis)).append('\n');
        Ui.message(this, e.nom, s.toString());
    }

    private void operation(String titre, Ui.Tache<?> t) {
        final Ui.Attente a = new Ui.Attente(this, titre);
        Ui.tache(this, t::faire, r -> { a.fermer(); afficher(false); }, ex -> { a.fermer(); Ui.erreur(this, ex); afficher(false); });
    }

    // ------------------------------------------------------------------ choix d'un dossier (envoi, déplacement)

    private boolean enModeChoix() { return aEnvoyer != null || aDeplacer != null; }

    private void majBarreChoix() {
        if (aEnvoyer != null) texteChoix.setText("Choisis le dossier où envoyer " + aEnvoyer.size() + " fichier(s).");
        else if (aDeplacer != null) texteChoix.setText("Choisis où déplacer « " + Chemins.nom(aDeplacer) + " ».");
        barreChoix.setVisibility(enModeChoix() ? View.VISIBLE : View.GONE);
        majPlus();
    }

    private void quitterChoix() { aEnvoyer = null; aDeplacer = null; majBarreChoix(); }

    private void validerChoix() {
        if (lecteur == null || dossier.isEmpty()) { Ui.toast(this, "Ouvre d'abord un lecteur (et un bucket)."); return; }
        if (aEnvoyer != null) { ArrayList<Uri> u = aEnvoyer; quitterChoix(); importer(u); return; }
        if (aDeplacer != null) {
            if (!lecteur.id.equals(lecteurDeplacement)) { Ui.toast(this, "Le déplacement se fait dans le même lecteur."); return; }
            final String de = aDeplacer, vers = dossier;
            quitterChoix();
            operation("Déplacement…", () -> Operations.deplacer(this, lecteur, de, vers, Chemins.nom(de)));
        }
    }

    // ------------------------------------------------------------------ envoi de fichiers du téléphone

    private void majPlus() { plus.setVisibility(enModeChoix() || Reglages.lecteurs(this).isEmpty() ? View.GONE : View.VISIBLE); }

    /** Bouton « + » : dans un dossier, l'envoi y va directement ; ailleurs, la destination est demandée ensuite. */
    private void menuAjouter() {
        List<String> choix = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        choix.add("📄  Fichiers"); actions.add(() -> choisirFichiers("*/*"));
        choix.add("🖼️  Photos et vidéos"); actions.add(() -> choisirFichiers("image/*", "video/*"));
        choix.add("📷  Prendre une photo"); actions.add(() -> capturer(MediaStore.ACTION_IMAGE_CAPTURE, "Photo", ".jpg"));
        choix.add("🎥  Filmer une vidéo"); actions.add(() -> capturer(MediaStore.ACTION_VIDEO_CAPTURE, "Vidéo", ".mp4"));
        if (!dossier.isEmpty()) { choix.add("📁  Nouveau dossier"); actions.add(this::nouveauDossier); }
        new AlertDialog.Builder(this).setTitle(dossier.isEmpty() ? "Envoyer vers le cloud" : "Ajouter dans « " + Chemins.nom(dossier) + " »")
                .setItems(choix.toArray(new String[0]), (d, w) -> actions.get(w).run()).show();
    }

    private void choisirFichiers(String... types) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(types.length == 1 ? types[0] : "*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        if (types.length > 1) i.putExtra(Intent.EXTRA_MIME_TYPES, types);
        try { startActivityForResult(i, CHOIX_ENVOI); }
        catch (ActivityNotFoundException e) { Ui.toast(this, "Le sélecteur de fichiers d'Android est introuvable."); }
    }

    private void capturer(String action, String genre, String extension) {
        try {
            File f = Partage.capture(this, genre, extension);
            capture = f.getName();
            Uri u = Partage.uri(f);
            Intent i = new Intent(action).putExtra(MediaStore.EXTRA_OUTPUT, u)
                    .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            i.setClipData(ClipData.newRawUri("", u));
            startActivityForResult(i, CAPTURE);
        } catch (ActivityNotFoundException e) { Ui.toast(this, "Aucune appli d'appareil photo."); }
        catch (IOException e) { Ui.erreur(this, e); }
    }

    private void nouveauDossier() {
        if (dossier.isEmpty()) { Ui.toast(this, "Ouvre d'abord un bucket."); return; }
        final Lecteur l = lecteur;
        final String d = dossier;
        Ui.saisir(this, "Nouveau dossier", "Nouveau dossier", nom -> {
            if (!nom.isEmpty()) operation("Création…", () -> Operations.creerDossier(this, l, d, nom));
        });
    }

    /** Où envoyer ? Les derniers dossiers utilisés d'abord, sinon on parcourt. */
    private void choisirDestination(ArrayList<Uri> uris) {
        final List<Destinations.Destination> recentes = Destinations.recentes(this);
        Runnable parcourir = () -> { aEnvoyer = uris; aDeplacer = null; majBarreChoix(); };
        if (recentes.isEmpty()) { parcourir.run(); return; }
        List<String> choix = new ArrayList<>();
        for (Destinations.Destination d : recentes) choix.add("📁  " + d.nom());
        choix.add("Choisir un autre dossier…");
        new AlertDialog.Builder(this).setTitle("Envoyer " + uris.size() + " fichier(s) vers")
                .setItems(choix.toArray(new String[0]), (d, w) -> {
                    if (w < recentes.size()) envoyerVers(recentes.get(w), uris); else parcourir.run();
                })
                .setNegativeButton("Annuler", null).show();
    }

    private void envoyerVers(Destinations.Destination d, ArrayList<Uri> uris) {
        lecteur = d.lecteur;
        dossier = d.chemin;
        afficher(false);
        importer(uris);
    }

    private static final class Source { Uri uri; String nom; long taille; }

    private void importer(List<Uri> uris) {
        final Lecteur l = lecteur;
        final String d = dossier;
        Destinations.utiliser(this, l, d);
        Ui.tache(this, () -> {
            List<Source> sources = new ArrayList<>();
            for (Uri u : uris) {
                Source s = new Source();
                s.uri = u;
                s.nom = "fichier";
                s.taille = -1;
                try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
                    if (c != null && c.moveToFirst()) {
                        if (!c.isNull(0)) s.nom = c.getString(0);
                        if (!c.isNull(1)) s.taille = c.getLong(1);
                    }
                } catch (Exception ignored) { }
                if (s.nom.equals("fichier") && u.getLastPathSegment() != null) s.nom = new File(u.getLastPathSegment()).getName();
                s.nom = s.nom.replace('/', '_');
                sources.add(s);
            }
            Set<String> existants = new HashSet<>();
            for (Index.Element e : Index.lister(this, l, d, true)) if (!e.dossier) existants.add(e.nom.toLowerCase(Locale.ROOT));
            int conflits = 0;
            for (Source s : sources) if (existants.contains(s.nom.toLowerCase(Locale.ROOT))) conflits++;
            return new Object[]{sources, conflits, existants};
        }, r -> {
            @SuppressWarnings("unchecked") List<Source> sources = (List<Source>) r[0];
            int conflits = (Integer) r[1];
            @SuppressWarnings("unchecked") Set<String> existants = (Set<String>) r[2];
            if (conflits == 0) { copierEtEnvoyer(l, d, sources, existants, 0); return; }
            new AlertDialog.Builder(this).setTitle(conflits + " fichier(s) existent déjà")
                    .setItems(new String[]{"Remplacer", "Garder les deux (renommer)", "Ignorer ces fichiers"},
                            (x, w) -> copierEtEnvoyer(l, d, sources, existants, w))
                    .setNegativeButton("Annuler", null).show();
        }, null);
    }

    private void envoyer(ArrayList<Uri> uris) { if (lecteur != null && !dossier.isEmpty()) importer(uris); else choisirDestination(uris); }

    /** politique : 0 remplacer, 1 renommer, 2 ignorer. */
    private void copierEtEnvoyer(Lecteur l, String d, List<Source> sources, Set<String> existants, int politique) {
        final Ui.Attente a = new Ui.Attente(this, "Préparation de l'envoi");
        Ui.tache(this, () -> {
            int n = 0;
            if (politique == 0) for (Source s : sources)
                if (existants.contains(s.nom.toLowerCase(Locale.ROOT))) Verrous.verifier(this, l, d + s.nom);
            for (Source s : sources) {
                if (a.annule) break;
                boolean existe = existants.contains(s.nom.toLowerCase(Locale.ROOT));
                String nom = s.nom;
                if (existe && politique == 2) continue;
                if (existe && politique == 1) nom = Operations.nomLibre(this, l, d, s.nom, false);
                String ch = d + nom;
                a.texte("« " + nom + " »");
                Base.Envoi deja = Base.get(this).envoi(l.id, ch);
                File f = deja != null ? new File(deja.fichier) : Cache.fichier(this, l.id, ch);
                File temp = new File(f.getPath() + ".import");
                try (InputStream in = getContentResolver().openInputStream(s.uri); OutputStream out = new FileOutputStream(temp)) {
                    if (in == null) throw new IOException("Fichier illisible : " + s.nom);
                    byte[] buf = new byte[1 << 18];
                    long fait = 0;
                    int k;
                    while ((k = in.read(buf)) > 0) {
                        if (a.annule) throw new InterruptedIOException("Annulé");
                        out.write(buf, 0, k);
                        fait += k;
                        a.avance(fait, s.taille);
                    }
                } catch (IOException ex) { temp.delete(); throw ex; }
                if (Partage.AUTORITE.equals(s.uri.getAuthority())) new File(Partage.dossier(this), s.uri.getLastPathSegment()).delete();
                if (f.exists()) f.delete();
                if (!temp.renameTo(f)) throw new IOException("Impossible de préparer « " + nom + " »");
                Base.get(this).oublierCache(l.id, ch);
                Envois.ajouter(this, l, ch, f, !(existe && politique == 0));
                existants.add(nom.toLowerCase(Locale.ROOT));
                n++;
            }
            return n;
        }, n -> {
            a.fermer();
            Ui.toast(this, n + " fichier(s) en cours d'envoi vers « " + l.nom + " ».");
            afficher(false);
        }, ex -> { a.fermer(); if (!a.annule) Ui.erreur(this, ex); afficher(false); });
    }

    @Override protected void onActivityResult(int code, int resultat, Intent data) {
        super.onActivityResult(code, resultat, data);
        if (code == CAPTURE && capture != null) {
            File f = new File(Partage.dossier(this), capture);
            capture = null;
            if (resultat != RESULT_OK || f.length() == 0) { f.delete(); return; }
            envoyer(new ArrayList<>(Collections.singletonList(Partage.uri(f))));
            return;
        }
        if (resultat != RESULT_OK || data == null) return;
        if (code == CHOIX_ENVOI) {
            ArrayList<Uri> uris = new ArrayList<>();
            if (data.getClipData() != null) for (int i = 0; i < data.getClipData().getItemCount(); i++) uris.add(data.getClipData().getItemAt(i).getUri());
            else if (data.getData() != null) uris.add(data.getData());
            if (!uris.isEmpty()) envoyer(uris);
        } else if (code == CHOIX_ENREGISTRER && aEnregistrer != null && data.getData() != null) {
            final File f = aEnregistrer;
            final Uri u = data.getData();
            final Ui.Attente a = new Ui.Attente(this, "Enregistrement sur le téléphone");
            Ui.tache(this, () -> { copierVers(f, u, a); return null; },
                    r -> { a.fermer(); Ui.toast(this, "Enregistré sur le téléphone."); },
                    ex -> { a.fermer(); Ui.erreur(this, ex); });
        }
    }

    void copierVers(File f, Uri u, S3.Progression p) throws IOException {
        try (InputStream in = new FileInputStream(f); OutputStream out = getContentResolver().openOutputStream(u, "wt")) {
            if (out == null) throw new IOException("Destination illisible");
            byte[] buf = new byte[1 << 18];
            long fait = 0, total = f.length();
            int k;
            while ((k = in.read(buf)) > 0) {
                out.write(buf, 0, k);
                fait += k;
                if (p != null) p.avance(fait, total);
            }
        }
    }

    // ------------------------------------------------------------------ menu

    @Override public boolean onCreateOptionsMenu(Menu m) {
        if (lecteur != null) {
            m.add(0, 1, 0, "Actualiser").setIcon(android.R.drawable.ic_popup_sync).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
            m.add(0, 2, 0, "Envoyer des fichiers ici").setIcon(android.R.drawable.ic_menu_upload).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
            m.add(0, 3, 0, "Nouveau dossier");
            m.add(0, 4, 0, "Trier par…");
            m.add(0, 5, 0, "Ouvrir dans l'appli Fichiers");
            m.add(0, 6, 0, "Corbeille cloud");
        } else {
            m.add(0, 10, 0, "Ajouter un lecteur");
            m.add(0, 6, 0, "Corbeille cloud");
        }
        m.add(0, 11, 0, "État de la synchro");
        m.add(0, 12, 0, "Historique de synchro");
        m.add(0, 13, 0, "Options");
        m.add(0, 14, 0, "À propos");
        return true;
    }

    @Override public boolean onOptionsItemSelected(MenuItem it) {
        switch (it.getItemId()) {
            case 1:
                if (lecteur != null) Index.invaliderLecteur(lecteur.id);
                afficher(true);
                return true;
            case 2:
                choisirFichiers("*/*");
                return true;
            case 3:
                nouveauDossier();
                return true;
            case 4:
                String[] t = {"Nom", "Date (récents d'abord)", "Taille (gros d'abord)"};
                String[] v = {"nom", "date", "taille"};
                new AlertDialog.Builder(this).setTitle("Trier par").setItems(t, (d, w) -> { Reglages.tri(this, v[w]); afficher(false); }).show();
                return true;
            case 5: ouvrirDansFichiers(lecteur); return true;
            case 6: ouvrirCorbeille(); return true;
            case 10: startActivity(new Intent(this, LecteurActivity.class)); return true;
            case 11: startActivity(new Intent(this, EtatActivity.class)); return true;
            case 12: startActivity(new Intent(this, HistoriqueActivity.class).putExtra("lecteur", lecteur != null ? lecteur.id : null)); return true;
            case 13: startActivity(new Intent(this, OptionsActivity.class)); return true;
            case 14: OptionsActivity.aPropos(this); return true;
        }
        return super.onOptionsItemSelected(it);
    }

    private void ouvrirCorbeille() {
        startActivity(new Intent(this, CorbeilleActivity.class).putExtra("lecteur", lecteur != null ? lecteur.id : null)
                .putExtra("bucket", lecteur != null && !dossier.isEmpty() ? Chemins.bucket(dossier) : null));
    }

    private void ouvrirDansFichiers(Lecteur l) {
        Uri racine = DocumentsContract.buildRootUri(Fournisseur.AUTORITE, l.id);
        Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(racine, DocumentsContract.Root.MIME_TYPE_ITEM)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivity(i); return; } catch (ActivityNotFoundException ignored) { }
        try {
            startActivity(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                    .putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri(Fournisseur.AUTORITE, l.racine())));
        } catch (ActivityNotFoundException e) { Ui.toast(this, "L'appli Fichiers d'Android est introuvable."); }
    }
}
