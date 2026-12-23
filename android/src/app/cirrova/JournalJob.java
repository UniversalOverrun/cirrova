package app.cirrova;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;

/**
 * Envoie l'historique après une action qui n'envoie pas de fichier : suppression, dossier créé, renommage, copie.
 * L'appli le fait elle-même 3 secondes après la dernière action (un seul envoi pour tout un lot). Android prend le relais si
 * elle a été mise en pause ou arrêtée avant, et recommence plus tard en cas de coupure.
 */
public final class JournalJob extends JobService {
    private static final int ID = 4244;
    private static final long CALME = 3_000L, RELAIS = 10_000L;
    private static boolean relaisPrevu;

    public static synchronized void bientot(Context c) {
        final Context app = c.getApplicationContext();
        if (!relaisPrevu) {
            relaisPrevu = true;
            ((JobScheduler) app.getSystemService(Context.JOB_SCHEDULER_SERVICE)).schedule(
                    new JobInfo.Builder(ID, new ComponentName(app, JournalJob.class))
                            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                            .setMinimumLatency(RELAIS)
                            .setPersisted(true)
                            .build());
        }
        Moteur.apresCalme(() -> { finRelais(); Journal.publierEnAttente(app); }, CALME);
    }

    /** Une action notée à partir de maintenant doit prévoir un nouveau relais. */
    private static synchronized void finRelais() { relaisPrevu = false; }

    @Override public boolean onStartJob(JobParameters p) {
        finRelais();
        if (!Journal.enAttente(this)) return false;
        new Thread(() -> jobFinished(p, !Journal.publierEnAttente(getApplicationContext())), "job-journal").start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters p) { return Journal.enAttente(this); }
}
