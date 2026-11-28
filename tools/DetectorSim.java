import com.yg.dropcounter.DropDetector;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * 用合成加速度序列验证 DropDetector 的判定逻辑（无需 Android 设备）。
 * 编译运行：
 *   javac -d out app/src/main/java/com/yg/dropcounter/DropDetector.java tools/DetectorSim.java
 *   java -cp out DetectorSim
 */
public final class DetectorSim {

    static final float G = 9.80665f;
    static final double DT = 0.02; // 50 Hz

    /** 一条采样：{时间ms, 加速度幅值(m/s^2)} */
    static final class Stream {
        final List<long[]> t = new ArrayList<>();
        final List<float[]> a = new ArrayList<>();

        void add(double tSec, double mag) {
            t.add(new long[]{(long) Math.round(tSec * 1000)});
            a.add(new float[]{(float) mag});
        }

        int size() {
            return t.size();
        }
    }

    static final Random RND = new Random(20261128L);

    static double noise(double amp) {
        return (RND.nextDouble() * 2 - 1) * amp;
    }

    /** 走路：1.6 Hz、幅度 35% 的周期晃动 */
    static Stream walking(double seconds) {
        Stream s = new Stream();
        for (int i = 0; i * DT < seconds; i++) {
            double t = i * DT;
            double mag = G * (1 + 0.35 * Math.sin(2 * Math.PI * 1.6 * t)) + noise(0.25);
            s.add(t, mag);
        }
        return s;
    }

    /** 跑步：2.6 Hz、幅度 95% */
    static Stream running(double seconds) {
        Stream s = new Stream();
        for (int i = 0; i * DT < seconds; i++) {
            double t = i * DT;
            double mag = G * (1 + 0.95 * Math.sin(2 * Math.PI * 2.6 * t)) + noise(0.4);
            s.add(t, mag);
        }
        return s;
    }

    /** 一次完整摔落：静置 -> 自由落体 ff -> 冲击 peakG -> 落地后轻微弹跳沉降 */
    static Stream drop(double ffSeconds, double peakG, double settleSeconds) {
        Stream s = new Stream();
        double t = 0;
        // 0.4s 手持静置
        for (; t < 0.4; t += DT) s.add(t, G + noise(0.15));
        // 失重段：残余加速度约 0.08g
        double ffEnd = t + ffSeconds;
        for (; t < ffEnd; t += DT) s.add(t, G * 0.08 + noise(0.05));
        // 冲击：上升 20ms、峰值、衰减 40ms
        s.add(t, G * peakG * 0.55);
        t += DT;
        s.add(t, G * peakG);
        t += DT;
        s.add(t, G * peakG * 0.7);
        t += DT;
        s.add(t, G * peakG * 0.35);
        t += DT;
        // 落地后弹跳 + 静置
        double end = t + settleSeconds;
        while (t < end) {
            double k = t - ffEnd;
            double mag = G * (1 + 0.45 * Math.exp(-7 * k) * Math.cos(2 * Math.PI * 5 * k));
            s.add(t, mag + noise(0.12));
            t += DT;
        }
        return s;
    }

    /** 只有冲击、没有失重（拍桌子/口袋被撞） */
    static Stream spikeOnly(double peakG) {
        Stream s = new Stream();
        double t = 0;
        for (; t < 1.0; t += DT) s.add(t, G + noise(0.3));
        for (int i = 0; i < 4; i++) {
            s.add(t, G * peakG * (1 - i * 0.2));
            t += DT;
        }
        for (; t < 2.5; t += DT) s.add(t, G + noise(0.3));
        return s;
    }

    /** 抛起再接住：失重后有冲击，但其实是"被接住"（已知会误判，用于说明局限） */
    static Stream tossAndCatch() {
        Stream s = new Stream();
        double t = 0;
        for (; t < 0.3; t += DT) s.add(t, G + noise(0.2));
        for (; t < 0.78; t += DT) s.add(t, G * 0.05 + noise(0.06));
        // 接住时的减速冲击
        for (int i = 0; i < 5; i++) {
            s.add(t, G * (9 - i * 1.6));
            t += DT;
        }
        for (; t < 3.0; t += DT) s.add(t, G + noise(0.5));
        return s;
    }

    /** 落地两次（摔下后弹起再落地），冷却窗口应吞掉第二次 */
    static Stream doubleBounce() {
        Stream s = new Stream();
        double t = 0;
        for (; t < 0.3; t += DT) s.add(t, G + noise(0.15));
        for (; t < 0.72; t += DT) s.add(t, G * 0.08);
        s.add(t, G * 22);
        t += DT;
        s.add(t, G * 4);
        t += DT;
        // 弹起 0.25s 再落地
        for (double e = t + 0.25; t < e; t += DT) s.add(t, G * 0.15);
        s.add(t, G * 12);
        t += DT;
        for (; t < 3.0; t += DT) s.add(t, G + noise(0.2));
        return s;
    }

    /** 公交/地铁上颠簸：随机 4~6g 尖峰，但无失重 */
    static Stream busRide(double seconds) {
        Stream s = new Stream();
        for (int i = 0; i * DT < seconds; i++) {
            double t = i * DT;
            double mag = G * (1 + 0.25 * Math.sin(2 * Math.PI * 0.7 * t)) + noise(0.5);
            if (RND.nextDouble() < 0.004) mag = G * (4 + RND.nextDouble() * 2);
            s.add(t, mag);
        }
        return s;
    }

    /** 很短的磕碰：失重 120ms（<最短失重时间）+ 25g 冲击 */
    static Stream shortTumble() {
        Stream s = new Stream();
        double t = 0;
        for (; t < 0.3; t += DT) s.add(t, G + noise(0.15));
        for (; t < 0.42; t += DT) s.add(t, G * 0.1);
        s.add(t, G * 25);
        t += DT;
        for (; t < 2.0; t += DT) s.add(t, G + noise(0.2));
        return s;
    }

    static DropDetector.Config baseConfig() {
        return DropDetector.Config.forLevel(1);
    }

    static int run(String name, Stream s, DropDetector.Config cfg, int expected) {
        DropDetector d = new DropDetector(cfg);
        final List<DropDetector.FallEvent> events = new ArrayList<>();
        d.setListener(new DropDetector.Listener() {
            @Override
            public void onFall(DropDetector.FallEvent event) {
                events.add(event);
            }

            @Override
            public void onPhase(DropDetector.Phase phase, float gMag, long tMillis) {
            }
        });
        for (int i = 0; i < s.size(); i++) {
            float mag = s.a.get(i)[0];
            d.onAccel(s.t.get(i)[0], 0f, 0f, mag);
        }
        boolean ok = events.size() == expected;
        StringBuilder sb = new StringBuilder();
        for (DropDetector.FallEvent e : events) {
            sb.append("  ").append(e.toString());
        }
        System.out.printf(Locale.US, "%s %-26s 期望=%d 实际=%d%s%n",
                ok ? "[PASS]" : "[FAIL]", name, expected, events.size(),
                events.isEmpty() ? "" : "\n" + sb);
        return ok ? 0 : 1;
    }

    public static void main(String[] args) {
        int fail = 0;
        DropDetector.Config mid = baseConfig();

        fail += run("走路 60s", walking(60), mid, 0);
        fail += run("跑步 60s", running(60), mid, 0);
        fail += run("公交颠簸 120s", busRide(120), mid, 0);
        fail += run("拍桌子 8g 无失重", spikeOnly(8), mid, 0);
        fail += run("口袋被撞 5g 无失重", spikeOnly(5), mid, 0);
        fail += run("1m 摔落 (0.45s自由落体)", drop(0.45, 32, 2.0), mid, 1);
        fail += run("0.5m 摔落 (0.32s)", drop(0.32, 18, 2.0), mid, 1);
        fail += run("软垫摔落 (0.4s, 低冲击 4g)", drop(0.40, 4.2, 2.0), mid, 1);
        fail += run("落地弹跳两次", doubleBounce(), mid, 1);
        fail += run("磕碰失重仅 120ms", shortTumble(), mid, 0);
        fail += run("抛起接住(已知误判)", tossAndCatch(), mid, 1);

        DropDetector.Config loose = baseConfig();
        loose.detectImpactOnly = true;
        fail += run("硬撞击分支开+拍桌 8g", spikeOnly(8), loose, 1);

        System.out.println();
        System.out.println(fail == 0 ? "全部用例通过" : ("失败用例数: " + fail));
        if (fail != 0) System.exit(1);
    }
}
