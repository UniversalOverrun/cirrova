package app.cirrova;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import java.io.IOException;

/** Passage des mises à jour automatiques, environ toutes les heures, même appli fermée : il tombe ainsi dans les plages choisies. */
public final class MajJob extends JobService {
    private static final int ID = 4243;

    public static void planifier(Context c) {
        JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (!Reglages.maj(c).actives) { js.cancel(ID); return; }
        if (js.getPendingJob(ID) != null) return;
        js.schedule(new JobInfo.Builder(ID, new ComponentName(c, MajJob.class))
                .setPeriodic(3600_000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build());
    }

    @Override public boolean onStartJob(JobParameters p) {
        new Thread(() -> {
            try { MiseAJour.automatique(this); } catch (IOException ignored) { }   // réseau : nouvel essai dans l'heure
            jobFinished(p, false);
        }, "maj").start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters p) { return false; }
}
