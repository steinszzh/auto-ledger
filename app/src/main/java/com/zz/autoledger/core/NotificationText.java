package com.zz.autoledger.core;

import android.app.Notification;
import android.os.Bundle;

/** 完整提取通知文本（含标题单独读取，供微信私聊过滤使用）。 */
public final class NotificationText {

    private NotificationText() {}

    public static String titleOf(Bundle ex) {
        if (ex == null) return "";
        CharSequence t = ex.getCharSequence(Notification.EXTRA_TITLE);
        return t == null ? "" : t.toString().trim();
    }

    public static String of(Bundle ex) {
        if (ex == null) return "";
        StringBuilder sb = new StringBuilder();
        append(sb, ex.getCharSequence(Notification.EXTRA_TITLE));
        append(sb, ex.getCharSequence(Notification.EXTRA_TEXT));
        append(sb, ex.getCharSequence(Notification.EXTRA_BIG_TEXT));
        append(sb, ex.getCharSequence(Notification.EXTRA_SUB_TEXT));
        append(sb, ex.getCharSequence(Notification.EXTRA_INFO_TEXT));
        append(sb, ex.getCharSequence(Notification.EXTRA_SUMMARY_TEXT));
        CharSequence[] lines = ex.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
        if (lines != null) {
            for (CharSequence line : lines) append(sb, line);
        }
        return sb.toString().trim();
    }

    private static void append(StringBuilder sb, CharSequence c) {
        if (c == null) return;
        String s = c.toString().trim();
        if (s.isEmpty()) return;
        if (sb.indexOf(s) >= 0) return;
        sb.append(' ').append(s);
    }
}
