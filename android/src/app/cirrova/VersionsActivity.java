package app.cirrova;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.*;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;

/** Anciennes versions d'un fichier (versioning du bucket) : ouvrir, enregistrer, restaurer. */
public final class VersionsActivity extends Activity {
    private static final int ENREGISTRER = 4;
    private Lecteur l;
    private String chemin;
    private final List<S3.Version> versions = new ArrayList<>();
    private ArrayAdapter<String> adaptateur;
    private TextView etat;
    private S3.Version aEnregistrer;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        l = Reglages.lecteur(this, getIntent().getStringExtra("lecteur"));
        chemin = getIntent().getStringExtra("chemin");
        if (l == null || chemin == null) { finish(); return; }
        setTitle("Versions de « " + Chemins.nom(chemin) + " »");
        LinearLayout c = Ui.colonne(this);
        c.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        etat = Ui.petit(this, "Chargement…");
        c.addView(etat);
        ListView liste = new ListView(this);
        adaptateur = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, new ArrayList<>());
        liste.setAdapter(adaptateur);
        liste.setOnItemClickListener((p, v, pos, id) -> menu(versions.get(pos)));
        c.addView(liste, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(c);
        charger();
    }

    private void charger() {
        final String bucket = Chemins.bucket(chemin), cle = Chemins.cle(chemin);
        Ui.tache(this, () -> {
            List<S3.Version> res = new ArrayList<>();
            for (S3.Version v : l.client(this).versions(bucket, cle)) if (v.cle.equals(cle) && !v.suppression) res.add(v);
            Collections.sort(res, (x, y) -> Long.compare(y.date, x.date));
            String vs = "";
            try { vs = l.client(this).versioning(bucket); } catch (IOException ignored) { }
            return new Object[]{res, vs};
        }, r -> {
            @SuppressWarnings("unchecked") List<S3.Version> res = (List<S3.Version>) r[0];
            versions.clear();
            versions.addAll(res);
            adaptateur.clear();
            for (S3.Version v : res) adaptateur.add(Dates.complet(v.date) + " · " + Chemins.taille(v.taille) + (v.derniere ? "  (version actuelle)" : ""));
            String t = res.size() + " version(s), de la plus récente à la plus ancienne. Touche une version pour l'ouvrir, l'enregistrer ou la restaurer.";
            if (!"Enabled".equals(r[1])) t = "⚠ Le versioning n'est pas activé sur ce bucket : seules la version actuelle et celles d'avant la désactivation sont gardées.\n" + t;
            etat.setText(t);
        }, e -> etat.setText("Erreur : " + S3.traduire(e)));
    }

    private void menu(S3.Version v) {
        String[] choix = v.derniere ? new String[]{"Ouvrir (lecture seule)", "Enregistrer une copie…"}
                : new String[]{"Ouvrir (lecture seule)", "Enregistrer une copie…", "Restaurer cette version"};
        new AlertDialog.Builder(this).setTitle(Dates.complet(v.date)).setItems(choix, (d, w) -> {
            if (w == 0) ouvrir(v);
            else if (w == 1) {
                aEnregistrer = v;
                startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType(Chemins.mime(chemin)).putExtra(Intent.EXTRA_TITLE, Chemins.nom(chemin)), ENREGISTRER);
            } else restaurer(v);
        }).show();
    }

    private void ouvrir(S3.Version v) {
        final Ui.Attente a = new Ui.Attente(this, "Téléchargement de la version");
        Ui.tache(this, () -> {
            String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date(v.date));
            String nom = Chemins.nom(chemin);
            if (nom.startsWith(".")) nom = "_" + nom;
            File f = new File(Partage.dossier(this), stamp + "__" + nom);
            try (OutputStream out = new FileOutputStream(f)) { l.client(this).telecharger(Chemins.bucket(chemin), Chemins.cle(chemin), v.versionId, out, a); }
            return f;
        }, f -> {
            a.fermer();
            Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(Partage.uri(f), Chemins.mime(chemin)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            try { startActivity(i); } catch (ActivityNotFoundException e) { Ui.toast(this, "Aucune appli pour ouvrir ce type de fichier."); }
        }, e -> { a.fermer(); if (!a.annule) Ui.erreur(this, e); });
    }

    private void restaurer(S3.Version v) {
        Ui.confirmer(this, "Restaurer cette version ?", "La version du " + Dates.complet(v.date) + " redevient la version actuelle. " +
                "Rien n'est perdu : la version actuelle rejoint les anciennes versions.", "Restaurer", () -> {
            final Ui.Attente a = new Ui.Attente(this, "Restauration");
            Ui.tache(this, () -> {
                Verrous.verifier(this, l, chemin);
                l.client(this).copier(Chemins.bucket(chemin), Chemins.cle(chemin), v.versionId, Chemins.bucket(chemin), Chemins.cle(chemin));
                Cache.oublier(this, l.id, chemin);
                Index.invalider(l, Chemins.parent(chemin));
                Fournisseur.notifier(this, l, Chemins.parent(chemin));
                Journal.noter(this, l, false, "Copied (replaced existing)", chemin);
                return null;
            }, x -> { a.fermer(); Ui.toast(this, "Version restaurée."); charger(); }, e -> { a.fermer(); Ui.erreur(this, e); });
        });
    }

    @Override protected void onActivityResult(int code, int res, Intent data) {
        super.onActivityResult(code, res, data);
        if (code != ENREGISTRER || res != RESULT_OK || data == null || data.getData() == null || aEnregistrer == null) return;
        final S3.Version v = aEnregistrer;
        final Uri u = data.getData();
        final Ui.Attente a = new Ui.Attente(this, "Téléchargement");
        Ui.tache(this, () -> {
            try (OutputStream out = getContentResolver().openOutputStream(u, "wt")) {
                if (out == null) throw new IOException("Destination illisible");
                l.client(this).telecharger(Chemins.bucket(chemin), Chemins.cle(chemin), v.versionId, out, a);
            }
            return null;
        }, x -> { a.fermer(); Ui.toast(this, "Copie enregistrée."); }, e -> { a.fermer(); if (!a.annule) Ui.erreur(this, e); });
    }
}
