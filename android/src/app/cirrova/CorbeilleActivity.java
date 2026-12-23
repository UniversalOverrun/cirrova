package app.cirrova;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.SparseBooleanArray;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.io.*;
import java.util.*;

/** Corbeille cloud : fichiers supprimés que le versioning du bucket garde encore. */
public final class CorbeilleActivity extends Activity {
    private static final int ENREGISTRER = 3;
    private Spinner lecteurs;
    private ListView liste;
    private TextView etat;
    private LinearLayout bandeaux;
    private List<Lecteur> ls;
    private final List<Supprime> fichiers = new ArrayList<>();
    private ArrayAdapter<String> adaptateur;
    private Supprime aEnregistrer;
    private long generation;

    static final class Supprime {
        String bucket, cle, marqueur, derniereVersion;
        long date, taille;
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("Corbeille cloud");
        ls = Reglages.lecteurs(this);
        LinearLayout c = Ui.colonne(this);
        c.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        if (ls.isEmpty()) { c.addView(Ui.texte(this, "Aucun lecteur.")); setContentView(c); return; }
        List<String> noms = new ArrayList<>();
        for (Lecteur l : ls) noms.add(l.nom);
        lecteurs = new Spinner(this);
        lecteurs.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, noms));
        c.addView(lecteurs);
        bandeaux = new LinearLayout(this);
        bandeaux.setOrientation(LinearLayout.VERTICAL);
        c.addView(bandeaux);
        etat = Ui.petit(this, "");
        c.addView(etat);
        liste = new ListView(this);
        liste.setChoiceMode(ListView.CHOICE_MODE_MULTIPLE);
        adaptateur = new ArrayAdapter<>(this, android.R.layout.simple_list_item_multiple_choice, new ArrayList<>());
        liste.setAdapter(adaptateur);
        c.addView(liste, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        LinearLayout boutons = Ui.ligne(this);
        boutons.addView(Ui.bouton(this, "Restaurer", v -> restaurer()), Ui.poids(1));
        boutons.addView(Ui.bouton(this, "Enregistrer une copie…", v -> enregistrer()), Ui.poids(1));
        c.addView(boutons);
        setContentView(c);
        String id = getIntent().getStringExtra("lecteur");
        for (int i = 0; i < ls.size(); i++) if (ls.get(i).id.equals(id)) lecteurs.setSelection(i);
        lecteurs.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long i) { charger(); }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });
    }

    private Lecteur lecteur() { return ls.get(lecteurs.getSelectedItemPosition()); }

    private void charger() {
        final Lecteur l = lecteur();
        final long gen = ++generation;
        bandeaux.removeAllViews();
        fichiers.clear();
        adaptateur.clear();
        if (!l.versionsDisponibles()) { etat.setText(Lecteur.SANS_VERSIONS); return; }
        etat.setText("Recherche des fichiers supprimés…");
        Ui.tache(this, () -> {
            Cloud s3 = l.client(this);
            List<String> buckets = l.tous() ? s3.buckets() : l.buckets();
            Map<String, String> versioning = new LinkedHashMap<>();
            List<Supprime> res = new ArrayList<>();
            for (String b : buckets) {
                try { versioning.put(b, s3.versioning(b)); } catch (IOException e) { versioning.put(b, "?"); }
                Map<String, Supprime> parCle = new HashMap<>();
                Map<String, S3.Version> derniereReelle = new HashMap<>();
                for (S3.Version v : s3.versions(b, "")) {
                    if (v.cle.endsWith("/") || Chemins.interne(b + "/" + v.cle)) continue;
                    if (v.suppression && v.derniere) {
                        Supprime s = new Supprime();
                        s.bucket = b; s.cle = v.cle; s.marqueur = v.versionId; s.date = v.date;
                        parCle.put(v.cle, s);
                    } else if (!v.suppression) {
                        S3.Version d = derniereReelle.get(v.cle);
                        if (d == null || v.date > d.date) derniereReelle.put(v.cle, v);
                    }
                }
                for (Supprime s : parCle.values()) {
                    S3.Version d = derniereReelle.get(s.cle);
                    if (d == null) continue;           // rien à récupérer
                    s.derniereVersion = d.versionId;
                    s.taille = d.taille;
                    res.add(s);
                }
            }
            Collections.sort(res, (x, y) -> Long.compare(y.date, x.date));
            return new Object[]{res, versioning};
        }, r -> {
            if (gen != generation) return;
            @SuppressWarnings("unchecked") List<Supprime> res = (List<Supprime>) r[0];
            @SuppressWarnings("unchecked") Map<String, String> versioning = (Map<String, String>) r[1];
            for (Map.Entry<String, String> e : versioning.entrySet()) {
                if ("Enabled".equals(e.getValue())) continue;
                LinearLayout bd = Ui.ligne(this);
                TextView t = Ui.texte(this, "⚠ Versioning désactivé sur « " + e.getKey() + " » : un fichier supprimé ou écrasé y est perdu.");
                t.setTextColor(0xFFC62828);
                bd.addView(t, Ui.poids(1));
                final String bucket = e.getKey();
                bd.addView(Ui.bouton(this, "Activer", v -> Ui.tache(this, () -> { l.client(this).activerVersioning(bucket); return null; },
                        x -> { Ui.toast(this, "Versioning activé sur « " + bucket + " »."); charger(); }, null)));
                bandeaux.addView(bd);
            }
            fichiers.addAll(res);
            for (Supprime s : res)
                adaptateur.add(Chemins.nom(s.cle) + "\n" + (l.tous() || l.multi() ? s.bucket + "/" : "") + Chemins.parent(s.cle)
                        + " · supprimé le " + Dates.complet(s.date) + " · " + Chemins.taille(s.taille));
            etat.setText(res.isEmpty() ? "La corbeille est vide." : res.size() + " fichier(s) supprimé(s). Coche ceux à récupérer.");
        }, e -> { if (gen == generation) etat.setText("Erreur : " + S3.traduire(e)); });
    }

    private List<Supprime> coches() {
        List<Supprime> r = new ArrayList<>();
        SparseBooleanArray a = liste.getCheckedItemPositions();
        for (int i = 0; i < a.size(); i++) if (a.valueAt(i) && a.keyAt(i) < fichiers.size()) r.add(fichiers.get(a.keyAt(i)));
        return r;
    }

    private void restaurer() {
        final List<Supprime> choix = coches();
        if (choix.isEmpty()) { Ui.toast(this, "Coche d'abord un ou plusieurs fichiers."); return; }
        final Lecteur l = lecteur();
        final Ui.Attente a = new Ui.Attente(this, "Restauration");
        Ui.tache(this, () -> {
            for (Supprime s : choix) {
                // Retirer la marque de suppression remet la dernière version en place, à son emplacement d'origine.
                l.client(this).supprimer(s.bucket, s.cle, s.marqueur);
                Journal.noter(this, l, false, "Copied (new)", s.bucket + "/" + s.cle);
                Index.invalider(l, Chemins.parent(s.bucket + "/" + s.cle));
                Fournisseur.notifier(this, l, Chemins.parent(s.bucket + "/" + s.cle));
            }
            return choix.size();
        }, n -> { a.fermer(); liste.clearChoices(); Ui.toast(this, n + " fichier(s) restauré(s) à leur emplacement d'origine."); charger(); },
           e -> { a.fermer(); Ui.erreur(this, e); charger(); });
    }

    private void enregistrer() {
        List<Supprime> choix = coches();
        if (choix.size() != 1) { Ui.toast(this, "Coche un seul fichier pour en enregistrer une copie."); return; }
        aEnregistrer = choix.get(0);
        startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(Chemins.mime(aEnregistrer.cle)).putExtra(Intent.EXTRA_TITLE, Chemins.nom(aEnregistrer.cle)), ENREGISTRER);
    }

    @Override protected void onActivityResult(int code, int res, Intent data) {
        super.onActivityResult(code, res, data);
        if (code != ENREGISTRER || res != RESULT_OK || data == null || data.getData() == null || aEnregistrer == null) return;
        final Supprime s = aEnregistrer;
        final Uri u = data.getData();
        final Lecteur l = lecteur();
        final Ui.Attente a = new Ui.Attente(this, "Téléchargement");
        Ui.tache(this, () -> {
            try (OutputStream out = getContentResolver().openOutputStream(u, "wt")) {
                if (out == null) throw new IOException("Destination illisible");
                l.client(this).telecharger(s.bucket, s.cle, s.derniereVersion, out, a);
            }
            return null;
        }, x -> { a.fermer(); Ui.toast(this, "Copie enregistrée."); }, e -> { a.fermer(); if (!a.annule) Ui.erreur(this, e); });
    }
}
