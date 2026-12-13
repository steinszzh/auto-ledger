package com.zz.autoledger.core;

import android.app.AppOpsManager;
import android.content.Context;
import android.os.Build;

import java.util.ArrayList;
import java.util.List;

/**
 * 渠道体检：检查各渠道 App 是否已安装，以及在系统允许时检查其通知开关。
 *
 * 说明：
 * 1) Android 11+ 需要在 AndroidManifest.xml 声明 <queries> 才能查到第三方 App；
 * 2) Android 10+ 跨应用调用 AppOpsManager 通常会因权限受限抛出 SecurityException，
 *    此时明确返回 Status.UNKNOWN（不再伪装成 ENABLED 给出「全部正常」的假绿提示），
 *    并把已安装渠道列表交给界面做一键跳转自查。
 */
public final class ChannelHealth {

    private ChannelHealth() {}

    public enum Status {
        ENABLED,
        DISABLED,
        UNKNOWN
    }

    public static final class Item {
        public final String label;
        public final String pkg;
        public final Status status;

        Item(String label, String pkg, Status status) {
            this.label = label;
            this.pkg = pkg;
            this.status = status;
        }
    }

    /** 逐渠道检查，返回所有已安装的渠道（使用精确大小写包名）。 */
    public static List<Item> check(Context c) {
        List<Item> out = new ArrayList<>();
        for (SourceRule r : SourceRule.RULES) {
            if ("监听自测".equals(r.label)) continue;
            for (String pkg : r.exactPkgs) {
                if (!isInstalled(c, pkg)) continue;
                out.add(new Item(r.label, pkg, checkStatus(c, pkg)));
                break; // 同一渠道保留主安装包的入口即可
            }
        }
        return out;
    }

    public static boolean isInstalled(Context c, String pkg) {
        try {
            c.getPackageManager().getApplicationInfo(pkg, 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 查第三方 App 通知开关；系统不允许跨应用查询时返回 UNKNOWN。 */
    public static Status checkStatus(Context c, String pkg) {
        try {
            AppOpsManager aom = (AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
            if (aom == null) return Status.UNKNOWN;
            int uid = c.getPackageManager().getApplicationInfo(pkg, 0).uid;
            int mode = Build.VERSION.SDK_INT >= 29
                    ? aom.unsafeCheckOpNoThrow("android:post_notification", uid, pkg)
                    : aom.checkOpNoThrow("android:post_notification", uid, pkg);
            if (mode == AppOpsManager.MODE_ALLOWED || mode == AppOpsManager.MODE_DEFAULT) {
                return Status.ENABLED;
            }
            if (mode == AppOpsManager.MODE_IGNORED || mode == AppOpsManager.MODE_ERRORED) {
                return Status.DISABLED;
            }
            return Status.UNKNOWN;
        } catch (Throwable t) {
            return Status.UNKNOWN;
        }
    }
}
