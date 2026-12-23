package app.cirrova;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/** Service de premier plan pendant les envois et les connexions dans le navigateur : avec sa notification, Android ne coupe pas l'appli. */
public final class TransfertService extends Service {
    static final int NOTIF = 1;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable maj = this::actualiser;

    private static volatile boolean connexion;

    /** L'utilisateur se connecte dans son navigateur : l'appli, passée derrière, doit rester active pour recevoir la réponse. */
    static void connexion(Context c, boolean enCours) {
        connexion = enCours;
        if (enCours) demarrer(c);
    }

    public static void demarrer(Context c) {
        try {
            c.startForegroundService(new Intent(c, TransfertService.class));
        } catch (Exception e) {
            // Android refuse de lancer un service depuis l'arrière-plan : une tâche planifiée prend le relais.
            EnvoiJob.planifier(c);
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        try {
            startForeground(NOTIF, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } catch (Exception e) {
            EnvoiJob.planifier(this);
            stopSelf();
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        Envois.demarrer(this);
        h.removeCallbacks(maj);
        h.postDelayed(maj, 1000);
        return START_STICKY;
    }

    private void actualiser() {
        if (!connexion && !Envois.actif() && Base.get(this).tousLesEnvois().isEmpty()) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return;
        }
        if (!Envois.actif()) Envois.demarrer(this);
        App.notifications(this).notify(NOTIF, notification());
        h.postDelayed(maj, 1000);
    }

    private Notification notification() {
        int n = Base.get(this).tousLesEnvois().size();
        Envois.Etat e = Envois.enCours;
        Notification.Builder b = new Notification.Builder(this, App.CANAL_ENVOIS)
                .setSmallIcon(android.R.drawable.stat_sys_upload)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, EtatActivity.class), PendingIntent.FLAG_IMMUTABLE));
        if (e != null) {
            int pct = e.total > 0 ? (int) (e.fait * 100 / e.total) : 0;
            b.setContentTitle("Envoi de « " + Chemins.nom(e.chemin) + " »")
             .setContentText(pct + " % · " + Chemins.taille((long) e.vitesse()) + "/s" + (n > 1 ? " · " + (n - 1) + " autre(s) en attente" : ""))
             .setProgress(100, pct, e.total <= 0);
        } else if (n == 0) {
            b.setContentTitle(connexion ? "Connexion à ton compte" : "Envoi vers le cloud")
             .setContentText(connexion ? "Accepte dans le navigateur, puis reviens dans Cirrova." : "Presque terminé");
        } else {
            String raison = Envois.attenteReseau;
            b.setContentTitle(n + " fichier(s) à envoyer vers le cloud")
             .setContentText(raison != null ? raison : "Nouvel essai bientôt");
        }
        return b.build();
    }

    @Override public void onDestroy() { h.removeCallbacks(maj); super.onDestroy(); }
    @Override public IBinder onBind(Intent intent) { return null; }
}
