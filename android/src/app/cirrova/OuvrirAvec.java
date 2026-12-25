package app.cirrova;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.text.Collator;
import java.util.*;

/**
 * Choix de l'appli qui ouvre un fichier, retenu par extension si on le demande. La liste est la nôtre : celle d'Android ouvre
 * sans rien demander l'appli par défaut, ou la seule qu'elle propose.
 */
final class OuvrirAvec {
    private static final String TOUS = "*/*";

    private static final class Appli {
        ComponentName composant;
        String nom, detail, type;
        Drawable icone;
    }

    private final Activity a;
    private final Uri uri;
    private final String nom, mime, cle, genre;
    private final int droits;

    private OuvrirAvec(Activity a, Uri uri, String nom, int droits) {
        this.a = a; this.uri = uri; this.nom = nom; this.droits = droits;
        mime = Chemins.mime(nom);
        int i = nom.lastIndexOf('.');
        String ext = i > 0 ? nom.substring(i + 1).toLowerCase(Locale.ROOT) : "";
        cle = "ouvrirAvec." + ext;
        genre = ext.isEmpty() ? "fichiers sans extension" : "fichiers ." + ext;
    }

    /** demander : toujours montrer la liste. Sinon, l'appli retenue s'ouvre, ou la seule possible ; à défaut, la liste. */
    static void ouvrir(Activity a, Uri uri, String nom, int droits, boolean demander) {
        OuvrirAvec o = new OuvrirAvec(a, uri, nom, droits);
        if (demander) { o.montrer(false); return; }
        Ui.tache(a, () -> {
            List<Appli> liste = o.applis(o.mime, false);
            ComponentName retenue = o.retenue();
            if (retenue == null) return liste.size() == 1 ? liste.get(0) : null;
            for (Appli x : liste) if (x.composant.equals(retenue)) return x;
            for (Appli x : o.applis(TOUS, false)) if (x.composant.equals(retenue)) return x;
            return null;   // désinstallée depuis
        }, x -> { if (x == null || !o.lancer(x)) o.montrer(false); }, null);
    }

    private ComponentName retenue() { return ComponentName.unflattenFromString(Reglages.texte(a, cle)); }

    private List<Appli> applis(String type, boolean affichage) {
        PackageManager pm = a.getPackageManager();
        List<Appli> r = new ArrayList<>();
        for (ResolveInfo i : pm.queryIntentActivities(intention(type), PackageManager.MATCH_DEFAULT_ONLY | PackageManager.MATCH_ALL)) {
            if (!i.activityInfo.exported) continue;
            if (i.activityInfo.permission != null && a.checkSelfPermission(i.activityInfo.permission) != PackageManager.PERMISSION_GRANTED) continue;
            Appli x = new Appli();
            x.composant = new ComponentName(i.activityInfo.packageName, i.activityInfo.name);
            x.type = type;
            if (affichage) {
                x.nom = i.loadLabel(pm).toString();
                String appli = i.activityInfo.applicationInfo.loadLabel(pm).toString();
                x.detail = appli.equals(x.nom) ? "" : appli;
                x.icone = i.loadIcon(pm);
            }
            r.add(x);
        }
        if (affichage) {
            Collator ordre = Collator.getInstance(Locale.FRANCE);
            r.sort((x, y) -> ordre.compare(x.nom, y.nom));
        }
        return r;
    }

    private Intent intention(String type) { return new Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(droits); }

    private boolean lancer(Appli x) {
        // Avec le type qui a trouvé l'appli : Android 13 refuse une demande que l'appli n'a pas déclarée.
        try { a.startActivity(intention(x.type).setComponent(x.composant)); return true; }
        catch (ActivityNotFoundException | SecurityException e) { return false; }
    }

    private void montrer(boolean toutes) {
        Ui.tache(a, () -> applis(toutes ? TOUS : mime, true), liste -> {
            if (liste.isEmpty()) {
                if (toutes) Ui.toast(a, "Aucune appli installée ne sait ouvrir un fichier."); else montrer(true);
                return;
            }
            ComponentName retenue = retenue();
            CheckBox toujours = new CheckBox(a);
            toujours.setText("Toujours utiliser cette appli pour les " + genre);
            FrameLayout bas = new FrameLayout(a);
            bas.setPadding(Ui.dp(a, 20), Ui.dp(a, 8), Ui.dp(a, 20), 0);
            bas.addView(toujours);
            AlertDialog.Builder b = new AlertDialog.Builder(a).setTitle("Ouvrir « " + nom + " » avec").setView(bas)
                    .setAdapter(new Liste(liste, retenue), (d, w) -> {
                        Appli x = liste.get(w);
                        if (!lancer(x)) { Ui.toast(a, x.nom + " n'a pas pu ouvrir ce fichier."); return; }
                        if (toujours.isChecked()) Reglages.texte(a, cle, x.composant.flattenToString());
                    })
                    .setNegativeButton("Annuler", null);
            if (!toutes) b.setNeutralButton("Toutes les applis", (d, w) -> montrer(true));
            if (retenue != null) b.setPositiveButton("Oublier le choix", (d, w) -> {
                Reglages.texte(a, cle, "");
                Ui.toast(a, "Cirrova demandera de nouveau pour les " + genre + ".");
            });
            b.show();
        }, null);
    }

    private final class Liste extends BaseAdapter {
        private final List<Appli> liste;
        private final ComponentName retenue;

        Liste(List<Appli> liste, ComponentName retenue) { this.liste = liste; this.retenue = retenue; }

        @Override public int getCount() { return liste.size(); }
        @Override public Object getItem(int i) { return liste.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View v, ViewGroup parent) {
            Appli x = liste.get(i);
            LinearLayout l = Ui.ligne(a);
            l.setPadding(Ui.dp(a, 24), Ui.dp(a, 8), Ui.dp(a, 24), Ui.dp(a, 8));
            l.setMinimumHeight(Ui.dp(a, 56));
            ImageView icone = new ImageView(a);
            icone.setImageDrawable(x.icone);
            l.addView(icone, new LinearLayout.LayoutParams(Ui.dp(a, 36), Ui.dp(a, 36)));
            LinearLayout textes = new LinearLayout(a);
            textes.setOrientation(LinearLayout.VERTICAL);
            textes.setGravity(Gravity.CENTER_VERTICAL);
            textes.setPadding(Ui.dp(a, 16), 0, 0, 0);
            textes.addView(Ui.texte(a, x.nom));
            String detail = x.composant.equals(retenue) ? "Utilisée pour les " + genre : x.detail;
            if (!detail.isEmpty()) textes.addView(Ui.petit(a, detail));
            l.addView(textes, Ui.poids(1));
            return l;
        }
    }
}
