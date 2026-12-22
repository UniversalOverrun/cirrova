package app.cirrova;

import android.app.Activity;
import android.app.TimePickerDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.*;
import java.io.IOException;
import java.time.DayOfWeek;

/** Réglages des mises à jour : activer ou désactiver, choisir les jours et les plages horaires. */
public final class MisesAJourActivity extends Activity {
    private PlagesMaj m;
    private LinearLayout detail, plages;
    private RadioGroup quand;
    private TextView resume, autorisation;
    private Button autoriser;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("Mises à jour");
        m = Reglages.maj(this);
        LinearLayout c = Ui.colonne(this);
        c.addView(Ui.texte(this, "Version installée : " + App.version(this)));
        resume = Ui.petit(this, "");
        c.addView(resume);
        c.addView(Ui.bouton(this, "Rechercher maintenant", v -> chercher(this, true)));

        c.addView(Ui.titre(this, "Automatiques"));
        Switch actives = new Switch(this);
        actives.setText("Installer automatiquement les nouvelles versions");
        actives.setChecked(m.actives);
        actives.setOnCheckedChangeListener((v, x) -> { m.actives = x; enregistrer(); });
        c.addView(actives);

        quand = new RadioGroup(this);
        RadioButton tout = new RadioButton(this), seulement = new RadioButton(this);
        tout.setId(View.generateViewId());
        seulement.setId(View.generateViewId());
        tout.setText("À tout moment");
        seulement.setText("Seulement pendant ces plages horaires :");
        quand.addView(tout);
        quand.addView(seulement);
        quand.check(m.plagesSeulement ? seulement.getId() : tout.getId());
        quand.setOnCheckedChangeListener((g, id) -> { m.plagesSeulement = id == seulement.getId(); enregistrer(); });
        c.addView(quand);

        detail = new LinearLayout(this);
        detail.setOrientation(LinearLayout.VERTICAL);
        GridLayout jours = new GridLayout(this);
        jours.setColumnCount(4);
        for (DayOfWeek d : DayOfWeek.values()) {
            CheckBox x = new CheckBox(this);
            x.setText(PlagesMaj.SEMAINE[d.ordinal()]);
            x.setChecked(m.jours.contains(d));
            x.setOnCheckedChangeListener((v, coche) -> { if (coche) m.jours.add(d); else m.jours.remove(d); enregistrer(); });
            jours.addView(x);
        }
        detail.addView(jours);
        plages = new LinearLayout(this);
        plages.setOrientation(LinearLayout.VERTICAL);
        detail.addView(plages);
        detail.addView(Ui.bouton(this, "Ajouter une plage…", v -> ajouter()));
        detail.addView(Ui.petit(this, "Une plage peut passer minuit, par exemple de 22:00 à 06:00. Le téléphone doit être allumé et connecté pendant la plage. "
                + "Android choisit le moment exact : prévois au moins 2 heures."));
        c.addView(detail);

        c.addView(Ui.titre(this, "Installation"));
        c.addView(Ui.petit(this, "Une mise à jour automatique attend la fin des envois et que l'appli ne serve pas. "
                + (Build.VERSION.SDK_INT >= 31 ? "Si Android demande une confirmation, elle arrive dans une notification." : "Sur cette version d'Android, une notification demande de confirmer.")));
        autorisation = Ui.texte(this, "");
        c.addView(autorisation);
        autoriser = Ui.bouton(this, "Autoriser Cirrova à installer ses mises à jour", v -> {
            try { startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName()))); }
            catch (ActivityNotFoundException e) { Ui.toast(this, "Réglage introuvable : cherche « Installer des applis inconnues » dans les Paramètres."); }
        });
        c.addView(autoriser);
        c.addView(Ui.bouton(this, "Voir toutes les versions sur GitHub", v -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(MiseAJour.page(this)))); }
            catch (ActivityNotFoundException e) { Ui.toast(this, MiseAJour.page(this)); }
        }));
        setContentView(Ui.defilant(c));
        afficher();
    }

    @Override protected void onResume() {
        super.onResume();
        boolean ok = getPackageManager().canRequestPackageInstalls();
        autorisation.setText(ok ? "✓ Cirrova a le droit d'installer ses mises à jour." : "⚠ Android n'autorise pas encore Cirrova à installer ses mises à jour.");
        autoriser.setVisibility(ok ? View.GONE : View.VISIBLE);
    }

    private void enregistrer() {
        Reglages.maj(this, m);
        MajJob.planifier(this);
        afficher();
    }

    private void afficher() {
        resume.setText(m.resume());
        quand.setVisibility(m.actives ? View.VISIBLE : View.GONE);
        detail.setVisibility(m.actives && m.plagesSeulement ? View.VISIBLE : View.GONE);
        plages.removeAllViews();
        for (PlagesMaj.Plage p : m.plages) {
            LinearLayout l = Ui.ligne(this);
            l.addView(Ui.texte(this, "• " + p), Ui.poids(1));
            l.addView(Ui.bouton(this, "Retirer", v -> { m.plages.remove(p); enregistrer(); }));
            plages.addView(l);
        }
    }

    private void ajouter() {
        heure("Début de la plage", 22, debut -> heure("Fin de la plage", 6, fin -> {
            PlagesMaj.Plage p = new PlagesMaj.Plage(debut, fin);
            if (!m.plages.contains(p)) m.plages.add(p);
            enregistrer();
        }));
    }

    private void heure(String titre, int h, java.util.function.IntConsumer suite) {
        TimePickerDialog d = new TimePickerDialog(this, (v, hh, mm) -> suite.accept(hh * 60 + mm), h, 0, true);
        d.setMessage(titre);
        d.show();
    }

    /** Recherche demandée à la main (permise hors des plages), puis propose d'installer. */
    static void chercher(Activity a, boolean direSiRien) {
        final Ui.Attente at = new Ui.Attente(a, "Recherche d'une mise à jour");
        Ui.tache(a, () -> new java.io.File[]{MiseAJour.chercher(a)}, r -> {
            at.fermer();
            if (at.annule) return;
            if (r[0] == null) { if (direSiRien) Ui.message(a, "Mises à jour", MiseAJour.etat); return; }
            Ui.confirmer(a, "Mise à jour disponible", MiseAJour.etat + "\n\nAndroid va te demander de confirmer l'installation" +
                    " (et la première fois, d'autoriser Cirrova à installer des applis). Tes lecteurs et tes réglages sont gardés.", "Installer", () -> {
                try { MiseAJour.installer(a, r[0], false); } catch (IOException e) { Ui.erreur(a, e); }
            });
        }, e -> { at.fermer(); if (!at.annule) Ui.erreur(a, e); });
    }
}
