package com.yg.dropcounter;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import org.json.JSONObject;

/** 处理确认通知上的「是，+1」/「不是」按钮，以及悬浮窗卡片的确认结果。 */
public class ConfirmReceiver extends BroadcastReceiver {

    public static final String ACTION_CONFIRM = "com.yg.dropcounter.action.CONFIRM";
    public static final String ACTION_REJECT = "com.yg.dropcounter.action.REJECT";
    public static final String EXTRA_ID = "id";

    /** 确认/否定一条待确认事件：两处入口（通知按钮、悬浮窗）共用。 */
    public static void resolve(Context context, String id, boolean confirmed) {
        if (id == null) return;
        JSONObject ev = AppState.takePending(context, id);
        if (ev != null && confirmed) {
            AppState.bumpCount(context, ev);
        }
        Notif.cancelAlert(context, id);
        Notif.updateOngoing(context);
        UiBridge.fireCount(AppState.count(context));
        UiBridge.firePending(AppState.pendingCount(context));
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String id = intent.getStringExtra(EXTRA_ID);
        if (id == null) return;
        resolve(context, id, ACTION_CONFIRM.equals(intent.getAction()));
    }
}
