package com.yg.dropcounter;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * 全部持久化状态：累计次数、模式、灵敏度、待确认队列、历史记录。
 * 只用 SharedPreferences + JSON，不引第三方库，进程被杀也不会丢数据。
 */
public final class AppState {

    private static final String PREF = "drop_counter";

    public static final int MODE_SILENT = 0;   // 静默：自动 +1
    public static final int MODE_CONFIRM = 1;  // 确认：弹窗确认后才 +1

    private AppState() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static int count(Context c) {
        return sp(c).getInt("count", 0);
    }

    public static int mode(Context c) {
        return sp(c).getInt("mode", MODE_CONFIRM);
    }

    public static void setMode(Context c, int mode) {
        sp(c).edit().putInt("mode", mode).apply();
    }

    public static int sensitivity(Context c) {
        return sp(c).getInt("sens", 1);
    }

    public static void setSensitivity(Context c, int level) {
        sp(c).edit().putInt("sens", level).apply();
    }

    public static boolean monitoring(Context c) {
        return sp(c).getBoolean("monitoring", true);
    }

    public static void setMonitoring(Context c, boolean on) {
        sp(c).edit().putBoolean("monitoring", on).apply();
    }

    public static boolean vibrateOn(Context c) {
        return sp(c).getBoolean("vibrate", true);
    }

    public static void setVibrateOn(Context c, boolean on) {
        sp(c).edit().putBoolean("vibrate", on).apply();
    }

    public static boolean impactOnly(Context c) {
        return sp(c).getBoolean("impactOnly", false);
    }

    public static void setImpactOnly(Context c, boolean on) {
        sp(c).edit().putBoolean("impactOnly", on).apply();
    }

    /** 是否显示状态栏常驻通知。关掉后服务仍是前台服务，只是通知落到 IMPORTANCE_NONE 通道被系统隐藏。 */
    public static boolean showOngoing(Context c) {
        return sp(c).getBoolean("showOngoing", true);
    }

    public static void setShowOngoing(Context c, boolean on) {
        sp(c).edit().putBoolean("showOngoing", on).apply();
    }

    /** 锁屏后是否维持 CPU 唤醒：非唤醒型加速度计在 CPU 挂起后不再回调，会漏记。 */
    public static boolean keepAwake(Context c) {
        return sp(c).getBoolean("keepAwake", true);
    }

    public static void setKeepAwake(Context c, boolean on) {
        sp(c).edit().putBoolean("keepAwake", on).apply();
    }

    // ---------------------------------------------------------------- 存活自检

    /** 服务采样时打点，用来判断后台有没有被冻结/杀掉。 */
    public static void beat(Context c) {
        sp(c).edit().putLong("lastBeat", System.currentTimeMillis()).apply();
    }

    public static long lastBeat(Context c) {
        return sp(c).getLong("lastBeat", 0L);
    }

    /** 记录一次"被系统清理后自动重启"。 */
    public static void noteRestart(Context c) {
        noteRestart(c, "");
    }

    public static void noteRestart(Context c, String source) {
        SharedPreferences.Editor ed = sp(c).edit();
        ed.putInt("restartCount", sp(c).getInt("restartCount", 0) + 1);
        ed.putLong("lastRestartAt", System.currentTimeMillis());
        if (source != null && source.length() > 0) ed.putString("lastRestartSource", source);
        ed.apply();
    }

    public static String lastRestartSource(Context c) {
        return sp(c).getString("lastRestartSource", "");
    }

    public static int restartCount(Context c) {
        return sp(c).getInt("restartCount", 0);
    }

    /** 后台启动前台服务被系统拒绝的次数（Android 12+ 的 FGS 限制）。 */
    public static void noteStartFailure(Context c) {
        sp(c).edit().putInt("startFailures", sp(c).getInt("startFailures", 0) + 1).apply();
    }

    public static int startFailureCount(Context c) {
        return sp(c).getInt("startFailures", 0);
    }

    /** 采样中断：心跳间隔超过 90 秒说明中间被冻结/挂起过，记一次。 */
    public static void noteGap(Context c, long gapMs) {
        SharedPreferences.Editor ed = sp(c).edit();
        ed.putInt("gapCount", sp(c).getInt("gapCount", 0) + 1);
        ed.putLong("lastGapMs", gapMs);
        ed.putLong("lastGapAt", System.currentTimeMillis());
        ed.apply();
    }

    public static int gapCount(Context c) {
        return sp(c).getInt("gapCount", 0);
    }

    public static long lastGapMs(Context c) {
        return sp(c).getLong("lastGapMs", 0L);
    }

    /** 把一次检测结果转成可持久化的 JSON。 */
    public static JSONObject event(DropDetector.FallEvent e, boolean simulated) {
        JSONObject o = new JSONObject();
        try {
            o.put("t", System.currentTimeMillis());
            o.put("peak", Math.round(e.peakG * 10.0) / 10.0);
            o.put("ff", e.freeFallMs);
            o.put("h", Math.round(e.dropHeightM * 100.0) / 100.0);
            o.put("k", e.impactOnly ? 1 : 0);
            if (simulated) o.put("sim", 1);
        } catch (JSONException ignore) {
        }
        return o;
    }

    /** 计数 +1 并写入历史，返回新的累计次数。 */
    public static int bumpCount(Context c, JSONObject ev) {
        int n = count(c) + 1;
        SharedPreferences.Editor ed = sp(c).edit();
        ed.putInt("count", n);
        ed.putString("history", prepend(sp(c).getString("history", "[]"), ev, 100));
        ed.apply();
        return n;
    }

    public static JSONArray history(Context c) {
        return parse(sp(c).getString("history", "[]"));
    }

    public static JSONArray pending(Context c) {
        return parse(sp(c).getString("pending", "[]"));
    }

    public static int pendingCount(Context c) {
        return pending(c).length();
    }

    /** 确认模式下先入"待确认"队列，返回事件 id。 */
    public static String addPending(Context c, JSONObject ev) {
        String id = String.valueOf(System.currentTimeMillis());
        int salt = 0;
        while (pendingById(c, id + (salt == 0 ? "" : ("-" + salt))) != null) salt++;
        if (salt > 0) id = id + "-" + salt;
        try {
            ev.put("id", id);
        } catch (JSONException ignore) {
        }
        JSONArray arr = pending(c);
        JSONArray out = new JSONArray();
        out.put(ev);
        for (int i = 0; i < arr.length() && i < 19; i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null) out.put(o);
        }
        sp(c).edit().putString("pending", out.toString()).apply();
        return id;
    }

    public static JSONObject pendingById(Context c, String id) {
        JSONArray arr = pending(c);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && id.equals(o.optString("id"))) return o;
        }
        return null;
    }

    /** 从待确认队列取出（并移除）指定事件，取不到返回 null。 */
    public static JSONObject takePending(Context c, String id) {
        JSONArray arr = pending(c);
        JSONObject found = null;
        JSONArray out = new JSONArray();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            if (found == null && id.equals(o.optString("id"))) {
                found = o;
            } else {
                out.put(o);
            }
        }
        sp(c).edit().putString("pending", out.toString()).apply();
        return found;
    }

    public static void clearAll(Context c) {
        sp(c).edit()
                .putInt("count", 0)
                .putString("history", "[]")
                .putString("pending", "[]")
                .apply();
    }

    private static String prepend(String json, JSONObject ev, int limit) {
        JSONArray out = new JSONArray();
        if (ev != null) out.put(ev);
        JSONArray old = parse(json);
        for (int i = 0; i < old.length() && out.length() < limit; i++) {
            JSONObject o = old.optJSONObject(i);
            if (o != null) out.put(o);
        }
        return out.toString();
    }

    private static JSONArray parse(String json) {
        if (json == null) return new JSONArray();
        try {
            JSONArray a = new JSONArray(json);
            return a == null ? new JSONArray() : a;
        } catch (JSONException e) {
            return new JSONArray();
        }
    }
}
