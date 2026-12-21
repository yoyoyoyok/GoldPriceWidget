package com.goldwidget.app;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class GoldSyncJobService extends JobService {
    private static final int JOB_ID = 9004;
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();

    public static void schedule(Context ctx) {
        JobScheduler scheduler = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (scheduler == null) return;
        int minutes = Prefs.getRefreshMinutes(ctx);
        if (minutes <= 0) {
            scheduler.cancel(JOB_ID);
            return;
        }
        long intervalMs = Math.max(15, minutes) * 60L * 1000L;
        JobInfo existing = scheduler.getPendingJob(JOB_ID);
        if (existing != null && existing.getIntervalMillis() == intervalMs) {
            return;
        }
        JobInfo job = new JobInfo.Builder(JOB_ID, new ComponentName(ctx, GoldSyncJobService.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(intervalMs)
                .setPersisted(true)
                .build();
        scheduler.schedule(job);
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        if (!MarketSchedule.shouldAutoRefreshNow(getApplicationContext())) {
            jobFinished(params, false);
            return false;
        }
        EXECUTOR.execute(() -> {
            try {
                WidgetUpdater.refreshBlocking(getApplicationContext(), false);
            } finally {
                jobFinished(params, false);
            }
        });
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) { return true; }
}
