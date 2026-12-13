package com.zz.autoledger;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 捕获状态统计：让「到底收没收到通知」在界面上可见。
 * 全部改用异步 apply() 避免阻塞主线程，并对高频通知回调做 60 秒内存节流。
 */
public final class Stats {

    private static final String FILE = "ledger_stats";
    private static final long CALLBACK_THROTTLE_MS = 60_000L;
    private static volatile long lastCallbackSaved;

    private Stats() {}

    public static final class Snapshot {
        public long connectedAt;
        public int seen;
        public int matched;
        public int skipped;
        public int sniffed;
        public int disconnects;
        public long lastTime;
        public long lastDisconnect;
        public long lastHeartbeat;
        public long lastAlive;
        public long lastRebind;
        public String lastSource = "";
        public String lastVerdict = "";
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static void heartbeat(Context c) {
        sp(c).edit().putLong("last_heartbeat", System.currentTimeMillis()).apply();
    }

    public static void listenerConnected(Context c) {
        long now = System.currentTimeMillis();
        lastCallbackSaved = now;
        sp(c).edit()
                .putLong("connected_at", now)
                .putLong("last_alive", now)
                .apply();
    }

    /** 收到通知回调说明监听链路活跃；60 秒内最多落盘一次，避免聊天/音乐通知刷屏写磁盘。 */
    public static void callback(Context c) {
        long now = System.currentTimeMillis();
        if (now - lastCallbackSaved < CALLBACK_THROTTLE_MS) return;
        lastCallbackSaved = now;
        sp(c).edit().putLong("last_alive", now).apply();
    }

    public static void rebound(Context c) {
        sp(c).edit().putLong("last_rebind", System.currentTimeMillis()).apply();
    }

    public static synchronized void listenerDisconnected(Context c) {
        SharedPreferences p = sp(c);
        p.edit()
                .putInt("disconnects", p.getInt("disconnects", 0) + 1)
                .putLong("last_disconnect", System.currentTimeMillis())
                .apply();
    }

    public static synchronized void seen(Context c, String source, String verdict, boolean matched) {
        SharedPreferences p = sp(c);
        SharedPreferences.Editor e = p.edit();
        e.putInt("seen", p.getInt("seen", 0) + 1);
        if (matched) {
            e.putInt("matched", p.getInt("matched", 0) + 1);
        } else {
            e.putInt("skipped", p.getInt("skipped", 0) + 1);
        }
        boolean blank = verdict != null && verdict.contains("空内容");
        if (!blank) {
            e.putLong("last_time", System.currentTimeMillis());
            e.putString("last_source", source == null ? "" : source);
            e.putString("last_verdict", verdict == null ? "" : verdict);
        }
        e.apply();
    }

    public static synchronized void sniffed(Context c, String pkg, String verdict, boolean matched) {
        SharedPreferences p = sp(c);
        SharedPreferences.Editor e = p.edit();
        e.putInt("sniffed", p.getInt("sniffed", 0) + 1);
        if (matched) {
            e.putInt("seen", p.getInt("seen", 0) + 1);
            e.putInt("matched", p.getInt("matched", 0) + 1);
            e.putLong("last_time", System.currentTimeMillis());
            e.putString("last_source", pkg == null ? "" : pkg);
            e.putString("last_verdict", verdict == null ? "" : verdict);
        }
        e.apply();
    }

    public static Snapshot read(Context c) {
        SharedPreferences p = sp(c);
        Snapshot s = new Snapshot();
        s.connectedAt = p.getLong("connected_at", 0L);
        s.seen = p.getInt("seen", 0);
        s.matched = p.getInt("matched", 0);
        s.skipped = p.getInt("skipped", 0);
        s.sniffed = p.getInt("sniffed", 0);
        s.disconnects = p.getInt("disconnects", 0);
        s.lastTime = p.getLong("last_time", 0L);
        s.lastDisconnect = p.getLong("last_disconnect", 0L);
        s.lastHeartbeat = p.getLong("last_heartbeat", 0L);
        s.lastAlive = p.getLong("last_alive", 0L);
        s.lastRebind = p.getLong("last_rebind", 0L);
        s.lastSource = p.getString("last_source", "");
        s.lastVerdict = p.getString("last_verdict", "");
        return s;
    }
}
