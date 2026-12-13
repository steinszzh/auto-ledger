package com.zz.autoledger;

import android.content.Context;
import android.content.SharedPreferences;

public final class Prefs {
    private static final String FILE = "ledger_prefs";
    private static final String KEY_CAPTURE = "capture_enabled";

    private Prefs() {}

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static boolean captureEnabled(Context c) {
        return sp(c).getBoolean(KEY_CAPTURE, false);
    }

    public static void setCaptureEnabled(Context c, boolean on) {
        sp(c).edit().putBoolean(KEY_CAPTURE, on).apply();
    }
}
