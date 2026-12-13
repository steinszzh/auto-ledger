package com.zz.autoledger;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

/**
 * 双通道保活心跳调度器：
 * 1) AlarmManager.setAndAllowWhileIdle(ELAPSED_REALTIME_WAKEUP)：灭屏/Doze 下也能唤醒自检；
 * 2) JobScheduler 持久化周期任务（15 分钟，setPersisted=true）：重启后系统自动恢复，作为第二道兜底。
 */
public final class KeepAlive {

    private static final long PERIOD_MS = 15 * 60 * 1000L;
    private static final long FIRST_DELAY_MS = 60 * 1000L;
    private static final int REQ = 1001;
    public static final int JOB_ID = 3001;

    private KeepAlive() {}

    /** 首次启动/恢复时排在 1 分钟后；周期触发后排在 15 分钟后。 */
    public static void schedule(Context c) {
        scheduleNext(c, FIRST_DELAY_MS);
        scheduleJob(c);
    }

    public static void scheduleNextPeriod(Context c) {
        scheduleNext(c, PERIOD_MS);
        scheduleJob(c);
    }

    private static void scheduleNext(Context c, long delayMs) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            PendingIntent pi = pending(c);
            long triggerAt = SystemClock.elapsedRealtime() + delayMs;
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi);
        } catch (Throwable ignored) {
        }
    }

    private static void scheduleJob(Context c) {
        try {
            JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null) return;
            if (js.getPendingJob(JOB_ID) != null) return;
            JobInfo job = new JobInfo.Builder(JOB_ID,
                    new ComponentName(c, KeepAliveJobService.class))
                    .setPeriodic(PERIOD_MS)
                    .setPersisted(true)
                    .build();
            js.schedule(job);
        } catch (Throwable ignored) {
        }
    }

    private static PendingIntent pending(Context c) {
        Intent i = new Intent(c, HeartbeatReceiver.class).setAction(HeartbeatReceiver.ACTION);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(c, REQ, i, flags);
    }
}
