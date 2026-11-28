package com.yg.dropcounter;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * 确认模式的"后台弹窗"：App 不在前台时，用悬浮窗在屏幕顶部弹一张确认卡片。
 * 需要「显示在其他应用上层」权限；没授权就自动退回通知栏确认。
 */
public final class OverlayPrompt {

    private static final Handler H = new Handler(Looper.getMainLooper());
    private static View card;
    private static WindowManager wm;

    private static final Runnable AUTO_DISMISS = new Runnable() {
        @Override
        public void run() {
            dismiss();
        }
    };

    private OverlayPrompt() {
    }

    public static boolean canShow(Context c) {
        if (Build.VERSION.SDK_INT >= 23) {
            try {
                return Settings.canDrawOverlays(c);
            } catch (Exception e) {
                return false;
            }
        }
        return true;
    }

    public static void show(final Context ctx, final String id, final DropDetector.FallEvent event) {
        if (!canShow(ctx)) return;
        final Context app = ctx.getApplicationContext();
        H.post(new Runnable() {
            @Override
            public void run() {
                try {
                    build(app, id, event);
                } catch (Exception ignore) {
                    dismiss();
                }
            }
        });
    }

    private static int dp(Context c, int v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    private static void build(Context c, final String id, DropDetector.FallEvent e) {
        dismiss();

        WindowManager w = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
        if (w == null) return;
        wm = w;

        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = dp(c, 16);
        box.setPadding(p, p, p, dp(c, 10));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setCornerRadius(dp(c, 16));
        bg.setStroke(dp(c, 1), 0xFFD9E1EE);
        box.setBackground(bg);
        box.setElevation(dp(c, 8));

        TextView title = new TextView(c);
        title.setText("刚才是摔了吗？");
        title.setTextSize(18f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(0xFF16202B);
        box.addView(title);

        TextView body = new TextView(c);
        String detail = e.impactOnly
                ? "检测到强撞击（没有自由落体）"
                : String.format(Locale.CHINA, "冲击峰值 %.1fg，下落约 %.2f m", e.peakG, e.dropHeightM);
        body.setText(detail + "\n确认后累计：" + (AppState.count(c) + 1) + " 次");
        body.setTextSize(13f);
        body.setTextColor(0xFF66707E);
        body.setPadding(0, dp(c, 6), 0, dp(c, 12));
        box.addView(body);

        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);

        Button no = new Button(c);
        no.setText("不是");
        no.setAllCaps(false);
        Button yes = new Button(c);
        yes.setText("是，+1");
        yes.setAllCaps(false);
        yes.setTextColor(Color.WHITE);

        GradientDrawable yesBg = new GradientDrawable();
        yesBg.setColor(0xFF2F6FED);
        yesBg.setCornerRadius(dp(c, 10));
        yes.setBackground(yesBg);

        LinearLayout.LayoutParams lpNo = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lpNo.rightMargin = dp(c, 8);
        LinearLayout.LayoutParams lpYes = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(no, lpNo);
        row.addView(yes, lpYes);
        box.addView(row);

        no.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dismiss();
                ConfirmReceiver.resolve(v.getContext(), id, false);
            }
        });
        yes.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dismiss();
                ConfirmReceiver.resolve(v.getContext(), id, true);
            }
        });

        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        int screenW = c.getResources().getDisplayMetrics().widthPixels;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                Math.max(dp(c, 240), screenW - dp(c, 32)),
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.y = dp(c, 64);

        wm.addView(box, lp);
        card = box;
        H.removeCallbacks(AUTO_DISMISS);
        H.postDelayed(AUTO_DISMISS, 25000L);
    }

    public static void dismiss() {
        H.removeCallbacks(AUTO_DISMISS);
        View v = card;
        card = null;
        if (v != null && wm != null) {
            try {
                wm.removeViewImmediate(v);
            } catch (Exception ignore) {
            }
        }
    }
}
