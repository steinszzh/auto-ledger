package com.zz.autoledger;

import android.content.Context;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 全量通知嗅探：把**任意应用**的通知记录一行（包名 + 判定 + 文案），
 * 只在「采集通知样本」开关打开时写，文件在应用私有目录，不联网。
 *
 * 用途：确认某个 App 到底有没有发通知、从哪个包名发、文案长什么样 ——
 * 0.2.0 那次就是靠它才看清「美团一条通知都没产生」。
 */
public final class SniffLog {

    private SniffLog() {}

    private static final String NAME = "sniff_all.txt";
    /** 超过这个大小就滚动成 .1，避免无限增长。 */
    private static final long MAX_BYTES = 400_000L;

    public static void append(Context c, String pkg, String verdict, String raw) {
        if (!Prefs.captureEnabled(c)) return;
        File f = file(c);
        if (f == null) return;
        rotate(f);
        String stamp = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(new Date());
        String line = stamp + " | " + pkg + " | " + verdict + " | "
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

    private static void rotate(File f) {
        try {
            if (!f.exists() || f.length() < MAX_BYTES) return;
            File old = new File(f.getParentFile(), NAME + ".1");
            if (old.exists()) {
                // 直接覆盖旧的备份；删不掉就放弃滚动，宁可继续写
                try (FileWriter w = new FileWriter(old, false)) {
                    w.write("");
                }
            }
            java.nio.file.Files.move(f.toPath(), old.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (Throwable ignored) {
        }
    }
}
