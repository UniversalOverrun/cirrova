package app.cirrova;

import android.app.Activity;
import android.app.Application;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Bundle;
import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;

public final class App extends Application {
    public static final String CANAL_ENVOIS = "envois", CANAL_ALERTES = "alertes";
    public static long debut;
    /** Écrans de l'appli visibles en ce moment. */
    public static volatile int visible;
    private static int numeroAlerte = 100;

    @Override public void onCreate() {
        super.onCreate();
        debut = System.currentTimeMillis();
        NotificationManager nm = notifications(this);
        nm.createNotificationChannel(new NotificationChannel(CANAL_ENVOIS, "Envois vers le cloud", NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel(CANAL_ALERTES, "Alertes (fichier ouvert ailleurs, mises à jour)", NotificationManager.IMPORTANCE_HIGH));
        final Thread.UncaughtExceptionHandler avant = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try (PrintWriter w = new PrintWriter(new FileWriter(new File(getFilesDir(), "erreurs.log"), true))) {
                w.println("---- " + Dates.complet(System.currentTimeMillis()) + " (" + t.getName() + ")");
                e.printStackTrace(w);
            } catch (Exception ignored) { }
            if (avant != null) avant.uncaughtException(t, e);
        });
        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            @Override public void onActivityStarted(Activity a) { if (visible++ == 0) Presence.signaler(a, 60_000L); }   // appli ouverte : visible des autres tout de suite
            @Override public void onActivityStopped(Activity a) { visible--; }
            @Override public void onActivityCreated(Activity a, Bundle b) { }
            @Override public void onActivityResumed(Activity a) { }
            @Override public void onActivityPaused(Activity a) { }
            @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
            @Override public void onActivityDestroyed(Activity a) { }
        });
        Moteur.demarrer(this);
        MajJob.planifier(this);
    }

    public static NotificationManager notifications(Context c) {
        return (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
    }

    public static void alerte(Context c, String titre, String texte) {
        Notification n = new Notification.Builder(c, CANAL_ALERTES)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle(titre)
                .setContentText(texte)
                .setStyle(new Notification.BigTextStyle().bigText(texte))
                .setAutoCancel(true)
                .build();
        try { notifications(c).notify(numeroAlerte++, n); } catch (Exception ignored) { }
    }

    public static String version(Context c) {
        try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName; } catch (Exception e) { return "?"; }
    }

    public static int code(Context c) {
        try {
            PackageInfo p = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return (int) p.getLongVersionCode();
        } catch (Exception e) { return 0; }
    }
}
