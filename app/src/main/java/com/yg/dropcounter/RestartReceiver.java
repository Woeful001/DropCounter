package com.yg.dropcounter;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 重启兜底：从最近任务划掉 App、或系统回收进程后，由闹钟把前台服务拉回来。
 * Android 12+ 默认禁止后台启动前台服务，但持有「显示悬浮窗」权限的应用属于豁免情形，
 * 所以这条路径在授予悬浮窗权限后有效；没授权时静默失败，等用户下次打开 App 恢复。
 */
public class RestartReceiver extends BroadcastReceiver {

    public static final String ACTION_RESTART = "com.yg.dropcounter.action.RESTART";
    public static final String ACTION_WATCHDOG = "com.yg.dropcounter.action.WATCHDOG";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!AppState.monitoring(context)) {
            DetectService.cancelWatchdog(context);
            return;
        }
        if (!DetectService.isRunning()) {
            if (DetectService.start(context)) {
                AppState.noteRestart(context, ACTION_WATCHDOG.equals(intent.getAction()) ? "watchdog" : "alarm");
            }
        }
        // 每次被唤醒都续订下一次巡检
        DetectService.scheduleWatchdog(context);
    }
}
