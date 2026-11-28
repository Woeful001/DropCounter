package com.yg.dropcounter;

/**
 * 摔落检测状态机（纯逻辑，不依赖任何 Android 类，便于在 JVM 上验证）。
 *
 * 判定思路：一次真实的"摔机"在加速度计上几乎必然是两段式信号——
 *   1) 失重段：|a| 掉到接近 0g（自由落体），持续 150~260ms 以上；
 *   2) 冲击段：落地瞬间 |a| 冲到 2.6~60g 的尖峰。
 * 只靠冲击尖峰判定会把"把手机拍到桌上""口袋被撞"全算成摔机，所以必须"先失重、后冲击"。
 *
 * 输入：加速度计三轴（单位 m/s^2，含重力），可选陀螺仪（rad/s）。
 * 输出：{@link FallEvent}；同一物理事件内的多次反弹冲击只上报一次（冷却窗口内忽略）。
 */
public final class DropDetector {

    public static final float G = 9.80665f;

    public enum Phase {IDLE, FREEFALL, IMPACT, COOLDOWN}

    public interface Listener {
        /** 判定为一次摔落。 */
        void onFall(FallEvent event);

        /** 阶段变化（仅变化时回调），用于界面/日志展示。 */
        void onPhase(Phase phase, float gMag, long tMillis);
    }

    /** 阈值配置。所有 g 值都是"重力加速度的倍数"。 */
    public static final class Config {
        /** 失重判定阈值：|a| 低于该值认为在自由落体。 */
        public float freeFallMaxG = 0.32f;
        /** 失重最短持续时间：太短属于抖动/抬手，不算。 */
        public long freeFallMinMs = 200;
        /** 冲击判定阈值：失重后必须出现的加速度尖峰。 */
        public float impactMinG = 3.4f;
        /** 失重结束后，多久之内出现冲击才算同一次摔落。 */
        public long impactWindowMs = 1500;
        /** 一次判定后的冷却时间，用于吃掉弹跳的第二次、第三次冲击。 */
        public long cooldownMs = 4000;
        /** 是否同时识别"没有自由落体的硬撞击"（如砸在桌沿）。默认关闭，容易误报。 */
        public boolean detectImpactOnly = false;
        /** 硬撞击分支的阈值。 */
        public float impactOnlyMinG = 6.5f;
        /** 采样中断超过该时间就重置内部状态（传感器被系统挂起后恢复）。 */
        public long gapResetMs = 2000;

        public Config copy() {
            Config c = new Config();
            c.freeFallMaxG = freeFallMaxG;
            c.freeFallMinMs = freeFallMinMs;
            c.impactMinG = impactMinG;
            c.impactWindowMs = impactWindowMs;
            c.cooldownMs = cooldownMs;
            c.detectImpactOnly = detectImpactOnly;
            c.impactOnlyMinG = impactOnlyMinG;
            c.gapResetMs = gapResetMs;
            return c;
        }

        /**
         * 灵敏度预设：level 0=谨慎（少误报），1=默认，2=灵敏（少漏报）。
         */
        public static Config forLevel(int level) {
            Config c = new Config();
            if (level <= 0) {
                c.freeFallMaxG = 0.25f;
                c.freeFallMinMs = 260;
                c.impactMinG = 4.2f;
                c.impactWindowMs = 1200;
            } else if (level == 1) {
                c.freeFallMaxG = 0.32f;
                c.freeFallMinMs = 200;
                c.impactMinG = 3.4f;
                c.impactWindowMs = 1500;
            } else {
                c.freeFallMaxG = 0.38f;
                c.freeFallMinMs = 150;
                c.impactMinG = 2.6f;
                c.impactWindowMs = 1800;
            }
            return c;
        }
    }

    /** 一次摔落事件。 */
    public static final class FallEvent {
        /** 判定时刻（与送入的 tMillis 同一时间基准）。 */
        public long tMillis;
        /** 失重持续时长，0 表示硬撞击分支。 */
        public long freeFallMs;
        /** 冲击峰值，单位 g。 */
        public float peakG;
        /** 由失重时长反推的下落高度（米），硬撞击分支为 0。 */
        public float dropHeightM;
        /** 失重期间的最大角速度（rad/s），可用于事后分析。 */
        public float maxGyroRad;
        /** true 表示没有检测到失重、走的是硬撞击分支。 */
        public boolean impactOnly;

        @Override
        public String toString() {
            return "FallEvent{ff=" + freeFallMs + "ms, peak=" + String.format(java.util.Locale.US, "%.1f", peakG)
                    + "g, h=" + String.format(java.util.Locale.US, "%.2f", dropHeightM) + "m"
                    + (impactOnly ? ", impactOnly" : "") + "}";
        }
    }

    private final Config cfg;
    private Listener listener;

    private Phase phase = Phase.IDLE;

    private long lastT = -1;
    private float lastG = 1f;
    private float prevG = 1f;
    private float gyroRad = 0f;

    private long ffStart = -1;
    private long ffDurationMs = 0;
    private float ffMaxGyro = 0f;
    private long armedUntil = -1;

    private long candidateStart = -1;
    private float candidatePeakG = 0f;

    private long cooldownUntil = -1;

    public DropDetector(Config config) {
        this.cfg = config == null ? new Config() : config.copy();
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    /** 运行中修改灵敏度：热更新阈值，不动当前状态。 */
    public void applyConfig(Config config) {
        if (config == null) return;
        Config c = config.copy();
        cfg.freeFallMaxG = c.freeFallMaxG;
        cfg.freeFallMinMs = c.freeFallMinMs;
        cfg.impactMinG = c.impactMinG;
        cfg.impactWindowMs = c.impactWindowMs;
        cfg.cooldownMs = c.cooldownMs;
        cfg.detectImpactOnly = c.detectImpactOnly;
        cfg.impactOnlyMinG = c.impactOnlyMinG;
    }

    public Config config() {
        return cfg;
    }

    public Phase phase() {
        return phase;
    }

    public float lastG() {
        return lastG;
    }

    /** 陀螺仪输入，可选；只用于记录失重期间的最大角速度。 */
    public void onGyro(float gx, float gy, float gz) {
        gyroRad = (float) Math.sqrt(gx * gx + gy * gy + gz * gz);
    }

    public void onAccel(long tMillis, float ax, float ay, float az) {
        float mag = (float) Math.sqrt(ax * ax + ay * ay + az * az);
        float gMag = mag / G;

        if (lastT >= 0 && tMillis - lastT > cfg.gapResetMs) {
            hardReset();
        }
        prevG = lastG;
        lastT = tMillis;
        lastG = gMag;

        // 冷却期内只更新显示，不参与判定
        if (tMillis < cooldownUntil) {
            setPhase(Phase.COOLDOWN, gMag, tMillis);
            return;
        }

        // 冲击峰值收集窗口：等尖峰过去，拿到真实峰值再上报
        if (candidateStart >= 0) {
            if (gMag > candidatePeakG) candidatePeakG = gMag;
            long since = tMillis - candidateStart;
            boolean decayed = gMag < cfg.impactMinG * 0.6f && since >= 25;
            if (decayed || since >= 260) {
                emit(tMillis);
            } else {
                setPhase(Phase.IMPACT, gMag, tMillis);
            }
            return;
        }

        // 失重段
        if (gMag <= cfg.freeFallMaxG) {
            if (ffStart < 0) {
                ffStart = tMillis;
                ffMaxGyro = gyroRad;
            } else if (gyroRad > ffMaxGyro) {
                ffMaxGyro = gyroRad;
            }
            setPhase(Phase.FREEFALL, gMag, tMillis);
            return;
        }

        // 离开失重段：够长才算"真的掉下去过"，并开启冲击窗口
        if (ffStart >= 0) {
            long dur = tMillis - ffStart;
            ffStart = -1;
            if (dur >= cfg.freeFallMinMs) {
                ffDurationMs = dur;
                armedUntil = tMillis + cfg.impactWindowMs;
            } else {
                ffDurationMs = 0;
                ffMaxGyro = 0f;
            }
        }

        boolean armed = ffDurationMs > 0 && tMillis <= armedUntil;
        if (armed && gMag >= cfg.impactMinG) {
            candidateStart = tMillis;
            candidatePeakG = gMag;
            armedUntil = -1;
            setPhase(Phase.IMPACT, gMag, tMillis);
            return;
        }
        if (armed) {
            setPhase(Phase.IDLE, gMag, tMillis);
            return;
        }

        // 硬撞击分支：没有失重，但瞬间冲量很大且是"突然跃升"
        if (cfg.detectImpactOnly && gMag >= cfg.impactOnlyMinG && prevG < 2.2f) {
            ffDurationMs = 0;
            ffMaxGyro = gyroRad;
            candidateStart = tMillis;
            candidatePeakG = gMag;
            setPhase(Phase.IMPACT, gMag, tMillis);
            return;
        }

        setPhase(Phase.IDLE, gMag, tMillis);
    }

    private void emit(long t) {
        FallEvent e = new FallEvent();
        e.tMillis = t;
        e.freeFallMs = ffDurationMs;
        e.peakG = candidatePeakG;
        e.dropHeightM = ffDurationMs > 0
                ? (float) (0.5 * 9.80665 * Math.pow(ffDurationMs / 1000.0, 2))
                : 0f;
        e.maxGyroRad = ffMaxGyro;
        e.impactOnly = ffDurationMs == 0;

        candidateStart = -1;
        candidatePeakG = 0f;
        armedUntil = -1;
        ffDurationMs = 0;
        ffMaxGyro = 0f;
        cooldownUntil = t + cfg.cooldownMs;
        phase = Phase.COOLDOWN;
        if (listener != null) {
            listener.onFall(e);
            listener.onPhase(Phase.COOLDOWN, lastG, t);
        }
    }

    private void setPhase(Phase p, float g, long t) {
        if (p != phase) {
            phase = p;
            if (listener != null) listener.onPhase(p, g, t);
        }
    }

    private void hardReset() {
        ffStart = -1;
        ffDurationMs = 0;
        ffMaxGyro = 0f;
        armedUntil = -1;
        candidateStart = -1;
        candidatePeakG = 0f;
        cooldownUntil = -1;
        phase = Phase.IDLE;
    }

    public void reset() {
        hardReset();
        lastT = -1;
        lastG = 1f;
        prevG = 1f;
    }
}
