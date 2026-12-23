package app.cirrova;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.widget.*;
import java.io.File;
import java.io.IOException;

/** Options (comme le sous-menu Options de l'icône sur le PC) et À propos. */
public final class OptionsActivity extends Activity {
    private EditText appareil, cache;
    private TextView batterie, maj;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("Options");
        LinearLayout c = Ui.colonne(this);

        c.addView(Ui.titre(this, "Synchro"));
        Switch verrou = new Switch(this);
        verrou.setText("Verrou entre appareils : un fichier utilisé sur un PC est en lecture seule ici, et ceux que je modifie ici sont en lecture seule sur les PC");
        verrou.setChecked(Reglages.verrou(this));
        verrou.setOnCheckedChangeListener((v, x) -> {
            Reglages.verrou(this, x);
            if (!x) Ui.travail.execute(() -> Verrous.toutRetirer(getApplicationContext()));
        });
        c.addView(verrou);
        c.addView(Ui.espace(this, 10));
        Switch wifi = new Switch(this);
        wifi.setText("Envoyer seulement en Wi-Fi (économise les données mobiles)");
        wifi.setChecked(Reglages.wifiSeulement(this));
        wifi.setOnCheckedChangeListener((v, x) -> { Reglages.wifiSeulement(this, x); Envois.relancer(this); });
        c.addView(wifi);

        c.addView(Ui.etiquette(this, "Nom de ce téléphone (dans l'historique, les verrous et la liste des PC)"));
        appareil = Ui.champTexte(this, Reglages.appareil(this));
        appareil.setText(Reglages.appareilSaisi(this));
        c.addView(appareil);
        c.addView(Ui.etiquette(this, "Taille maximale du cache sur le téléphone (Go)"));
        cache = Ui.champ(this, "4", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        cache.setText(String.valueOf(Reglages.cacheMaxMo(this) / 1024.0).replaceAll("\\.0$", ""));
        c.addView(cache);
        c.addView(Ui.petit(this, "Les fichiers ouverts récemment restent sur le téléphone pour s'ouvrir tout de suite ; au-delà de cette taille, les plus anciens sont effacés (jamais ceux qui ne sont pas encore envoyés)."));

        c.addView(Ui.titre(this, "Fonctionnement en arrière-plan"));
        batterie = Ui.texte(this, "");
        c.addView(batterie);
        c.addView(Ui.bouton(this, "Autoriser Cirrova en arrière-plan", v -> autoriserBatterie()));

        c.addView(Ui.titre(this, "Mises à jour"));
        maj = Ui.texte(this, "");
        c.addView(maj);
        c.addView(Ui.bouton(this, "Mises à jour…", v -> startActivity(new Intent(this, MisesAJourActivity.class))));

        c.addView(Ui.titre(this, "À propos"));
        c.addView(Ui.bouton(this, "À propos de Cirrova…", v -> aPropos(this)));
        c.addView(Ui.bouton(this, "Logiciels utilisés…", v -> {
            try (java.io.InputStream in = getAssets().open("LICENCES.txt")) {
                Ui.message(this, "Logiciels utilisés", new String(S3.toutLire(in), java.nio.charset.StandardCharsets.UTF_8));
            } catch (IOException e) { Ui.erreur(this, e); }
        }));
        setContentView(Ui.defilant(c));
    }

    @Override protected void onResume() {
        super.onResume();
        maj.setText("Version " + App.version(this) + " · " + Reglages.maj(this).resume());
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        boolean libre = pm.isIgnoringBatteryOptimizations(getPackageName());
        batterie.setText(libre ? "✓ Autorisé : les envois continuent même quand l'appli est fermée."
                : "⚠ Limité par l'économie de batterie : Android peut retarder les envois quand l'appli est fermée. Touche le bouton puis « Autoriser ».");
    }

    @Override protected void onPause() {
        super.onPause();
        Reglages.appareil(this, appareil.getText().toString());
        try {
            double go = Double.parseDouble(cache.getText().toString().replace(',', '.'));
            Reglages.cacheMaxMo(this, (int) Math.round(go * 1024));
            Cache.elaguerPlusTard(this);
        } catch (NumberFormatException ignored) { }
    }

    private void autoriserBatterie() {
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
        }
    }

    static void aPropos(Activity a) {
        StringBuilder s = new StringBuilder();
        s.append("Cirrova pour Android, version ").append(App.version(a)).append(" (").append(App.code(a)).append(")\n");
        s.append("Compagnon de l'appli Windows Cirrova : mêmes lecteurs, même historique, mêmes verrous.\n\n");
        s.append("Ce téléphone : ").append(Reglages.appareil(a)).append(" (").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(")\n");
        s.append("Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
        s.append("Lecteurs : ").append(Reglages.lecteurs(a).size()).append('\n');
        for (Lecteur l : Reglages.lecteurs(a)) s.append("  • ").append(l.nom).append(" — ").append(l.resume()).append(" · clé ").append(l.suffixeCle(a)).append('\n');
        s.append("Verrou entre appareils : ").append(Reglages.verrou(a) ? "activé" : "désactivé").append('\n');
        s.append("Envois : ").append(Reglages.wifiSeulement(a) ? "Wi-Fi seulement" : "Wi-Fi et données mobiles").append('\n');
        s.append("Mises à jour automatiques : ").append(Reglages.maj(a).resume()).append('\n');
        s.append("En attente d'envoi : ").append(Base.get(a).tousLesEnvois().size()).append('\n');
        File err = new File(a.getFilesDir(), "erreurs.log");
        if (err.exists() && err.length() > 0) s.append("Journal d'erreurs : ").append(Chemins.taille(err.length())).append(" (copié avec les infos)\n");
        final String infos = s.toString();
        new AlertDialog.Builder(a).setTitle("À propos").setMessage(infos)
                .setPositiveButton("OK", null)
                .setNeutralButton("Copier les infos", (d, w) -> {
                    String tout = infos;
                    if (err.exists()) try {
                        byte[] b = java.nio.file.Files.readAllBytes(err.toPath());
                        String t = new String(b, java.nio.charset.StandardCharsets.UTF_8);
                        tout += "\n--- erreurs.log (fin) ---\n" + (t.length() > 6000 ? t.substring(t.length() - 6000) : t);
                    } catch (IOException ignored) { }
                    ((ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Cirrova", tout));
                    Ui.toast(a, "Infos copiées : colle-les dans ton message.");
                }).show();
    }
}
