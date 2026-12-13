package com.zz.autoledger;

import android.content.ComponentName;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import com.zz.autoledger.core.AmountParser;
import com.zz.autoledger.core.LedgerEntry;
import com.zz.autoledger.core.NotificationText;
import com.zz.autoledger.core.SourceRule;
import com.zz.autoledger.data.LedgerDb;

import java.util.Locale;

/**
 * 系统绑定的通知监听。
 *
 * 两条通路：
 * 1) 白名单渠道（微信/支付宝/美团/点评/抖音/抖省省/去哪儿/云闪付）—— 走各自规则；
 * 2) 兜底：任意非系统应用只要是「支付已完成 + 金额」也记一笔。
 */
public final class LedgerNotificationService extends NotificationListenerService {

    private static final long REBIND_DELAY_MS = 3000L;
    private static final long REPLAY_WINDOW_MS = 5 * 60 * 1000L;
    /** 自测通知通道与 ID，仅该通道允许进入自身解析，避免常驻保活/断连提醒通知污染统计。 */
    public static final String CHANNEL_SELFTEST = "selftest";
    public static final int NOTIFY_ID_SELFTEST = 1001;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private static volatile boolean bound;

    public static boolean isBound() {
        return bound;
    }

    private static void log(String m) {
        Log.i("AutoLedger", "svc " + m + " bound=" + bound);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        bound = false;
        log("onCreate");
    }

    @Override
    public void onDestroy() {
        bound = false;
        handler.removeCallbacksAndMessages(null);
        log("onDestroy");
        super.onDestroy();
    }

    @Override
    public void onListenerConnected() {
        bound = true;
        log("onListenerConnected");
        Stats.listenerConnected(this);
        ListenerAlert.clear(this);
        KeepAlive.schedule(this);
        GuardService.start(this);
        broadcastRefresh();
    }

    @Override
    public void onListenerDisconnected() {
        bound = false;
        log("onListenerDisconnected");
        Stats.listenerDisconnected(this);
        broadcastRefresh();
        handler.postDelayed(() -> {
            try {
                requestRebind(new ComponentName(LedgerNotificationService.this,
                        LedgerNotificationService.class));
            } catch (Throwable ignored) {
            }
        }, REBIND_DELAY_MS);
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        Stats.callback(this);
        try {
            handle(sbn);
        } catch (Throwable t) {
            Stats.seen(this, "service", "异常:" + t.getClass().getSimpleName(), false);
        }
    }

    private void handle(StatusBarNotification sbn) {
        if (sbn == null || sbn.getNotification() == null) return;
        String pkg = sbn.getPackageName();

        // 过滤本应用自己的「后台常驻」和「监听断开提醒」通知，只放行「监听自测」通知
        if (getPackageName().equals(pkg)) {
            String ch = sbn.getNotification().getChannelId();
            if (!CHANNEL_SELFTEST.equals(ch) && sbn.getId() != NOTIFY_ID_SELFTEST) {
                return;
            }
        }

        long posted = sbn.getPostTime();
        if (posted > 0 && System.currentTimeMillis() - posted > REPLAY_WINDOW_MS) {
            return; // 旧通知重放，跳过
        }

        String title = NotificationText.titleOf(sbn.getNotification().extras);
        String joined = NotificationText.of(sbn.getNotification().extras);
        SourceRule rule = SourceRule.match(pkg);

        if (rule != null) {
            // 微信私聊/群聊/普通公众号推送直接跳过，既防聊天误记，也不把私聊写进样本文件
            if ("com.tencent.mm".equalsIgnoreCase(pkg)
                    && !AmountParser.isWeChatPaymentCandidate(title, joined)) {
                return;
            }
            AmountParser.Result r = AmountParser.parseNotification(rule, joined);
            if (!r.matched && AmountParser.isPaymentDoneWithoutAmount(joined)) {
                String verdict = "PENDING 金额待补";
                Stats.seen(this, rule.label, verdict, false);
                CaptureLog.append(this, pkg, verdict, joined);
                SniffLog.append(this, pkg, verdict, joined);
                savePending(sbn, rule, pkg, joined);
                return;
            }
            String verdict = r.matched ? ok(r) : "SKIP " + r.reason;
            Stats.seen(this, rule.label, verdict, r.matched);
            CaptureLog.append(this, pkg, verdict, joined);
            SniffLog.append(this, pkg, verdict, joined);
            if (r.matched) save(sbn, rule.label, pkg, r, r.merchant);
            return;
        }

        // 非白名单：先过滤系统噪音，再走兜底识别
        if (SourceRule.isSystemNoise(pkg)) {
            SniffLog.append(this, pkg, "noise", joined);
            return;
        }
        AmountParser.Result r = AmountParser.parseAny(joined);
        String verdict = r.matched ? "OK(兜底) " + ok(r) : "SKIP " + r.reason;
        SniffLog.append(this, pkg, verdict, joined);
        Stats.sniffed(this, pkg, verdict, r.matched);
        // 优先保留解析出的商户名，为空时由 save() 兜底为 shortPkg(pkg)
        if (r.matched) save(sbn, "其他应用·" + shortPkg(pkg), pkg, r, r.merchant);
    }

    private void save(StatusBarNotification sbn, String source, String pkg,
                      AmountParser.Result r, String merchant) {
        LedgerEntry e = new LedgerEntry();
        e.ts = sbn.getPostTime() > 0 ? sbn.getPostTime() : System.currentTimeMillis();
        e.source = source;
        e.pkg = pkg;
        e.merchant = (merchant == null || merchant.isEmpty()) ? shortPkg(pkg) : merchant;
        e.amountFen = r.amountFen;
        e.category = r.category;
        e.note = getPackageName().equals(pkg) ? "自测记录" : "自动识别";
        if (LedgerDb.get(this).insertIfNew(e)) broadcastRefresh();
    }

    /** 只认得出「花了钱」、认不出「花了多少」：金额先记 0，等用户补或后续通知自动合并。 */
    private void savePending(StatusBarNotification sbn, SourceRule rule, String pkg, String joined) {
        LedgerEntry e = new LedgerEntry();
        e.ts = sbn.getPostTime() > 0 ? sbn.getPostTime() : System.currentTimeMillis();
        e.source = rule.label;
        e.pkg = pkg;
        String m = AmountParser.merchantOfPaymentNotice(joined);
        e.merchant = m.isEmpty() ? rule.label : m;
        e.amountFen = 0;
        e.category = AmountParser.classify(joined, rule.defaultCategory);
        e.note = "金额待补";
        if (LedgerDb.get(this).insertIfNew(e)) broadcastRefresh();
    }

    private static String ok(AmountParser.Result r) {
        return "¥" + String.format(Locale.CHINA, "%.2f", r.amountFen / 100.0) + " " + r.category;
    }

    private static String shortPkg(String pkg) {
        if (pkg == null) return "未知";
        int i = pkg.lastIndexOf('.');
        return i >= 0 && i < pkg.length() - 1 ? pkg.substring(i + 1) : pkg;
    }

    private void broadcastRefresh() {
        Intent i = new Intent(MainActivity.ACTION_REFRESH).setPackage(getPackageName());
        sendBroadcast(i);
    }
}
