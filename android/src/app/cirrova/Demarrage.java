package app.cirrova;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Au démarrage du téléphone (ou après une mise à jour de l'appli) : reprend les envois interrompus, et signale la nouvelle version. */
public final class Demarrage extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(i.getAction())) {
            MiseAJour.nettoyer(c);
            PresenceJob.planifier(c);
            App.notifications(c).cancel(3);
            App.notifications(c).notify(4, new Notification.Builder(c, App.CANAL_ENVOIS)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("Cirrova est à jour (" + App.version(c) + ")")
                    .setContentText("Tes lecteurs et tes réglages sont gardés.")
                    .setContentIntent(PendingIntent.getActivity(c, 8, new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE))
                    .setAutoCancel(true).build());
        }
        if (!Base.get(c).tousLesEnvois().isEmpty()) EnvoiJob.planifier(c);
    }
}
