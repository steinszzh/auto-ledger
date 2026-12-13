package com.zz.autoledger;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 定时自检 + 开机自启。
 * 每 15 分钟醒一次，写存活时间戳；监听被解绑时做限流重绑并提醒用户恢复。
 */
public final class HeartbeatReceiver extends BroadcastReceiver {

    public static final String ACTION = "com.zz.autoledger.HEARTBEAT";
    private static final long REBIND_COOLDOWN_MS = 30 * 60 * 1000L;

    @Override
    public void onReceive(Context c, Intent i) {
        if (i == null) return;
        String action = i.getAction();
        if (!ACTION.equals(action)
                && !Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            return;
        }
        runCheck(c);
        KeepAlive.scheduleNextPeriod(c);
    }

    /** 供 BroadcastReceiver 与 KeepAliveJobService 共用的自检逻辑。 */
    public static void runCheck(Context c) {
        Stats.heartbeat(c);
        try {
            long now = System.currentTimeMillis();
            Stats.Snapshot s = Stats.read(c);
            boolean cooled = s.lastRebind <= 0 || now - s.lastRebind > REBIND_COOLDOWN_MS;
            if (!LedgerNotificationService.isBound()) {
                if (cooled) {
                    Stats.rebound(c);
                    ListenerRebind.request();
                }
                ListenerAlert.warnIfDown(c);
            } else {
                ListenerAlert.clear(c);
            }
        } catch (Throwable ignored) {
        }
        GuardService.start(c);
    }
}
