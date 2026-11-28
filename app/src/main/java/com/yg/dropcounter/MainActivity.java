package com.yg.dropcounter;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends Activity implements SensorEventListener, UiBridge.Sink {

    private TextView tvCount, tvStatus, tvModeHint, tvLiveG, tvLivePhase, tvRate, tvPending;
    private Switch swMonitor, swShowNotif;
    private RadioGroup rgMode, rgSens;
    private CheckBox cbVibrate, cbImpactOnly, cbKeepAwake;
    private LinearLayout historyBox;

    private SensorManager sensorManager;
    private final DropDetector preview = new DropDetector(DropDetector.Config.forLevel(1));
    private volatile float liveG = 1f;
    private volatile DropDetector.Phase livePhase = DropDetector.Phase.IDLE;

    private boolean binding = false;
    private boolean dialogShowing = false;
    /** 已经自动弹过一次的待确认 id，避免用户按返回键后无限重弹。 */
    private String lastAutoShownId = null;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA);

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (tvLiveG != null) {
                tvLiveG.setText(String.format(Locale.CHINA, "%.2f g", liveG));
                tvLivePhase.setText(phaseLabel(livePhase));
                float hz = DetectService.sampleHz();
                tvRate.setText(hz > 0 ? String.format(Locale.CHINA, "%.0f Hz", hz) : "—");
            }
            ui.postDelayed(this, 300);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        tvCount = findViewById(R.id.tvCount);
        tvStatus = findViewById(R.id.tvStatus);
        tvModeHint = findViewById(R.id.tvModeHint);
        tvLiveG = findViewById(R.id.tvLiveG);
        tvLivePhase = findViewById(R.id.tvLivePhase);
        tvRate = findViewById(R.id.tvRate);
        tvPending = findViewById(R.id.tvPending);
        swMonitor = findViewById(R.id.swMonitor);
        swShowNotif = findViewById(R.id.swShowNotif);
        rgMode = findViewById(R.id.rgMode);
        rgSens = findViewById(R.id.rgSens);
        cbVibrate = findViewById(R.id.cbVibrate);
        cbImpactOnly = findViewById(R.id.cbImpactOnly);
        cbKeepAwake = findViewById(R.id.cbKeepAwake);
        historyBox = findViewById(R.id.historyBox);

        setupListeners();

        // 开源地址：文本只是展示，点击固定打开这条 URL
        findViewById(R.id.tvRepo).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(getString(R.string.repo_url))));
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, getString(R.string.repo_url), Toast.LENGTH_LONG).show();
                }
            }
        });

        if (AppState.monitoring(this)) {
            DetectService.start(this);
        }
        if (Build.VERSION.SDK_INT >= 33) ensureNotifPermission();
        refresh();
    }

    private void setupListeners() {
        rgMode.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup group, int checkedId) {
                if (binding) return;
                AppState.setMode(MainActivity.this,
                        checkedId == R.id.rbConfirm ? AppState.MODE_CONFIRM : AppState.MODE_SILENT);
                DetectService.reloadConfig(MainActivity.this);
                refresh();
            }
        });

        rgSens.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup group, int checkedId) {
                if (binding) return;
                int level = checkedId == R.id.rbSensLow ? 0 : (checkedId == R.id.rbSensHigh ? 2 : 1);
                AppState.setSensitivity(MainActivity.this, level);
                preview.applyConfig(DropDetector.Config.forLevel(level));
                DetectService.reloadConfig(MainActivity.this);
                refresh();
            }
        });

        swMonitor.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                if (binding) return;
                AppState.setMonitoring(MainActivity.this, isChecked);
                if (isChecked) {
                    ensureNotifPermission();
                    DetectService.start(MainActivity.this);
                    GuardJobService.schedule(MainActivity.this);
                } else {
                    DetectService.stop(MainActivity.this);
                    GuardJobService.cancel(MainActivity.this);
                }
                ui.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        refresh();
                    }
                }, 400);
                refresh();
            }
        });

        swShowNotif.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                if (binding) return;
                AppState.setShowOngoing(MainActivity.this, isChecked);
                DetectService.reloadConfig(MainActivity.this);
                Toast.makeText(MainActivity.this,
                        isChecked ? "常驻通知已恢复" : "常驻通知已隐藏；个别系统会更积极清理没有通知的后台",
                        Toast.LENGTH_SHORT).show();
                ui.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        refresh();
                    }
                }, 350);
            }
        });

        cbVibrate.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {            @Override
            public void onCheckedChanged(CompoundButton b, boolean checked) {
                if (binding) return;
                AppState.setVibrateOn(MainActivity.this, checked);
            }
        });

        cbImpactOnly.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton b, boolean checked) {
                if (binding) return;
                AppState.setImpactOnly(MainActivity.this, checked);
                DetectService.reloadConfig(MainActivity.this);
            }
        });

        cbKeepAwake.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton b, boolean checked) {
                if (binding) return;
                AppState.setKeepAwake(MainActivity.this, checked);
                DetectService.reloadConfig(MainActivity.this);
            }
        });

        findViewById(R.id.btnSimulate).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!DetectService.isRunning()) {
                    AppState.setMonitoring(MainActivity.this, true);
                    DetectService.start(MainActivity.this);
                }
                DetectService.simulate(MainActivity.this);
                Toast.makeText(MainActivity.this, "已注入一次模拟摔落", Toast.LENGTH_SHORT).show();
                ui.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        refresh();
                    }
                }, 500);
            }
        });

        findViewById(R.id.btnReset).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmReset();
            }
        });

        findViewById(R.id.btnGuide).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, GuideActivity.class));
            }
        });

        tvPending.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                lastAutoShownId = null;   // 手动点击一定要弹
                maybeShowPending();
            }
        });

        // 长按大数字也能清零
        tvCount.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                confirmReset();
                return true;
            }
        });

        // 状态行点击：监听从后台被系统清掉时，一键恢复
        tvStatus.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!AppState.monitoring(MainActivity.this)) return;
                if (DetectService.isRunning()) return;
                AppState.setMonitoring(MainActivity.this, true);
                boolean ok = DetectService.start(MainActivity.this);
                Toast.makeText(MainActivity.this,
                        ok ? "已请求恢复监听" : "系统拒绝了后台启动，请先在指引页放行悬浮窗/电池",
                        Toast.LENGTH_LONG).show();
                ui.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        refresh();
                    }
                }, 500);
            }
        });
    }

    // ---------------------------------------------------------------- 状态刷新

    private void refresh() {
        binding = true;
        tvCount.setText(String.valueOf(AppState.count(this)));
        int mode = AppState.mode(this);
        rgMode.check(mode == AppState.MODE_CONFIRM ? R.id.rbConfirm : R.id.rbSilent);
        int s = AppState.sensitivity(this);
        rgSens.check(s == 0 ? R.id.rbSensLow : (s == 2 ? R.id.rbSensHigh : R.id.rbSensMid));
        swMonitor.setChecked(AppState.monitoring(this));
        cbVibrate.setChecked(AppState.vibrateOn(this));
        cbImpactOnly.setChecked(AppState.impactOnly(this));
        cbKeepAwake.setChecked(AppState.keepAwake(this));
        swShowNotif.setChecked(AppState.showOngoing(this));
        binding = false;

        boolean running = DetectService.isRunning();
        String modeName = mode == AppState.MODE_CONFIRM ? "确认模式" : "静默模式";
        if (!AppState.monitoring(this)) {
            tvStatus.setText("未监听：把上面的开关打开才开始计数");
        } else if (running) {
            tvStatus.setText("监听中 · " + modeName + " · 加速度计 50Hz"
                    + (AppState.showOngoing(this) ? "" : " · 通知已隐藏"));
        } else {
            tvStatus.setText("监听已停止（点这里恢复）");
        }

        tvModeHint.setText(mode == AppState.MODE_CONFIRM
                ? "识别到摔落后弹卡片/通知，你点「是」才 +1"
                : "识别到摔落后自动 +1，不打断你");

        int pend = AppState.pendingCount(this);
        tvPending.setVisibility(pend > 0 ? View.VISIBLE : View.GONE);
        tvPending.setText("有 " + pend + " 次摔落待确认，点这里处理 →");

        renderHistory();
    }

    private void renderHistory() {
        historyBox.removeAllViews();
        JSONArray arr = AppState.history(this);
        if (arr.length() == 0) {
            TextView empty = new TextView(this);
            empty.setText("还没有记录。打开监听后正常用手机就行。");
            empty.setTextSize(13f);
            empty.setTextColor(0xFF8A94A2);
            empty.setPadding(0, dp(6), 0, dp(6));
            historyBox.addView(empty);
            return;
        }
        for (int i = 0; i < arr.length() && i < 12; i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            long t = o.optLong("t", 0L);
            double peak = o.optDouble("peak", 0);
            double h = o.optDouble("h", 0);
            int k = o.optInt("k", 0);
            int sim = o.optInt("sim", 0);

            StringBuilder sb = new StringBuilder();
            sb.append(fmt.format(new Date(t)));
            sb.append("   峰值 ").append(String.format(Locale.CHINA, "%.1f", peak)).append("g");
            if (h > 0) sb.append("   落高约 ").append(String.format(Locale.CHINA, "%.2f", h)).append("m");
            if (k == 1) sb.append("   [硬撞击]");
            if (sim == 1) sb.append("   [模拟]");

            TextView row = new TextView(this);
            row.setText(sb.toString());
            row.setTextSize(13f);
            row.setTextColor(0xFF414B58);
            row.setPadding(0, dp(7), 0, dp(7));
            historyBox.addView(row);
        }
    }

    private String phaseLabel(DropDetector.Phase p) {
        if (p == DropDetector.Phase.FREEFALL) return "失重中";
        if (p == DropDetector.Phase.IMPACT) return "冲击中";
        if (p == DropDetector.Phase.COOLDOWN) return "冷却中";
        return "正常";
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    // ---------------------------------------------------------------- 确认流程

    private void maybeShowPending() {
        if (dialogShowing) return;
        JSONArray arr = AppState.pending(this);
        if (arr.length() == 0) {
            lastAutoShownId = null;
            return;
        }
        JSONObject o = arr.optJSONObject(0);
        if (o == null) return;
        String id = o.optString("id", null);
        if (id == null) return;
        if (id.equals(lastAutoShownId)) return;   // 同一条不自动重弹，用户可点顶部提示再处理
        lastAutoShownId = id;
        showConfirmDialog(id,
                (float) o.optDouble("peak", 0),
                (float) o.optDouble("h", 0),
                o.optInt("k", 0) == 1);
    }

    private void showConfirmDialog(final String pendingId, final float peak, final float height,
                                   final boolean impactOnly) {
        if (isFinishing() || dialogShowing) return;
        dialogShowing = true;
        String detail = impactOnly
                ? "检测到强撞击（没有自由落体）"
                : String.format(Locale.CHINA, "冲击峰值 %.1fg，下落约 %.2f m", peak, height);
        new AlertDialog.Builder(this)
                .setTitle("刚才是摔了吗？")
                .setMessage(detail + "\n\n确认后累计：" + (AppState.count(this) + 1) + " 次")
                .setPositiveButton("是，+1", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        ConfirmReceiver.resolve(MainActivity.this, pendingId, true);
                        refresh();
                    }
                })
                .setNegativeButton("不是", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        ConfirmReceiver.resolve(MainActivity.this, pendingId, false);
                        refresh();
                    }
                })
                .setOnDismissListener(new DialogInterface.OnDismissListener() {
                    @Override
                    public void onDismiss(DialogInterface dialog) {
                        dialogShowing = false;
                        refresh();
                        ui.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                maybeShowPending();
                            }
                        }, 600);
                    }
                })
                .show();
    }

    private void confirmReset() {
        new AlertDialog.Builder(this)
                .setTitle("清零")
                .setMessage("把累计次数、历史记录、待确认记录全部清空？")
                .setPositiveButton("清零", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        JSONArray pend = AppState.pending(MainActivity.this);
                        for (int i = 0; i < pend.length(); i++) {
                            JSONObject o = pend.optJSONObject(i);
                            if (o != null) Notif.cancelAlert(MainActivity.this, o.optString("id"));
                        }
                        AppState.clearAll(MainActivity.this);
                        Notif.updateOngoing(MainActivity.this);
                        OverlayPrompt.dismiss();
                        refresh();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ---------------------------------------------------------------- 权限

    private void ensureNotifPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            try {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1001);
            } catch (Exception ignore) {
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        refresh();
    }

    // ---------------------------------------------------------------- 传感器（仅界面实时显示）

    @Override
    protected void onResume() {
        super.onResume();
        UiBridge.setSink(this);
        // 从后台回来时自愈：服务被系统清掉就顺手拉起来
        if (AppState.monitoring(this) && !DetectService.isRunning()) {
            DetectService.start(this);
        }
        preview.setListener(new DropDetector.Listener() {
            @Override
            public void onFall(DropDetector.FallEvent event) {
            }

            @Override
            public void onPhase(DropDetector.Phase phase, float gMag, long tMillis) {
                livePhase = phase;
            }
        });
        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        Sensor accel = sensorManager == null ? null : sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (accel != null) {
            sensorManager.registerListener(this, accel, SensorManager.SENSOR_DELAY_GAME);
        }
        refresh();
        ui.removeCallbacks(ticker);
        ui.post(ticker);
        ui.postDelayed(new Runnable() {
            @Override
            public void run() {
                maybeShowPending();
            }
        }, 700);
    }

    @Override
    protected void onPause() {
        super.onPause();
        UiBridge.setSink(null);
        ui.removeCallbacks(ticker);
        if (sensorManager != null) {
            try {
                sensorManager.unregisterListener(this);
            } catch (Exception ignore) {
            }
        }
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event == null || event.sensor == null) return;
        if (event.sensor.getType() != Sensor.TYPE_ACCELEROMETER) return;
        float ax = event.values[0], ay = event.values[1], az = event.values[2];
        liveG = (float) (Math.sqrt(ax * ax + ay * ay + az * az) / DropDetector.G);
        preview.onAccel(event.timestamp / 1000000L, ax, ay, az);
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }

    // ---------------------------------------------------------------- UiBridge

    @Override
    public void onFallDetected(final DropDetector.FallEvent event, final boolean pending, final String pendingId) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (pending) {
                    showConfirmDialog(pendingId, event.peakG, event.dropHeightM, event.impactOnly);
                } else {
                    Toast.makeText(MainActivity.this,
                            "已记录：第 " + AppState.count(MainActivity.this) + " 次",
                            Toast.LENGTH_SHORT).show();
                }
                refresh();
            }
        });
    }

    @Override
    public void onCountChanged(int count) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                refresh();
            }
        });
    }

    @Override
    public void onPendingChanged(int pendingCount) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                refresh();
            }
        });
    }
}
