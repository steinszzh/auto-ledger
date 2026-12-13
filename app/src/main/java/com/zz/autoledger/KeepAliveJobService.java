package com.zz.autoledger;

import android.app.job.JobParameters;
import android.app.job.JobService;

/**
 * JobScheduler 持久化心跳通道：作为 AlarmManager 之外的第二道自检。
 * 醒来后检查通知监听是否存活；若被 ColorOS 解绑则尝试重绑并第一时间发出恢复提醒。
 */
public final class KeepAliveJobService extends JobService {

    @Override
    public boolean onStartJob(JobParameters params) {
        HeartbeatReceiver.runCheck(this);
        KeepAlive.scheduleNextPeriod(this);
        jobFinished(params, false);
        return false;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return false;
    }
}
