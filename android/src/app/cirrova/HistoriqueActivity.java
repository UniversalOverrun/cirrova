package app.cirrova;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.util.*;

/** Historique de synchro : ce téléphone ou tous les appareils (PC compris). */
public final class HistoriqueActivity extends Activity {
    private Spinner lecteurs, periode;
    private Switch tous;
    private ListView liste;
    private TextView diagnostic;
    private List<Lecteur> ls;
    private final List<Journal.Evenement> evenements = new ArrayList<>();
    private BaseAdapter adaptateur;
    private static final int[] JOURS = {1, 7, 30};

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("Historique de synchro");
        ls = Reglages.lecteurs(this);
        LinearLayout c = Ui.colonne(this);
        c.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        if (ls.isEmpty()) { c.addView(Ui.texte(this, "Aucun lecteur.")); setContentView(c); return; }
        List<String> noms = new ArrayList<>();
        for (Lecteur l : ls) noms.add(l.nom);
        LinearLayout haut = Ui.ligne(this);
        lecteurs = new Spinner(this);
        lecteurs.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, noms));
        haut.addView(lecteurs, Ui.poids(1));
        periode = new Spinner(this);
        periode.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, new String[]{"Aujourd'hui", "7 jours", "30 jours"}));
        periode.setSelection(1);
        haut.addView(periode);
        c.addView(haut);
        tous = new Switch(this);
        tous.setText("Tous les appareils (PC compris)  ");
        tous.setChecked(true);
        c.addView(tous);
        liste = new ListView(this);
        adaptateur = new BaseAdapter() {
            @Override public int getCount() { return evenements.size(); }
            @Override public Object getItem(int i) { return evenements.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View v, ViewGroup p) {
                LinearLayout l = (LinearLayout) v;
                if (l == null) {
                    l = new LinearLayout(HistoriqueActivity.this);
                    l.setOrientation(LinearLayout.VERTICAL);
                    l.setPadding(0, Ui.dp(HistoriqueActivity.this, 6), 0, Ui.dp(HistoriqueActivity.this, 6));
                    l.addView(Ui.texte(HistoriqueActivity.this, ""));
                    l.addView(Ui.petit(HistoriqueActivity.this, ""));
                }
                Journal.Evenement e = evenements.get(i);
                TextView t = (TextView) l.getChildAt(0), d = (TextView) l.getChildAt(1);
                t.setText(e.action + (e.fichier.isEmpty() ? "" : " : " + e.fichier));
                t.setTextColor(e.erreur ? 0xFFD32F2F : d.getCurrentTextColor() | 0xFF000000);
                d.setText(Dates.complet(e.date) + " · " + e.pc + (e.erreur ? "\n" + e.detail : ""));
                return l;
            }
        };
        liste.setAdapter(adaptateur);
        c.addView(liste, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        diagnostic = Ui.petit(this, "");
        c.addView(diagnostic);
        setContentView(c);

        String id = getIntent().getStringExtra("lecteur");
        for (int i = 0; i < ls.size(); i++) if (ls.get(i).id.equals(id)) lecteurs.setSelection(i);
        AdapterView.OnItemSelectedListener ecoute = new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long i) { charger(); }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        };
        lecteurs.setOnItemSelectedListener(ecoute);
        periode.setOnItemSelectedListener(ecoute);
        tous.setOnCheckedChangeListener((v, x) -> charger());
    }

    private void charger() {
        final Lecteur l = ls.get(lecteurs.getSelectedItemPosition());
        final boolean t = tous.isChecked();
        final int jours = JOURS[periode.getSelectedItemPosition()];
        diagnostic.setText("Chargement…");
        // Affiche tout de suite ce qui est déjà là, puis relit le cloud.
        evenements.clear();
        evenements.addAll(Journal.lire(this, l, t, jours));
        adaptateur.notifyDataSetChanged();
        Ui.tache(this, () -> {
            String pub = Journal.publier(this, l, true);
            List<String> pcs = null;
            String err = null;
            if (t) try { pcs = Journal.recupererTous(this, l); } catch (Exception e) { err = S3.traduire(e); }
            return new Object[]{Journal.lire(this, l, t, jours), pub, pcs, err};
        }, r -> {
            @SuppressWarnings("unchecked") List<Journal.Evenement> ev = (List<Journal.Evenement>) r[0];
            evenements.clear();
            evenements.addAll(ev);
            adaptateur.notifyDataSetChanged();
            StringBuilder d = new StringBuilder();
            d.append(evenements.size()).append(" événement(s). ");
            d.append("Envoi de ce téléphone (").append(Reglages.appareil(this)).append(") : ").append(r[1] == null ? "réussi" : "échec (" + r[1] + ")");
            if (t) {
                @SuppressWarnings("unchecked") List<String> pcs = (List<String>) r[2];
                if (r[3] != null) d.append(" · lecture des autres : échec (").append(r[3]).append(")");
                else d.append(" · appareils trouvés : ").append(pcs == null || pcs.isEmpty() ? "aucun" : String.join(", ", pcs));
            }
            diagnostic.setText(d);
        }, e -> diagnostic.setText("Erreur : " + S3.traduire(e)));
    }
}
