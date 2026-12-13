package com.zz.autoledger;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

/**
 * 常驻前台服务：让进程一直活着，避免被 ColorOS 冻结导致通知监听解绑。
 *
 * ColorOS 16 真机实测（OPPO / ColorOS 16 / Android 16）：
 * 使用 IMPORTANCE_LOW 时会被 OsenseKillAction 判定为 "non perceptible fgs app"
 * 并在后台清理中触发 o-kill(4008)。改用 IMPORTANCE_DEFAULT 且显式静音无震动，
 * 在同样不打扰用户的前提下提升前台服务存活等级。
 */
public final class GuardService extends Service {

    public static final String CHANNEL = "guard_active";
    public static final int ID = 1002;

    private static volatile boolean running;

    public static boolean isRunning() {
        return running;
    }

    public static void start(Context c) {
        if (c == null || running) return;
        try {
            Intent i = new Intent(c, GuardService.class);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
        } catch (Throwable t) {
            Log.i("AutoLedger", "guard: start failed " + t);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null && Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(CHANNEL, "自动记账常驻守护",
                        NotificationManager.IMPORTANCE_DEFAULT);
                ch.setDescription("保持进程存活，避免 ColorOS 等系统冻结后收不到支付通知（已静音无震动）");
                ch.setSound(null, null);
                ch.enableVibration(false);
                ch.enableLights(false);
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }

            Intent open = new Intent(this, MainActivity.class)
                    .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
            PendingIntent pi = PendingIntent.getActivity(this, 1, open, piFlags);

            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
            Notification n = b.setSmallIcon(R.drawable.ic_notify_ledger)
                    .setContentTitle("自动记账运行中")
                    .setContentText("正在监听支付通知，收到会自动记一笔")
                    .setContentIntent(pi)
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setShowWhen(false)
                    .build();

            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(ID, n);
            }
            running = true;
            Log.i("AutoLedger", "guard: foreground started");
        } catch (Throwable t) {
            running = false;
            Log.i("AutoLedger", "guard: startForeground failed " + t);
            stopSelf();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
