package com.zz.autoledger;

import android.content.Context;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 可选的本地样本采集：默认关闭。打开后把白名单通知的原文写到应用私有外部目录，
 * 仅用于对照真实样本调正则。文件只在本机，不联网、不上传。
 */
public final class CaptureLog {

    private CaptureLog() {}

    private static final String NAME = "capture_samples.txt";

    public static void append(Context c, String tag, String verdict, String raw) {
        if (!Prefs.captureEnabled(c)) return;
        File f = file(c);
        if (f == null) return;
        String stamp = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(new Date());
        String line = stamp + " | " + tag + " | " + verdict + " | "
                + (raw == null ? "" : raw.replace('\n', ' ').replace('\r', ' ')) + "\n";
        try (FileWriter w = new FileWriter(f, true)) {
            w.write(line);
        } catch (IOException ignored) {
        }
    }

    public static File file(Context c) {
        File dir = c.getExternalFilesDir(null);
        return dir == null ? null : new File(dir, NAME);
    }
}
