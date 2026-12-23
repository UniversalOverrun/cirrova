package app.cirrova;

import android.app.Activity;
import android.os.Bundle;
import android.os.StatFs;
import android.view.View;
import android.widget.*;
import java.util.*;

/** État de la synchro : envois, cache, verrous, appareils (comme la fenêtre d'état du PC). */
public final class EtatActivity extends Activity {
    private LinearLayout envois, cache, verrous, appareils;
    private ProgressBar barre;
    private final Runnable boucle = new Runnable() {
        @Override public void run() { majEnvois(); majCache(); majVerrous(); if (System.currentTimeMillis() - derniersAppareils > 60_000L) chargerAppareils(); Ui.principal.postDelayed(this, 1500); }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("État de la synchro");
        LinearLayout c = Ui.colonne(this);
        c.addView(Ui.titre(this, "Envois vers le cloud"));
        barre = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        barre.setMax(1000);
        c.addView(barre);
        envois = new LinearLayout(this);
        envois.setOrientation(LinearLayout.VERTICAL);
        c.addView(envois);
        c.addView(Ui.bouton(this, "Réessayer maintenant", v -> { Envois.relancer(this); Ui.toast(this, "Nouvel essai lancé."); }));

        c.addView(Ui.titre(this, "Cache sur le téléphone"));
        cache = new LinearLayout(this);
        cache.setOrientation(LinearLayout.VERTICAL);
        c.addView(cache);
        c.addView(Ui.bouton(this, "Vider le cache (garde les fichiers pas encore envoyés)", v -> Ui.confirmer(this, "Vider le cache ?",
                "Les copies locales sont effacées ; les fichiers seront retéléchargés à la prochaine ouverture. Rien n'est supprimé dans le cloud.",
                "Vider", () -> Ui.tache(this, () -> Cache.elaguer(this, 0), n -> Ui.toast(this, Chemins.taille(n) + " libérés."), null))));

        c.addView(Ui.titre(this, "Fichiers utilisés (verrou entre appareils)"));
        verrous = new LinearLayout(this);
        verrous.setOrientation(LinearLayout.VERTICAL);
        c.addView(verrous);

        c.addView(Ui.titre(this, "Appareils qui utilisent tes lecteurs"));
        appareils = new LinearLayout(this);
        appareils.setOrientation(LinearLayout.VERTICAL);
        c.addView(appareils);
        c.addView(Ui.bouton(this, "Actualiser la liste des appareils", v -> chargerAppareils()));
        setContentView(Ui.defilant(c));
    }

    @Override protected void onResume() {
        super.onResume();
        Moteur.utilise();
        Ui.principal.post(boucle);
        Ui.travail.execute(() -> { for (Lecteur l : Reglages.lecteurs(this)) Verrous.tour(getApplicationContext(), l, true); });
    }

    @Override protected void onPause() { super.onPause(); Ui.principal.removeCallbacks(boucle); }

    private void majEnvois() {
        envois.removeAllViews();
        List<Base.Envoi> liste = Base.get(this).tousLesEnvois();
        Envois.Etat e = Envois.enCours;
        if (e != null && e.total > 0) {
            barre.setVisibility(View.VISIBLE);
            barre.setProgress((int) (e.fait * 1000 / e.total));
            double v = e.vitesse();
            String reste = v > 0 ? " · reste " + duree((long) ((e.total - e.fait) / v)) : "";
            envois.addView(Ui.texte(this, "« " + Chemins.nom(e.chemin) + " » : " + Chemins.taille(e.fait) + " / " + Chemins.taille(e.total)
                    + " · " + Chemins.taille((long) v) + "/s" + reste));
        } else barre.setVisibility(View.GONE);
        if (liste.isEmpty()) { envois.addView(Ui.texte(this, "✓ Tout est synchronisé.")); return; }
        if (Envois.attenteReseau != null) envois.addView(Ui.texte(this, "⏸ " + Envois.attenteReseau));
        envois.addView(Ui.petit(this, liste.size() + " fichier(s) en attente :"));
        int n = 0;
        for (Base.Envoi x : liste) {
            if (++n > 30) { envois.addView(Ui.petit(this, "…")); break; }
            Lecteur l = Reglages.lecteur(this, x.lecteur);
            String t = "• " + (l != null ? l.nom + " › " + l.relatif(x.chemin) : x.chemin);
            if (x.erreur != null) t += "\n   ⚠ " + x.erreur + (x.prochain > System.currentTimeMillis() ? " (nouvel essai à " + Dates.heure(x.prochain) + ")" : "");
            envois.addView(Ui.petit(this, t));
        }
    }

    static String duree(long s) {
        if (s < 60) return s + " s";
        if (s < 3600) return (s / 60) + " min";
        return (s / 3600) + " h " + (s % 3600 / 60) + " min";
    }

    private long dernierCache;

    private void majCache() {
        if (System.currentTimeMillis() - dernierCache < 5000) return;
        dernierCache = System.currentTimeMillis();
        Ui.tache(this, () -> {
            long utilise = Cache.utilise(this);
            StatFs fs = new StatFs(getFilesDir().getPath());
            return new long[]{utilise, fs.getAvailableBytes()};
        }, r -> {
            cache.removeAllViews();
            cache.addView(Ui.texte(this, "Utilisé : " + Chemins.taille(r[0]) + " sur " + Chemins.taille(Reglages.cacheMaxMo(this) * 1024L * 1024L) + " max."));
            cache.addView(Ui.texte(this, "Place libre sur le téléphone : " + Chemins.taille(r[1])));
            for (Lecteur l : Reglages.lecteurs(this)) {
                long h = Index.heure(l, Chemins.chemin(l.racine()));
                cache.addView(Ui.petit(this, l.nom + " : " + (h > 0 ? "index du dossier principal à jour (" + Dates.heure(h) + ")" : "pas encore ouvert depuis le démarrage")));
            }
        }, ex -> { });
    }

    private void majVerrous() {
        verrous.removeAllViews();
        if (!Reglages.verrou(this)) { verrous.addView(Ui.texte(this, "Désactivé (Options).")); return; }
        boolean rien = true;
        for (Lecteur l : Reglages.lecteurs(this)) {
            for (Verrous.Verrou v : Verrous.autres(l)) {
                rien = false;
                verrous.addView(Ui.texte(this, "🔒 " + l.nom + " › " + l.relatif(v.fichier) + "\n   utilisé sur " + v.pc + " depuis " + Dates.heure(v.depuis)));
            }
            for (String m : Verrous.miens(l)) {
                rien = false;
                verrous.addView(Ui.texte(this, "✏️ " + l.nom + " › " + l.relatif(m) + "\n   utilisé sur ce téléphone (en lecture seule sur les autres)"));
            }
        }
        if (rien) verrous.addView(Ui.texte(this, "Aucun fichier utilisé en ce moment."));
        if (Verrous.derniereErreur != null) verrous.addView(Ui.petit(this, "Dernière erreur : " + Verrous.derniereErreur));
    }

    private long derniersAppareils;

    private void chargerAppareils() {
        derniersAppareils = System.currentTimeMillis();
        if (appareils.getChildCount() == 0) appareils.addView(Ui.petit(this, "Chargement…"));
        Ui.tache(this, () -> {
            List<String> lignes = new ArrayList<>();
            List<List<String>> rangs = Arrays.asList(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
            long t = System.currentTimeMillis();
            for (Lecteur l : Reglages.lecteurs(this)) {
                Presence.publier(this, l);
                String err = Presence.derniereErreur(l);
                if (err != null) lignes.add("⚠ " + l.nom + " : ce téléphone n'a pas pu se signaler (" + err + ")");
                List<Presence.Fiche> fiches;
                try { fiches = Presence.lire(this, l); }
                catch (java.io.IOException e) { lignes.add("⚠ " + l.nom + " : liste illisible (" + S3.traduire(e) + ")"); continue; }
                for (Presence.Fiche f : fiches)
                    rangs.get(EtatAppareil.rang(f.telephone(), f.vu, t)).add("• " + f.pc + " (" + l.nom + ")\n   " + EtatAppareil.texte(f.telephone(), f.vu, t) + "\n   version " + f.version + " · clé " + f.cle + " · vu le " + Dates.complet(f.vu));
            }
            lignes.addAll(rangs.get(0));
            lignes.addAll(rangs.get(1));
            return Arrays.asList(lignes, rangs.get(2));
        }, listes -> {
            List<String> lignes = listes.get(0), eteints = listes.get(1);   // les PC éteints en bas, en gris
            appareils.removeAllViews();
            if (lignes.isEmpty() && eteints.isEmpty()) appareils.addView(Ui.texte(this, "Aucun appareil trouvé."));
            for (String t : lignes) appareils.addView(Ui.texte(this, t));
            for (String t : eteints) { android.widget.TextView v = Ui.texte(this, t); v.setAlpha(0.5f); appareils.addView(v); }
        }, e -> { appareils.removeAllViews(); appareils.addView(Ui.texte(this, "Impossible de lire la liste : " + S3.traduire(e))); });
    }
}
