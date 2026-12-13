package com.zz.autoledger;

import android.content.ComponentName;
import android.service.notification.NotificationListenerService;
import android.util.Log;

/**
 * 通知监听的重绑（仅保留官方接口）。
 *
 * 排查记录（OPPO / ColorOS / Android 16 真机）：
 * <ul>
 *   <li>系统把监听解绑后，dumpsys 里 ServiceRecord 的 app=null，
 *       `requestRebind()` 变成**空操作** —— 日志里连一次 bind 尝试都没有；</li>
 *   <li>把服务组件 disable 再 enable 也**救不回来**：系统只在组件变的瞬间
 *       重新 enabling 一遍，但并不会 bind（实测 30 秒内仍 app=null），
 *       反而把 ServiceRecord 清掉了；</li>
 *   <li>唯一有效的是**用户手动重新勾选**通知使用权，而且 App 进程必须是活跃的
 *       （实测：App 完全冷掉时系统直接 "Unable to bind"，先打开过 App 再勾选就能连上）。</li>
 * </ul>
 * 所以这里不做任何"暴力"手段，只提供官方重绑 + 统一日志，
 * 真正的恢复交给界面按钮（跳系统设置页）和 {@link ListenerAlert} 的提醒。
 */
public final class ListenerRebind {

    private static final String PKG = "com.zz.autoledger";
    private static final String CLS = "com.zz.autoledger.LedgerNotificationService";

    private ListenerRebind() {}

    public static ComponentName component() {
        return new ComponentName(PKG, CLS);
    }

    /** 官方接口。解绑状态下大概率无效，但代价为零，先试它。 */
    public static void request() {
        try {
            NotificationListenerService.requestRebind(component());
            Log.i("AutoLedger", "rebind: requestRebind");
        } catch (Throwable t) {
            Log.i("AutoLedger", "rebind: requestRebind failed " + t);
        }
    }
}
