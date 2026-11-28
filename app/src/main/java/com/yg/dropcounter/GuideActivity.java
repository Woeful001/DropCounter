package com.yg.dropcounter;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 运行指引：这个 App 真正需要的后台权限，以及被系统回收时怎么放行。
 * 只写通用路径，不写具体机型。
 */
public class GuideActivity extends Activity {

    private LinearLayout box;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFFF4F6FB);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = dp(16);
        box.setPadding(p, p, p, p);
        scroll.addView(box);
        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        rebuild();
    }

    private void rebuild() {
        box.removeAllViews();

        TextView head = new TextView(this);
        head.setText("运行指引");
        head.setTextSize(22f);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        head.setTextColor(0xFF16202B);
        box.addView(head);

        TextView sub = new TextView(this);
        sub.setText("检测靠加速度计，属于普通传感器，不需要额外授权。决定 App 能不能长期工作的，是下面几项后台权限。");
        sub.setTextSize(13f);
        sub.setTextColor(0xFF66707E);
        sub.setPadding(0, dp(8), 0, dp(4));
        box.addView(sub);

        // 0. 后台自检
        boolean alive = DetectService.isRunning();
        long beat = AppState.lastBeat(this);
        String beatText;
        if (beat <= 0) {
            beatText = "还没有采样记录";
        } else {
            long sec = Math.max(0, (System.currentTimeMillis() - beat) / 1000);
            beatText = sec < 90 ? (sec + " 秒前") : (sec / 60 + " 分钟前");
        }
        addItem("后台自检", alive,
                "服务状态：" + (alive ? "运行中 ✓" : "已停止 ✗")
                        + "\n上次采样：" + beatText
                        + "\n被系统清理后自动重启：" + AppState.restartCount(this) + " 次"
                        + (AppState.lastRestartSource(this).length() > 0
                        ? "（最近一次：" + sourceLabel(AppState.lastRestartSource(this)) + "）" : "")
                        + "\n后台启动被拒：" + AppState.startFailureCount(this)
                        + " 次（大于 0 说明缺悬浮窗权限或电池白名单）"
                        + "\n采样中断：" + AppState.gapCount(this) + " 次"
                        + (AppState.lastGapMs(this) > 0
                        ? "（最近一次停了 " + (AppState.lastGapMs(this) / 1000) + " 秒）" : "")
                        + "\n锁屏持续采样：" + (AppState.keepAwake(this) ? "开" : "关（息屏可能漏记）"),
                alive ? "刷新状态" : "立即恢复监听", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        AppState.setMonitoring(GuideActivity.this, true);
                        boolean ok = DetectService.start(GuideActivity.this);
                        toast(ok ? "已请求启动" : "系统拒绝了后台启动，请先授予悬浮窗/电池白名单");
                        rebuild();
                    }
                });

        // 1. 通知
        boolean notifOk = Build.VERSION.SDK_INT < 33
                || checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
        addItem("1. 通知权限（必需）", notifOk,
                "确认模式靠通知提醒你，前台服务也需要挂一条通知。"
                        + "\n路径：系统设置 → 通知 → 应用通知 → 本应用 → 允许通知 + 悬浮通知。",
                notifOk ? "已开启" : "去开启", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (Build.VERSION.SDK_INT >= 33) {
                            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 2001);
                        } else {
                            openNotificationSettings();
                        }
                    }
                });

        // 2. 悬浮窗 / 后台弹窗
        boolean overlayOk = Build.VERSION.SDK_INT >= 23 && Settings.canDrawOverlays(this);
        addItem("2. 显示悬浮窗 / 后台弹出界面（确认模式建议）", overlayOk,
                "App 在后台时，确认卡片靠这个权限才能浮在屏幕上；不开也能用，只是退化成通知栏确认。"
                        + "\n路径：设置 → 应用管理 → 本应用 → 其他权限 → 显示悬浮窗 / 后台弹出界面 → 允许。",
                overlayOk ? "已允许" : "去允许", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        openOverlaySettings();
                    }
                });

        // 3. 省电策略
        boolean batteryOk = isIgnoringBattery();
        addItem("3. 省电策略设为「无限制」（强烈建议）", batteryOk,
                "系统冻结后台应用后就不再采样，会漏记。"
                        + "\n路径：设置 → 应用管理 → 本应用 → 省电策略 / 电池 → 无限制（允许后台活动）。",
                batteryOk ? "已无限制" : "去设置", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        requestIgnoreBattery();
                    }
                });

        // 4. 自启动
        addItem("4. 自启动（重启后自动继续计数）", false,
                "不开的话，手机重启后要手动打开一次 App 才会恢复监听。"
                        + "\n路径：设置 → 应用管理 → 本应用 → 自启动 / 后台运行 → 允许。",
                "去设置", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        openAutostart();
                    }
                });

        // 5. 多任务锁定
        addItem("5. 多任务界面锁定（建议开）", false,
                "进入多任务（最近任务）界面，长按或下拉本应用卡片 → 点锁图标。"
                        + "锁定后「一键清理」不会把它清掉，计数不会中断。"
                        + "\n和第 3、4 项一起用效果最好。",
                "打开应用详情", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        openAppDetails();
                    }
                });

        // 6. 常驻通知可隐藏
        boolean showNotif = AppState.showOngoing(this);
        addItem("6. 状态栏常驻通知（可隐藏）", true,
                "本应用是前台服务，系统要求必须挂一条通知。关掉开关后通知走 IMPORTANCE_NONE 通道，"
                        + "通知栏里看不到，但服务照常跑、计数照常记。"
                        + "\nAndroid 14 规定前台服务必须有一条通知，系统层面无法彻底移除，隐藏只是尽量让它不出现；"
                        + "个别 ROM 仍会强制显示一小条。"
                        + "\n如果发现计数老是中断，把通知打开。",
                showNotif ? "当前：显示中，点此隐藏" : "当前：已隐藏，点此显示",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        boolean now = !AppState.showOngoing(GuideActivity.this);
                        AppState.setShowOngoing(GuideActivity.this, now);
                        DetectService.reloadConfig(GuideActivity.this);
                        toast(now ? "常驻通知已恢复" : "常驻通知已隐藏");
                        rebuild();
                    }
                });

        // 说明
        TextView tips = new TextView(this);
        tips.setText("判定规则\n"
                + "· 先失重（|a| < 0.3g 持续 0.2s 以上），再出现 3.4g 以上的冲击，才算一次摔落。\n"
                + "· 落地后的弹跳、连摔两下，只记一次。\n"
                + "· 可能误判：把手机抛起来再接住；把手机用力拍到硬桌面上（开「硬撞击」分支才会记）。\n"
                + "· 可能漏判：从很低的地方滑落（失重不足 0.2s）、掉在很软的床上（冲击太小）。\n\n"
                + "觉得太灵敏/太迟钝，就在主页把「灵敏度」调低或调高；不确定时先用「模拟一次摔落」验证整条链路。");
        tips.setTextSize(13f);
        tips.setTextColor(0xFF4A5462);
        tips.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(16);
        box.addView(tips, lp);

        TextView repo = new TextView(this);
        repo.setText(getString(R.string.repo_title) + "：" + getString(R.string.repo_link));
        repo.setTextSize(12f);
        repo.setTextColor(0xFF2F6FED);
        repo.setPadding(0, dp(12), 0, dp(8));
        repo.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(getString(R.string.repo_url))));
                } catch (Exception e) {
                    toast(getString(R.string.repo_url));
                }
            }
        });
        box.addView(repo);
    }

    private void addItem(String title, boolean ok, String desc, String btnText, View.OnClickListener l) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setCornerRadius(dp(14));
        card.setBackground(bg);
        int p = dp(14);
        card.setPadding(p, p, p, p);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        box.addView(card, lp);

        TextView t = new TextView(this);
        t.setText(title + (ok ? "   ✓" : ""));
        t.setTextSize(15f);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(ok ? 0xFF1E7A4B : 0xFF16202B);
        card.addView(t);

        TextView d = new TextView(this);
        d.setText(desc);
        d.setTextSize(12.5f);
        d.setTextColor(0xFF66707E);
        d.setLineSpacing(dp(2), 1f);
        d.setPadding(0, dp(6), 0, dp(8));
        card.addView(d);

        Button b = new Button(this);
        b.setText(btnText);
        b.setAllCaps(false);
        b.setTextSize(13f);
        b.setOnClickListener(l);
        GradientDrawable bbg = new GradientDrawable();
        bbg.setColor(ok ? 0xFFEDF1F7 : 0xFF2F6FED);
        bbg.setCornerRadius(dp(10));
        b.setBackground(bbg);
        b.setTextColor(ok ? 0xFF3A4655 : Color.WHITE);
        card.addView(b, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    private String sourceLabel(String src) {
        if ("job".equals(src)) return "系统任务调度";
        if ("watchdog".equals(src)) return "巡检闹钟";
        if ("alarm".equals(src)) return "划掉后即时重启";
        if ("boot".equals(src)) return "开机自启";
        return src;
    }

    private boolean isIgnoringBattery() {
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    private void requestIgnoreBattery() {
        try {
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Exception e2) {
                toast("请在设置里手动把本应用的省电策略改成「无限制」");
            }
        }
    }

    private void openOverlaySettings() {
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION));
            } catch (Exception e2) {
                toast("请到「应用管理 → 本应用 → 其他权限」里允许显示悬浮窗");
            }
        }
    }

    private void openAutostart() {
        String[][] known = new String[][]{
                {"com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"},
                {"com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"},
                {"com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"},
                {"com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"}
        };
        for (String[] c : known) {
            try {
                Intent i = new Intent();
                i.setComponent(new ComponentName(c[0], c[1]));
                startActivity(i);
                return;
            } catch (Exception ignore) {
            }
        }
        openAppDetails();
        toast("没找到自启动页面，请在应用详情里手动设置");
    }

    private void openAppDetails() {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            toast("请手动打开系统设置 → 应用管理 → 本应用");
        }
    }

    private void openNotificationSettings() {
        try {
            Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            i.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
            startActivity(i);
        } catch (Exception e) {
            openAppDetails();
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
