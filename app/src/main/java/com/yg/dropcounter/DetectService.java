package com.yg.dropcounter;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;

import org.json.JSONObject;

/**
 * 前台服务：常驻监听加速度计（50Hz），喂给 DropDetector。
 * 检测到摔落时按模式处理：静默 -> 直接 +1；确认 -> 弹窗/悬浮窗/通知让用户点。
 */
public class DetectService extends Service implements SensorEventListener {

    public static final String ACTION_START = "com.yg.dropcounter.action.START";
    public static final String ACTION_RELOAD = "com.yg.dropcounter.action.RELOAD";
    public static final String ACTION_SIMULATE = "com.yg.dropcounter.action.SIMULATE";

    private static volatile boolean running = false;
    private static volatile float hz = 0f;

    private SensorManager sensorManager;
    private Sensor accel;
    private Sensor gyro;

    private HandlerThread sensorThread;
    private Handler sensorHandler;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private DropDetector detector;

    private long sampleCount = 0;
    private long firstSampleAt = 0;
    private volatile long simUntil = 0;
    private PowerManager.WakeLock wakeLock;

    public static boolean isRunning() {
        return running;
    }

    public static float sampleHz() {
        return hz;
    }

    /** @return true 表示系统接受了启动请求；false 表示被 Android 12+ 的后台启动限制拒了。 */
    public static boolean start(Context ctx) {
        Intent i = new Intent(ctx, DetectService.class).setAction(ACTION_START);
        try {
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
            else ctx.startService(i);
            return true;
        } catch (Exception e) {
            // 典型是 ForegroundServiceStartNotAllowedException：没给悬浮窗/电池白名单时的后台启动
            AppState.noteStartFailure(ctx);
            Notif.showRevive(ctx);
            return false;
        }
    }

    public static void stop(Context ctx) {
        try {
            ctx.stopService(new Intent(ctx, DetectService.class));
        } catch (Exception ignore) {
        }
    }

    public static void reloadConfig(Context ctx) {
        if (!running) return;
        try {
            ctx.startService(new Intent(ctx, DetectService.class).setAction(ACTION_RELOAD));
        } catch (Exception ignore) {
        }
    }

    public static void simulate(Context ctx) {
        if (!running) start(ctx);
        try {
            ctx.startService(new Intent(ctx, DetectService.class).setAction(ACTION_SIMULATE));
        } catch (Exception ignore) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        Notif.ensureChannels(this);

        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        if (sensorManager != null) {
            accel = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            gyro = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
        }

        detector = new DropDetector(buildConfig());
        detector.setListener(detectorListener);
        if (accel != null) {
            sensorManager.registerListener(this, accel, 20000, sensorHandler());
        }
        if (gyro != null) {
            sensorManager.registerListener(this, gyro, 20000, sensorHandler());
        }

        startAsForeground();
        scheduleWatchdog(this);
        GuardJobService.schedule(this);
        applyWakeLock();
    }

    /**
     * 非唤醒型加速度计在 CPU 挂起（息屏待机）后就不再回调，所以要靠 PARTIAL_WAKE_LOCK 把 CPU 撑住。
     * 代价是耗电，因此做成可关的开关（AppState.keepAwake）。
     */
    private void applyWakeLock() {
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm == null) return;
            if (AppState.keepAwake(this)) {
                if (wakeLock == null) {
                    wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "dropcounter:sensor");
                    wakeLock.setReferenceCounted(false);
                }
                if (!wakeLock.isHeld()) wakeLock.acquire();
            } else if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Exception ignore) {
        }
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Exception ignore) {
        }
    }

    private Handler sensorHandler() {
        if (sensorHandler == null) {
            sensorThread = new HandlerThread("drop-sensor");
            sensorThread.start();
            sensorHandler = new Handler(sensorThread.getLooper());
        }
        return sensorHandler;
    }

    private DropDetector.Config buildConfig() {
        DropDetector.Config cfg = DropDetector.Config.forLevel(AppState.sensitivity(this));
        cfg.detectImpactOnly = AppState.impactOnly(this);
        if (accel != null) {
            // 有些机型加速度计量程只有 ±2g，冲击会削顶，阈值必须跟着降
            float maxG = accel.getMaximumRange() / DropDetector.G;
            if (maxG > 0.1f && maxG < 5f) {
                cfg.impactMinG = Math.min(cfg.impactMinG, maxG * 0.75f);
                cfg.impactOnlyMinG = Math.min(cfg.impactOnlyMinG, maxG * 0.85f);
            }
        }
        return cfg;
    }

    private void startAsForeground() {
        Notification n = Notif.ongoing(this);
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(Notif.ID_ONGOING, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(Notif.ID_ONGOING, n);
            }
        } catch (Exception ignore) {
        }
    }

    private final DropDetector.Listener detectorListener = new DropDetector.Listener() {
        @Override
        public void onFall(final DropDetector.FallEvent event) {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    handleFall(event);
                }
            });
        }

        @Override
        public void onPhase(DropDetector.Phase phase, float gMag, long tMillis) {
        }
    };

    private void handleFall(DropDetector.FallEvent e) {
        boolean simulated = SystemClock.elapsedRealtime() <= simUntil;
        JSONObject ev = AppState.event(e, simulated);

        if (AppState.mode(this) == AppState.MODE_CONFIRM) {
            String id = AppState.addPending(this, ev);
            boolean uiShown = UiBridge.fireFall(e, true, id);
            boolean overlayShown = false;
            if (!uiShown && OverlayPrompt.canShow(this)) {
                OverlayPrompt.show(this, id, e);
                overlayShown = true;
            }
            if (!uiShown && !overlayShown) {
                Notif.showAlert(this, id, e);
            }
            if (AppState.vibrateOn(this)) vibrate();
            Notif.updateOngoing(this);
        } else {
            int n = AppState.bumpCount(this, ev);
            if (AppState.vibrateOn(this)) vibrate();
            Notif.updateOngoing(this);
            UiBridge.fireCount(n);
            UiBridge.fireFall(e, false, null);
        }
    }

    private void vibrate() {
        try {
            Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (v == null || !v.hasVibrator()) return;
            long[] pattern = new long[]{0, 60, 70, 120};
            if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(VibrationEffect.createWaveform(pattern, -1));
            } else {
                v.vibrate(pattern, -1);
            }
        } catch (Exception ignore) {
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_RELOAD.equals(action)) {
            if (detector != null) detector.applyConfig(buildConfig());
            registerSensors();
            // 重新走一次 startForeground：切换"显示/隐藏常驻通知"时要换通知通道
            startAsForeground();
            applyWakeLock();
            Notif.updateOngoing(this);
            return START_STICKY;
        }
        if (ACTION_SIMULATE.equals(action)) {
            simulateFall();
            return START_STICKY;
        }
        registerSensors();
        return START_STICKY;
    }

    private void registerSensors() {
        if (sensorManager == null) return;
        try {
            sensorManager.unregisterListener(this);
            if (accel != null) sensorManager.registerListener(this, accel, 20000, sensorHandler());
            if (gyro != null) sensorManager.registerListener(this, gyro, 20000, sensorHandler());
        } catch (Exception ignore) {
        }
    }

    /** 注入一段合成信号：0.36s 失重 + 22g 冲击，用来在不摔手机的情况下验证整条链路。 */
    private void simulateFall() {
        final DropDetector d = detector;
        if (d == null) return;
        simUntil = SystemClock.elapsedRealtime() + 200L;
        sensorHandler().post(new Runnable() {
            @Override
            public void run() {
                long t = SystemClock.elapsedRealtime();
                for (int i = 0; i < 15; i++, t += 20) d.onAccel(t, 0f, 0f, DropDetector.G);
                for (int i = 0; i < 18; i++, t += 20) d.onAccel(t, 0f, 0f, DropDetector.G * 0.08f);
                d.onAccel(t, 0f, 0f, DropDetector.G * 16f);
                t += 20;
                d.onAccel(t, 0f, 0f, DropDetector.G * 22f);
                t += 20;
                d.onAccel(t, 0f, 0f, DropDetector.G * 5f);
                t += 20;
                for (int i = 0; i < 30; i++, t += 20) d.onAccel(t, 0f, 0f, DropDetector.G);
                d.reset();
            }
        });
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event == null || event.sensor == null) return;
        int type = event.sensor.getType();
        if (type == Sensor.TYPE_ACCELEROMETER) {
            long t = event.timestamp / 1000000L;
            float ax = event.values[0];
            float ay = event.values[1];
            float az = event.values[2];
            sampleCount++;
            long now = SystemClock.elapsedRealtime();
            if (firstSampleAt == 0) firstSampleAt = now;
            if (sampleCount % 50 == 0 && now > firstSampleAt) {
                hz = sampleCount * 1000f / (now - firstSampleAt);
            }
            if (sampleCount % 500 == 0) {
                AppState.beat(this);   // 心跳：约每 10 秒一次，用于判断后台是否还活着
            }
            // 心跳断档 > 90 秒：说明中间 CPU 被挂起或进程被冻结，记一次采样中断
            long beat = AppState.lastBeat(this);
            if (beat > 0 && System.currentTimeMillis() - beat > 90_000L) {
                AppState.noteGap(this, System.currentTimeMillis() - beat);
                AppState.beat(this);   // 立刻刷新心跳，避免同一次中断被重复计数
            }
            DropDetector d = detector;
            if (d != null) d.onAccel(t, ax, ay, az);
        } else if (type == Sensor.TYPE_GYROSCOPE) {
            DropDetector d = detector;
            if (d != null) d.onGyro(event.values[0], event.values[1], event.values[2]);
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }

    // ---------------------------------------------------------------- 后台存活

    private static final int REQ_WATCHDOG = 7101;
    private static final int REQ_RESTART = 7102;
    private static final int REQ_RESTART2 = 7103;
    private static final int REQ_RESTART3 = 7104;

    private static PendingIntent alarmIntent(Context c, String action, int req) {
        Intent i = new Intent(c, RestartReceiver.class).setAction(action);
        return PendingIntent.getBroadcast(c, req, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** 15 分钟巡检一次：服务活着就什么都不做，死了就拉起来。 */
    public static void scheduleWatchdog(Context c) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            long interval = 10L * 60 * 1000;
            // 一次性链式闹钟：触发后由 RestartReceiver 续订下一次，比 setInexactRepeating 更准时
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,
                    System.currentTimeMillis() + interval,
                    alarmIntent(c, RestartReceiver.ACTION_WATCHDOG, REQ_WATCHDOG));
        } catch (Exception ignore) {
        }
    }

    public static void cancelWatchdog(Context c) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            am.cancel(alarmIntent(c, RestartReceiver.ACTION_WATCHDOG, REQ_WATCHDOG));
            am.cancel(alarmIntent(c, RestartReceiver.ACTION_RESTART, REQ_RESTART));
            am.cancel(alarmIntent(c, RestartReceiver.ACTION_RESTART, REQ_RESTART2));
            am.cancel(alarmIntent(c, RestartReceiver.ACTION_RESTART, REQ_RESTART3));
        } catch (Exception ignore) {
        }
    }

    /** delayMs 后尝试把服务拉回来；用于"从最近任务划掉"之后的兜底。 */
    public static void scheduleRestart(Context c, long delayMs) {
        scheduleRestartAt(c, delayMs, REQ_RESTART);
    }

    /** 连补三次（+1s / +20s / +2min）：ROM 偶尔会吃掉其中某一次闹钟。 */
    public static void scheduleRestartChain(Context c) {
        scheduleRestartAt(c, 1000L, REQ_RESTART);
        scheduleRestartAt(c, 20000L, REQ_RESTART2);
        scheduleRestartAt(c, 120000L, REQ_RESTART3);
    }

    private static void scheduleRestartAt(Context c, long delayMs, int req) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,
                    System.currentTimeMillis() + delayMs,
                    alarmIntent(c, RestartReceiver.ACTION_RESTART, req));
        } catch (Exception ignore) {
        }
    }

    /** 用户从"最近任务"里划掉 App 时回调：服务本身不随之销毁，但进程可能被回收，兜底重启。 */
    @Override
    public void onTaskRemoved(Intent rootIntent) {
        super.onTaskRemoved(rootIntent);
        if (AppState.monitoring(this)) {
            // 服务此刻还活着（stopWithTask=false），先重新确认前台状态，再补三层重启闹钟
            try {
                startForegroundService(new Intent(this, DetectService.class).setAction(ACTION_RELOAD));
            } catch (Exception ignore) {
            }
            scheduleRestartChain(this);
            scheduleWatchdog(this);
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        hz = 0f;
        if (AppState.monitoring(this)) {
            // 被系统杀掉/划掉：留三级重启闹钟
            scheduleRestartChain(this);
            scheduleWatchdog(this);
            GuardJobService.schedule(this);
        } else {
            cancelWatchdog(this);
            GuardJobService.cancel(this);
        }
        releaseWakeLock();
        try {
            if (sensorManager != null) sensorManager.unregisterListener(this);
        } catch (Exception ignore) {
        }
        if (sensorThread != null) {
            sensorThread.quitSafely();
            sensorThread = null;
            sensorHandler = null;
        }
        OverlayPrompt.dismiss();
        Notif.cancelOngoing(this);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
