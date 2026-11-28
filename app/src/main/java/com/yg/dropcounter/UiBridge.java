package com.yg.dropcounter;

/**
 * 服务 -> 界面 的最小单向回调。界面在前台时把摔落事件即时弹窗，
 * 界面不在前台时靠通知栏处理，两条路都走同一个状态源（SharedPreferences）。
 */
public final class UiBridge {

    public interface Sink {
        void onFallDetected(DropDetector.FallEvent event, boolean pending, String pendingId);

        void onCountChanged(int count);

        void onPendingChanged(int pendingCount);
    }

    private static volatile Sink sink;

    private UiBridge() {
    }

    public static void setSink(Sink s) {
        sink = s;
    }

    /** @return 界面是否接住了这次事件（前台时有界面就不必再弹通知/悬浮窗）。 */
    public static boolean fireFall(DropDetector.FallEvent e, boolean pending, String id) {
        Sink s = sink;
        if (s == null) return false;
        s.onFallDetected(e, pending, id);
        return true;
    }

    public static void fireCount(int count) {
        Sink s = sink;
        if (s != null) s.onCountChanged(count);
    }

    public static void firePending(int n) {
        Sink s = sink;
        if (s != null) s.onPendingChanged(n);
    }
}
