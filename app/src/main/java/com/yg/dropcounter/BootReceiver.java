package com.yg.dropcounter;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 开机后如果用户开着监听，就自动把服务拉起来。 */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            return;
        }
        if (AppState.monitoring(context)) {
            DetectService.start(context);
        }
    }
}
