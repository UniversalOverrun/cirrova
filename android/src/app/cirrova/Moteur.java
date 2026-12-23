package app.cirrova;

import android.content.Context;
import java.util.concurrent.*;

/**
 * Tâches de fond tant que l'appli tourne : verrous (30 s), historique (5 min), fiche de l'appareil (30 min),
 * mises à jour (voir MajJob). Seules les mises à jour tournent quand personne n'utilise le cloud.
 */
public final class Moteur {
    private static ScheduledExecutorService ex;
    private static long derniereFiche;
    private static ScheduledFuture<?> calme;
    public static volatile long derniereUtilisation;

    public static synchronized void demarrer(Context c) {
        if (ex != null) return;
        final Context app = c.getApplicationContext();
        ex = Executors.newSingleThreadScheduledExecutor();
        ex.scheduleWithFixedDelay(() -> tour(app), 5, 30, TimeUnit.SECONDS);
        ex.schedule(() -> { for (Lecteur l : Reglages.lecteurs(app)) Journal.convertir(app, l); Envois.reveiller(app); Cache.nettoyer(app); }, 3, TimeUnit.SECONDS);
    }

    /** Appelé à chaque utilisation (écran de l'appli, appli Fichiers) : les tâches de fond restent actives 5 minutes. */
    public static void utilise() { derniereUtilisation = System.currentTimeMillis(); }

    /** Fait « r » quand plus rien ne l'a demandé depuis « ms » millisecondes. */
    static synchronized void apresCalme(Runnable r, long ms) {
        if (ex == null) return;
        if (calme != null) calme.cancel(false);
        calme = ex.schedule(r, ms, TimeUnit.MILLISECONDS);
    }

    public static void tourVerrous(Context c) {
        final Context app = c.getApplicationContext();
        if (ex != null) ex.execute(() -> { for (Lecteur l : Reglages.lecteurs(app)) Verrous.tour(app, l, false); });
    }

    private static void tour(Context c) {
        try {
            long t = System.currentTimeMillis();
            boolean actif = t - derniereUtilisation < 5 * 60_000L;
            for (Lecteur l : Reglages.lecteurs(c)) {
                Verrous.tour(c, l, actif);
                if (actif) Journal.publier(c, l, false);
            }
            if (!actif) return;
            if (t - derniereFiche > 30 * 60_000L) {
                derniereFiche = t;
                for (Lecteur l : Reglages.lecteurs(c)) Presence.publier(c, l);
            }
            if (t - App.debut > 2 * 60_000L) MiseAJour.automatique(c);
        } catch (Exception ignored) { }
    }
}
