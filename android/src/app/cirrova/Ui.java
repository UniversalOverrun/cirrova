package app.cirrova;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Petits outils pour construire les écrans sans bibliothèque. */
final class Ui {
    static final ExecutorService travail = Executors.newFixedThreadPool(3);
    static final Handler principal = new Handler(Looper.getMainLooper());

    interface Tache<T> { T faire() throws Exception; }

    /** Travail en arrière-plan, puis résultat (ou erreur) sur l'écran, si l'écran est encore ouvert. */
    static <T> void tache(Activity a, Tache<T> t, Consumer<T> ok, Consumer<Exception> err) {
        travail.execute(() -> {
            try {
                T r = t.faire();
                principal.post(() -> { if (!a.isFinishing() && !a.isDestroyed() && ok != null) ok.accept(r); });
            } catch (Exception e) {
                principal.post(() -> {
                    if (a.isFinishing() || a.isDestroyed()) return;
                    if (err != null) err.accept(e); else erreur(a, e);
                });
            }
        });
    }

    static int dp(Context c, int v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    static LinearLayout colonne(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        int p = dp(c, 16);
        l.setPadding(p, p, p, p);
        return l;
    }

    static LinearLayout ligne(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static ScrollView defilant(View v) {
        ScrollView s = new ScrollView(v.getContext());
        s.addView(v);
        return s;
    }

    static TextView titre(Context c, String t) {
        TextView v = new TextView(c);
        v.setText(t);
        v.setTextSize(18);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setPadding(0, dp(c, 14), 0, dp(c, 6));
        return v;
    }

    static TextView texte(Context c, String t) {
        TextView v = new TextView(c);
        v.setText(t);
        v.setTextSize(15);
        v.setTextIsSelectable(false);
        return v;
    }

    static TextView petit(Context c, String t) {
        TextView v = texte(c, t);
        v.setTextSize(13);
        v.setAlpha(0.7f);
        return v;
    }

    static TextView etiquette(Context c, String t) {
        TextView v = petit(c, t);
        v.setPadding(0, dp(c, 10), 0, 0);
        return v;
    }

    static Button bouton(Context c, String t, View.OnClickListener l) {
        Button b = new Button(c);
        b.setText(t);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        return b;
    }

    /** Gros bouton rond posé par-dessus l'écran. */
    static Button boutonRond(Context c, String t, String description, View.OnClickListener l) {
        Button b = bouton(c, t, l);
        GradientDrawable fond = new GradientDrawable();
        fond.setShape(GradientDrawable.OVAL);
        fond.setColor(0xFF0050D7);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x55FFFFFF), fond, null));
        b.setTextColor(0xFFFFFFFF);
        b.setTextSize(30);
        b.setPadding(0, 0, 0, dp(c, 4));
        b.setMinWidth(0);
        b.setMinHeight(0);
        b.setElevation(dp(c, 6));
        b.setContentDescription(description);
        return b;
    }

    static EditText champ(Context c, String indice, int type) {
        EditText e = new EditText(c);
        e.setHint(indice);
        e.setInputType(type);
        e.setSingleLine(true);
        return e;
    }

    static EditText champTexte(Context c, String indice) { return champ(c, indice, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS); }

    static View espace(Context c, int h) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(c, h)));
        return v;
    }

    static LinearLayout.LayoutParams poids(float p) {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, p);
    }

    static void toast(Context c, String t) { Toast.makeText(c, t, Toast.LENGTH_LONG).show(); }

    static void erreur(Activity a, Throwable e) {
        if (a.isFinishing()) return;
        new AlertDialog.Builder(a).setTitle("Erreur").setMessage(S3.traduire(e)).setPositiveButton("OK", null).show();
    }

    static void message(Activity a, String titre, String texte) {
        new AlertDialog.Builder(a).setTitle(titre).setMessage(texte).setPositiveButton("OK", null).show();
    }

    static void confirmer(Activity a, String titre, String texte, String oui, Runnable action) {
        new AlertDialog.Builder(a).setTitle(titre).setMessage(texte)
                .setPositiveButton(oui, (d, w) -> action.run()).setNegativeButton("Annuler", null).show();
    }

    interface Saisie { void ok(String valeur); }

    static void saisir(Activity a, String titre, String valeur, Saisie s) {
        EditText e = champTexte(a, "");
        e.setText(valeur);
        int point = valeur.lastIndexOf('.');
        e.setSelection(0, point > 0 ? point : valeur.length());
        FrameLayout f = new FrameLayout(a);
        int p = dp(a, 20);
        f.setPadding(p, dp(a, 8), p, 0);
        f.addView(e);
        AlertDialog d = new AlertDialog.Builder(a).setTitle(titre).setView(f)
                .setPositiveButton("OK", (x, w) -> s.ok(e.getText().toString().trim()))
                .setNegativeButton("Annuler", null).create();
        d.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        d.show();
        e.requestFocus();
    }

    /** Fenêtre d'attente avec barre d'avancement et bouton Annuler. */
    static final class Attente implements S3.Progression {
        final AlertDialog dialogue;
        final ProgressBar barre;
        final TextView texte;
        volatile boolean annule;
        private long dernier;

        Attente(Activity a, String titre) {
            LinearLayout l = colonne(a);
            texte = petit(a, "");
            barre = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
            barre.setIndeterminate(true);
            barre.setMax(1000);
            l.addView(barre);
            l.addView(texte);
            dialogue = new AlertDialog.Builder(a).setTitle(titre).setView(l).setCancelable(false)
                    .setNegativeButton("Annuler", (d, w) -> annule = true).show();
        }

        @Override public void avance(long fait, long total) {
            long t = System.currentTimeMillis();
            if (t - dernier < 200 && fait < total) return;
            dernier = t;
            principal.post(() -> {
                if (total > 0) {
                    barre.setIndeterminate(false);
                    barre.setProgress((int) (fait * 1000 / total));
                    texte.setText(Chemins.taille(fait) + " / " + Chemins.taille(total));
                } else texte.setText(Chemins.taille(fait));
            });
        }

        /** Avancement élément par élément (copier, déplacer ou supprimer une sélection). */
        void etape(int fait, int total, String nom) {
            principal.post(() -> {
                barre.setIndeterminate(total < 2);
                barre.setProgress(fait * 1000 / total);
                texte.setText((total < 2 ? "" : (fait + 1) + " / " + total + " · ") + "« " + nom + " »");
            });
        }

        void texte(String t) { principal.post(() -> texte.setText(t)); }
        @Override public boolean annule() { return annule; }
        void fermer() { try { dialogue.dismiss(); } catch (Exception ignored) { } }
    }
}
