package app.cirrova;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;

/** Relais quand le service ne peut pas démarrer (appli en arrière-plan, redémarrage du téléphone). */
public final class EnvoiJob extends JobService {
    private static final int ID = 4242;

    public static void planifier(Context c) {
        JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js.getPendingJob(ID) != null) return;
        js.schedule(new JobInfo.Builder(ID, new ComponentName(c, EnvoiJob.class))
                .setRequiredNetworkType(Reglages.wifiSeulement(c) ? JobInfo.NETWORK_TYPE_UNMETERED : JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build());
    }

    @Override public boolean onStartJob(JobParameters p) {
        if (Base.get(this).tousLesEnvois().isEmpty()) return false;
        Envois.demarrer(this);
        new Thread(() -> {
            long fin = System.currentTimeMillis() + 9 * 60_000L;
            while (Envois.actif() && System.currentTimeMillis() < fin) {
                try { Thread.sleep(2000); } catch (InterruptedException e) { return; }
            }
            jobFinished(p, !Base.get(this).tousLesEnvois().isEmpty());
        }, "job-envois").start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters p) { return !Base.get(this).tousLesEnvois().isEmpty(); }
}
