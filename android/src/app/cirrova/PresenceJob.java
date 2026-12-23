package app.cirrova;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;

/** Après une mise à jour de l'appli : signale la nouvelle version aux autres appareils dès qu'il y a du réseau, même appli fermée. */
public final class PresenceJob extends JobService {
    private static final int ID = 4245;

    public static void planifier(Context c) {
        ((JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE)).schedule(
                new JobInfo.Builder(ID, new ComponentName(c, PresenceJob.class))
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                        .setPersisted(true)
                        .build());
    }

    @Override public boolean onStartJob(JobParameters p) {
        new Thread(() -> jobFinished(p, !Presence.publierTous(getApplicationContext())), "job-presence").start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters p) { return true; }
}
