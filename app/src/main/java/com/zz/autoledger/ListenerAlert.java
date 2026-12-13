package com.zz.autoledger;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

/**
 * 「监听断开了」的主动提醒。
 *
 * 关键修复（0.4.3）：监听恢复调用 clear() 时同步重置 last_alert 节流时间戳，
 * 否则用户恢复后 4~12 小时内若再次被 ColorOS o-kill(4008) 杀掉，提醒会被旧时间戳吞掉。
 */
public final class ListenerAlert {

    public static final String CHANNEL = "listener_down";
    public static final int NOTIFY_ID = 2001;
    private static final String PREFS = "ledger_rebind";
    private static final String KEY_LAST_ALERT = "last_alert";
    /** 连续未恢复时最多 4 小时提醒一次；恢复后清零，下次新断连立即提醒。 */
    private static final long ALERT_INTERVAL_MS = 4 * 60 * 60 * 1000L;

    private ListenerAlert() {}

    public static void warnIfDown(Context c) {
        if (c == null) return;
        long now = System.currentTimeMillis();
        SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        long last = sp.getLong(KEY_LAST_ALERT, 0L);
        if (last > 0 && now - last < ALERT_INTERVAL_MS) return;
        sp.edit().putLong(KEY_LAST_ALERT, now).apply();

        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(CHANNEL, "监听断开提醒",
                        NotificationManager.IMPORTANCE_HIGH);
                ch.setDescription("系统把通知监听解绑时提醒你恢复，否则这期间的消费记不上");
                nm.createNotificationChannel(ch);
            }

            Intent open = new Intent(c, MainActivity.class)
                    .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    .putExtra(MainActivity.EXTRA_NEED_RECONNECT, true);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
            PendingIntent pi = PendingIntent.getActivity(c, 0, open, flags);

            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(c, CHANNEL) : new Notification.Builder(c);
            String text = "系统把监听解绑了，这期间的消费一条都记不上。点这里打开应用，"
                    + "把「通知使用权」关掉再打开即可恢复。";
            Notification n = b.setSmallIcon(R.drawable.ic_notify_ledger)
                    .setContentTitle("自动记账已停止接收通知")
                    .setContentText(text)
                    .setStyle(new Notification.BigTextStyle().bigText(text))
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .setOnlyAlertOnce(true)
                    .build();
            nm.notify(NOTIFY_ID, n);
        } catch (Throwable ignored) {
        }
    }

    /** 已经恢复：撤掉提醒并重置节流计时器。 */
    public static void clear(Context c) {
        if (c == null) return;
        try {
            c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().remove(KEY_LAST_ALERT).apply();
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTIFY_ID);
        } catch (Throwable ignored) {
        }
    }
}
