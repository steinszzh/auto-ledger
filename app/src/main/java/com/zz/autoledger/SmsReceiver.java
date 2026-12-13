package com.zz.autoledger;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.provider.Telephony;
import android.telephony.SmsMessage;

import com.zz.autoledger.core.AmountParser;
import com.zz.autoledger.core.LedgerEntry;
import com.zz.autoledger.data.LedgerDb;

import java.util.Locale;

/** 银行消费短信：只在本地做文本匹配，不保存短信原文。 */
public final class SmsReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context ctx, Intent intent) {
        try {
            handle(ctx, intent);
        } catch (Throwable t) {
            Stats.seen(ctx, "sms", "异常:" + t.getClass().getSimpleName(), false);
        }
    }

    private void handle(Context ctx, Intent intent) {
        if (intent == null || !Telephony.Sms.Intents.SMS_RECEIVED_ACTION.equals(intent.getAction())) {
            return;
        }
        SmsMessage[] msgs = Telephony.Sms.Intents.getMessagesFromIntent(intent);
        if (msgs == null || msgs.length == 0) return;

        StringBuilder body = new StringBuilder();
        String from = "";
        for (SmsMessage m : msgs) {
            if (m == null) continue;
            String s = m.getMessageBody();
            if (s != null) body.append(s);
            if (from.isEmpty()) {
                String a = m.getOriginatingAddress();
                if (a != null) from = a;
            }
        }
        String raw = body.toString();
        if (raw.isEmpty()) return;

        AmountParser.Result r = AmountParser.parseSms(from, raw);
        String verdict = r.matched
                ? "OK ¥" + String.format(Locale.CHINA, "%.2f", r.amountFen / 100.0) + " " + r.category
                : "SKIP " + r.reason;
        Stats.seen(ctx, "银行短信", verdict, r.matched);
        CaptureLog.append(ctx, "sms:" + from, verdict, raw);
        if (!r.matched) return;

        LedgerEntry e = new LedgerEntry();
        e.ts = System.currentTimeMillis();
        e.source = "银行短信";
        e.pkg = from;
        e.merchant = r.merchant;
        e.amountFen = r.amountFen;
        e.category = r.category;
        e.note = "自动识别";
        if (LedgerDb.get(ctx).insertIfNew(e)) {
            Intent i = new Intent(MainActivity.ACTION_REFRESH).setPackage(ctx.getPackageName());
            ctx.sendBroadcast(i);
        }
    }
}
