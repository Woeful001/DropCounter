package com.yg.dropcounter;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/**
 * 通知相关：一条常驻的"监听中"通知 + 确认模式下的确认通知（带 是/不是 按钮）。
 */
public final class Notif {

    public static final String CH_ONGOING = "monitor";
    public static final String CH_ONGOING_HIDDEN = "monitor_hidden";
    public static final String CH_ALERT = "drop_alert";
    public static final int ID_ONGOING = 1001;

    private Notif() {
    }

    public static void ensureChannels(Context c) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = nm(c);
        if (nm == null) return;

        NotificationChannel ongoing = new NotificationChannel(
                CH_ONGOING, "后台监听（状态通知）", NotificationManager.IMPORTANCE_MIN);
        ongoing.setDescription("常驻通知，显示当前计数与监听状态；可在 App 设置里隐藏");
        ongoing.setShowBadge(false);

        // IMPORTANCE_NONE：通知不进通知栏，但服务依旧是前台服务（系统任务管理器里仍可见）
        NotificationChannel hidden = new NotificationChannel(
                CH_ONGOING_HIDDEN, "后台监听（已隐藏）", NotificationManager.IMPORTANCE_NONE);
        hidden.setDescription("用户选择了隐藏常驻通知，此通道不显示任何通知");
        hidden.setShowBadge(false);

        NotificationChannel alert = new NotificationChannel(
                CH_ALERT, "摔落确认", NotificationManager.IMPORTANCE_HIGH);
        alert.setDescription("检测到摔落时提醒你确认");
        alert.setShowBadge(true);
        alert.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);

        nm.createNotificationChannel(ongoing);
        nm.createNotificationChannel(hidden);
        nm.createNotificationChannel(alert);
    }

    private static NotificationManager nm(Context c) {
        return (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
    }

    private static Notification.Builder builder(Context c, String channel) {
        if (Build.VERSION.SDK_INT >= 26) return new Notification.Builder(c, channel);
        return new Notification.Builder(c);
    }

    private static PendingIntent openApp(Context c) {
        Intent i = new Intent(c, MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(c, 0, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static String subtitle(Context c) {
        int mode = AppState.mode(c);
        String m = mode == AppState.MODE_CONFIRM ? "确认模式" : "静默模式";
        int pend = AppState.pendingCount(c);
        if (pend > 0) m += " · 待确认 " + pend + " 次";
        return m + " · 监听中";
    }

    public static Notification ongoing(Context c) {
        String channel = AppState.showOngoing(c) ? CH_ONGOING : CH_ONGOING_HIDDEN;
        Notification.Builder b = builder(c, channel);
        if (!AppState.showOngoing(c)) {
            // 隐藏通道：内容尽量短、静默、锁屏不显示，减少部分 ROM 强制展示时的存在感
            b.setSmallIcon(R.drawable.ic_stat_drop)
                    .setContentTitle("摔机计数器运行中")
                    .setContentText("后台监听")
                    .setContentIntent(openApp(c))
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setShowWhen(false)
                    .setPriority(Notification.PRIORITY_MIN)
                    .setVisibility(Notification.VISIBILITY_SECRET);
            return b.build();
        }
        b.setSmallIcon(R.drawable.ic_stat_drop)
                .setContentTitle("摔机计数：" + AppState.count(c) + " 次")
                .setContentText(subtitle(c))
                .setContentIntent(openApp(c))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setPriority(Notification.PRIORITY_MIN)
                .setVisibility(Notification.VISIBILITY_PUBLIC);
        return b.build();
    }

    /** 刷新常驻通知；服务没在跑、或用户选择隐藏时都不发，避免在通知栏反复闪现。 */
    public static void updateOngoing(Context c) {
        if (!DetectService.isRunning()) return;
        if (!AppState.showOngoing(c)) return;
        NotificationManager m = nm(c);
        if (m == null) return;
        try {
            m.notify(ID_ONGOING, ongoing(c));
        } catch (Exception ignore) {
        }
    }

    public static int alertId(String pendingId) {
        return 2000 + Math.abs(pendingId.hashCode() % 40000);
    }

    public static void showAlert(Context c, String pendingId, DropDetector.FallEvent e) {
        ensureChannels(c);
        NotificationManager m = nm(c);
        if (m == null) return;

        Intent yes = new Intent(c, ConfirmReceiver.class)
                .setAction(ConfirmReceiver.ACTION_CONFIRM)
                .putExtra(ConfirmReceiver.EXTRA_ID, pendingId);
        Intent no = new Intent(c, ConfirmReceiver.class)
                .setAction(ConfirmReceiver.ACTION_REJECT)
                .putExtra(ConfirmReceiver.EXTRA_ID, pendingId);
        int req = alertId(pendingId);
        PendingIntent pYes = PendingIntent.getBroadcast(c, req, yes,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent pNo = PendingIntent.getBroadcast(c, req + 1, no,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        String detail = e.impactOnly
                ? "检测到强撞击（没有自由落体）"
                : String.format(java.util.Locale.CHINA, "冲击峰值 %.1fg，下落约 %.2f m", e.peakG, e.dropHeightM);
        String body = detail + "\n确认后累计：" + (AppState.count(c) + 1) + " 次";

        Notification.Builder b = builder(c, CH_ALERT);
        b.setSmallIcon(R.drawable.ic_stat_drop)
                .setContentTitle("刚才是摔了吗？")
                .setContentText(detail)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setContentIntent(openApp(c))
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setWhen(System.currentTimeMillis())
                .setShowWhen(true)
                .setPriority(Notification.PRIORITY_HIGH)
                .addAction(new Notification.Action.Builder(
                        R.drawable.ic_stat_drop, "是，+1", pYes).build())
                .addAction(new Notification.Action.Builder(
                        R.drawable.ic_stat_drop, "不是", pNo).build());
        try {
            m.notify(req, b.build());
        } catch (Exception ignore) {
        }
    }

    public static void cancelAlert(Context c, String pendingId) {
        NotificationManager m = nm(c);
        if (m != null) m.cancel(alertId(pendingId));
    }

    public static void cancelOngoing(Context c) {
        NotificationManager m = nm(c);
        if (m != null) m.cancel(ID_ONGOING);
    }

    public static final int ID_REVIVE = 3001;

    /** 后台被清理且自动重启失败时，弹一条"点一下恢复"的通知，避免静默失效。 */
    public static void showRevive(Context c) {
        ensureChannels(c);
        NotificationManager m = nm(c);
        if (m == null) return;
        Intent i = new Intent(c, MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(c, ID_REVIVE, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = builder(c, CH_ALERT);
        b.setSmallIcon(R.drawable.ic_stat_drop)
                .setContentTitle("摔落监听已停止")
                .setContentText("系统清理了后台，点一下恢复监听")
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setPriority(Notification.PRIORITY_HIGH)
                .setCategory(Notification.CATEGORY_ERROR);
        try {
            m.notify(ID_REVIVE, b.build());
        } catch (Exception ignore) {
        }
    }
}
