package dev.lyricpatch.probe;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Space;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Plain-Android settings screen for the LyricPatch Xposed module.
 *
 * The UI is built in code on purpose: the module APK has no AppCompat or other
 * UI dependencies, keeping the install footprint and build reproducible.
 */
public final class SettingsActivity extends Activity {
    private static final int BG = 0xFF0B0C0F;
    private static final int PANEL = 0xFF14171D;
    private static final int PANEL_STROKE = 0xFF232730;
    private static final int FIELD = 0xFF14161B;
    private static final int TEXT = 0xFFF1F2F4;
    private static final int TEXT_SOFT = 0xFFB6BAC3;
    private static final int TEXT_MUTED = 0xFF7E8590;
    private static final int TEXT_FAINT = 0xFF5D636E;
    private static final int WHITE = 0xFFFFFFFF;
    private static final int BLACK = 0xFF0B0C0F;
    private static final int DIVIDER = 0x14FFFFFF;
    private static final int ACCENT = 0xFF7DD3FC;
    private static final int TRACK_ON = 0xFF3B82F6;
    private static final int TRACK_OFF = 0xFF2A2E36;

    private Switch enabledSwitch;
    private Switch lyriconSwitch;
    private Switch debugSwitch;
    private Switch reportSwitch;
    private Switch toastSwitch;
    private EditText reportUrlEdit;
    private LinearLayout reportUrlContainer;
    private ValueAnimator reportUrlAnimator;
    private boolean reportUrlExpanded;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        configureWindow();
        makePrefsWorldReadable();

        SharedPreferences prefs = getSharedPreferences(SettingsKeys.PREFS_NAME, Context.MODE_PRIVATE);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(24), dp(16), dp(24), dp(36));
        scroll.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (Build.VERSION.SDK_INT >= 30) {
            scroll.setOnApplyWindowInsetsListener((view, insets) -> {
                int[] bars = Api30.bars(insets);
                view.setPadding(0, bars[0], 0, bars[1]);
                return insets;
            });
        }

        content.addView(pill("LSPOSED MODULE"));
        content.addView(space(18));
        content.addView(text("歌词补全", 30, TEXT, Typeface.BOLD, 0.01f));
        content.addView(space(5));
        content.addView(text("网易云音乐 · 本地歌词补全", 14, TEXT_MUTED, Typeface.NORMAL, 0.01f));
        content.addView(space(24));

        content.addView(sectionLabel("总开关"));
        content.addView(space(8));

        LinearLayout masterPanel = new LinearLayout(this);
        masterPanel.setOrientation(LinearLayout.VERTICAL);
        masterPanel.setBackground(rounded(PANEL, 18, PANEL_STROKE, 1));

        enabledSwitch = makeSwitch();
        enabledSwitch.setChecked(prefs.getBoolean(SettingsKeys.KEY_ENABLED, true));
        addToggleRow(masterPanel,
                "启用自动补全",
                "关闭后本模块不介入歌词加载",
                enabledSwitch,
                false);
        content.addView(masterPanel);
        content.addView(space(20));

        content.addView(buildStatusPanel());
        content.addView(space(28));

        content.addView(sectionLabel("补全策略"));
        content.addView(space(8));
        content.addView(text(
                "只在官方歌词缺失、纯文本或不滚动时请求社区源；已有普通滚动或逐字歌词时保持官方内容。"
                        + " 社区歌词只写入本机，不会上传你的播放记录。"
                        + " 补全或上报成功会弹出 Toast 并写入运行日志。",
                13, TEXT_SOFT, Typeface.NORMAL, 0.015f));
        content.addView(space(22));

        content.addView(sectionLabel("开关"));
        content.addView(space(8));

        LinearLayout switchPanel = new LinearLayout(this);
        switchPanel.setOrientation(LinearLayout.VERTICAL);
        switchPanel.setBackground(rounded(PANEL, 18, PANEL_STROKE, 1));

        lyriconSwitch = makeSwitch();
        lyriconSwitch.setChecked(prefs.getBoolean(SettingsKeys.KEY_WRITE_LYRICON, false));
        addToggleRow(switchPanel,
                "同时写入词幕文件",
                "向 LyriconDownload/<音乐ID> 写入一份，供词幕状态栏歌词使用",
                lyriconSwitch,
                false);

        debugSwitch = makeSwitch();
        debugSwitch.setChecked(prefs.getBoolean(SettingsKeys.KEY_DEBUG_LOG, false));
        addToggleRow(switchPanel,
                "诊断日志",
                "详细诊断写入 files/LyricPatch/logs/lyricpatch.log；关键运行事件始终记录",
                debugSwitch,
                true);

        reportSwitch = makeSwitch();
        reportSwitch.setChecked(prefs.getBoolean(SettingsKeys.KEY_AUTO_REPORT, false));
        addToggleRow(switchPanel,
                "自动上报缺失歌词",
                "社区查无结果时上报音乐 ID，等待社区补全；不含账号与播放记录",
                reportSwitch,
                true);

        toastSwitch = makeSwitch();
        toastSwitch.setChecked(prefs.getBoolean(SettingsKeys.KEY_TOAST_FEEDBACK, true));
        addToggleRow(switchPanel,
                "运行提示（Toast）",
                "补全或上报成功时弹出短提示",
                toastSwitch,
                true);
        content.addView(switchPanel);
        content.addView(space(28));

        content.addView(sectionLabel("社区歌词"));
        content.addView(space(8));
        content.addView(text(
                "社区歌词固定来自 GitHub 上的 LyricComplete 仓库（经 Worker 自定义域读取），无需设置：",
                13, TEXT_SOFT, Typeface.NORMAL, 0.015f));
        content.addView(space(5));

        TextView sourcePath = text(
                SettingsKeys.DEFAULT_SOURCE_URL, 11, TEXT_SOFT, Typeface.NORMAL, 0f);
        sourcePath.setTypeface(Typeface.MONOSPACE);
        sourcePath.setTextIsSelectable(true);
        content.addView(sourcePath);
        content.addView(space(14));

        content.addView(text(
                "本地优先目录（存在即命中）：",
                12, TEXT_MUTED, Typeface.NORMAL, 0.01f));
        content.addView(space(5));

        TextView path = text(
                "/storage/emulated/0/Android/data/com.netease.cloudmusic/files/\n"
                        + "LyricPatch/community/<音乐ID>.lrc",
                11, TEXT_SOFT, Typeface.NORMAL, 0f);
        path.setTypeface(Typeface.MONOSPACE);
        path.setTextIsSelectable(true);
        content.addView(path);

        reportUrlContainer = new LinearLayout(this);
        reportUrlContainer.setOrientation(LinearLayout.VERTICAL);
        reportUrlContainer.addView(space(22));
        reportUrlContainer.addView(text("上报地址（可选）", 13, TEXT_SOFT, Typeface.NORMAL, 0.01f));
        reportUrlContainer.addView(space(8));

        reportUrlEdit = new EditText(this);
        reportUrlEdit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        reportUrlEdit.setTextColor(TEXT);
        reportUrlEdit.setHintTextColor(TEXT_FAINT);
        reportUrlEdit.setHint(SettingsKeys.DEFAULT_REPORT_URL);
        reportUrlEdit.setSingleLine(true);
        reportUrlEdit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        reportUrlEdit.setBackground(rounded(FIELD, 12, PANEL_STROKE, 1));
        reportUrlEdit.setPadding(dp(14), dp(12), dp(14), dp(12));
        reportUrlEdit.setText(SettingsKeys.migrateLegacyReportUrl(
                prefs.getString(SettingsKeys.KEY_REPORT_URL, SettingsKeys.DEFAULT_REPORT_URL)));
        reportUrlContainer.addView(reportUrlEdit, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        reportUrlContainer.addView(space(8));
        reportUrlContainer.addView(text(
                "社区查无结果时向此地址 POST 音乐 ID；留空则不上报。",
                12, TEXT_MUTED, Typeface.NORMAL, 0.01f));
        reportUrlExpanded = reportSwitch.isChecked();
        reportUrlContainer.setVisibility(reportUrlExpanded ? View.VISIBLE : View.GONE);
        reportSwitch.setOnCheckedChangeListener((buttonView, isChecked) ->
                animateReportUrl(isChecked, true));
        content.addView(reportUrlContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        content.addView(space(30));

        Button save = new Button(this);
        save.setAllCaps(false);
        save.setText("保存设置");
        save.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        save.setTextColor(BLACK);
        save.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        save.setBackground(rounded(0xFFF3F4F6, 14, 0, 0));
        save.setStateListAnimator(null);
        save.setMinHeight(0);
        save.setMinimumHeight(0);
        save.setPadding(dp(16), dp(14), dp(16), dp(14));
        save.setOnClickListener(v -> saveSettings());
        content.addView(save, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        content.addView(space(12));

        Button lsposed = new Button(this);
        lsposed.setAllCaps(false);
        lsposed.setText("打开 LSPosed");
        lsposed.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        lsposed.setTextColor(TEXT_SOFT);
        lsposed.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        lsposed.setBackground(rounded(0x00000000, 14, 0xFF2B2F37, 1));
        lsposed.setStateListAnimator(null);
        lsposed.setMinHeight(0);
        lsposed.setMinimumHeight(0);
        lsposed.setPadding(dp(16), dp(13), dp(16), dp(13));
        lsposed.setOnClickListener(v -> openLsposed());
        content.addView(lsposed, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        content.addView(space(28));
        content.addView(text("版本 " + versionName() + " · 设置仅保存在本机",
                11, TEXT_FAINT, Typeface.NORMAL, 0.03f));

        setContentView(scroll);

        if (Build.VERSION.SDK_INT >= 30) {
            scroll.post(scroll::requestApplyInsets);
        }
    }

    private LinearLayout buildStatusPanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(18), dp(16), dp(18), dp(16));
        panel.setBackground(rounded(PANEL, 18, PANEL_STROKE, 1));

        LinearLayout heading = new LinearLayout(this);
        heading.setOrientation(LinearLayout.HORIZONTAL);
        heading.setGravity(Gravity.CENTER_VERTICAL);

        View dot = new View(this);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(ACCENT);
        dot.setBackground(dotBg);
        heading.addView(dot, new LinearLayout.LayoutParams(dp(7), dp(7)));

        TextView title = text("使用前确认", 14, TEXT, Typeface.BOLD, 0.01f);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleLp.leftMargin = dp(9);
        heading.addView(title, titleLp);
        panel.addView(heading);

        panel.addView(space(10));
        TextView body = text(
                "在 LSPosed 中启用本模块，并勾选「网易云音乐」"
                        + "（com.netease.cloudmusic）作用域。\n"
                        + "修改设置后，请强行停止并重新打开网易云音乐。",
                13, TEXT_SOFT, Typeface.NORMAL, 0.015f);
        body.setLineSpacing(dp(3), 1f);
        panel.addView(body);
        return panel;
    }

    private void addToggleRow(LinearLayout parent, String title, String subtitle,
                              Switch control, boolean dividerAbove) {
        if (dividerAbove) {
            View divider = new View(this);
            divider.setBackgroundColor(DIVIDER);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
            dlp.leftMargin = dp(16);
            dlp.rightMargin = dp(16);
            parent.addView(divider, dlp);
        }

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(14), dp(14), dp(14));

        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.addView(text(title, 15, TEXT, Typeface.NORMAL, 0.01f));
        labels.addView(space(3));
        labels.addView(text(subtitle, 12, TEXT_MUTED, Typeface.NORMAL, 0.01f));

        LinearLayout.LayoutParams labelsLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(labels, labelsLp);

        LinearLayout.LayoutParams switchLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        switchLp.leftMargin = dp(14);
        row.addView(control, switchLp);

        parent.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private Switch makeSwitch() {
        Switch sw = new Switch(this);
        sw.setShowText(false);
        sw.setSplitTrack(false);
        sw.setThumbTintList(new ColorStateList(
                new int[][]{
                        new int[]{android.R.attr.state_checked},
                        new int[]{}
                },
                new int[]{WHITE, 0xFF8A909B}));
        sw.setTrackTintList(new ColorStateList(
                new int[][]{
                        new int[]{android.R.attr.state_checked},
                        new int[]{}
                },
                new int[]{TRACK_ON, TRACK_OFF}));
        return sw;
    }

    private TextView pill(String label) {
        TextView pill = text(label, 10, 0xFF9AA1AE, Typeface.BOLD, 0.16f);
        pill.setPadding(dp(10), dp(5), dp(10), dp(5));
        pill.setBackground(rounded(0xFF12151A, 20, 0xFF2A2F38, 1));
        return pill;
    }

    private TextView sectionLabel(String label) {
        return text(label, 12, TEXT_MUTED, Typeface.BOLD, 0.12f);
    }

    private TextView text(String value, float sizeSp, int color, int style, float letterSpacing) {
        TextView tv = new TextView(this);
        tv.setText(value);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        tv.setTextColor(color);
        tv.setTypeface(Typeface.create("sans-serif", style));
        if (letterSpacing != 0f) {
            tv.setLetterSpacing(letterSpacing);
        }
        tv.setIncludeFontPadding(false);
        return tv;
    }

    private Space space(int dp) {
        Space s = new Space(this);
        s.setLayoutParams(new LinearLayout.LayoutParams(1, dp(dp)));
        return s;
    }

    private GradientDrawable rounded(int fill, int radiusDp, int strokeColor, int strokeDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0 && strokeDp > 0) {
            d.setStroke(dp(strokeDp), strokeColor);
        }
        return d;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void saveSettings() {
        SharedPreferences.Editor editor = getSharedPreferences(SettingsKeys.PREFS_NAME, Context.MODE_PRIVATE).edit();
        editor.putBoolean(SettingsKeys.KEY_ENABLED, enabledSwitch.isChecked());
        editor.putBoolean(SettingsKeys.KEY_WRITE_LYRICON, lyriconSwitch.isChecked());
        editor.putBoolean(SettingsKeys.KEY_DEBUG_LOG, debugSwitch.isChecked());
        editor.putBoolean(SettingsKeys.KEY_AUTO_REPORT, reportSwitch.isChecked());
        editor.putBoolean(SettingsKeys.KEY_TOAST_FEEDBACK, toastSwitch.isChecked());
        editor.putString(SettingsKeys.KEY_REPORT_URL, reportUrlEdit.getText().toString().trim());
        editor.commit();
        makePrefsWorldReadable();
        Toast.makeText(this, "已保存，重新打开网易云后生效", Toast.LENGTH_SHORT).show();
    }

    /** Height + fade animation for the report URL block, shown only when auto report is on. */
    private void animateReportUrl(boolean expand, boolean animate) {
        if (reportUrlContainer == null || reportUrlExpanded == expand) {
            return;
        }
        reportUrlExpanded = expand;
        if (reportUrlAnimator != null) {
            ValueAnimator previous = reportUrlAnimator;
            reportUrlAnimator = null;
            previous.cancel();
        }

        final ViewGroup.LayoutParams params = reportUrlContainer.getLayoutParams();
        if (params == null) {
            reportUrlContainer.setVisibility(expand ? View.VISIBLE : View.GONE);
            return;
        }
        if (!animate) {
            params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            reportUrlContainer.setAlpha(1f);
            reportUrlContainer.setVisibility(expand ? View.VISIBLE : View.GONE);
            reportUrlContainer.requestLayout();
            return;
        }

        final int startHeight;
        final int targetHeight;
        if (expand) {
            int width = reportUrlContainer.getWidth();
            if (width <= 0) {
                width = getResources().getDisplayMetrics().widthPixels - dp(48);
            }
            reportUrlContainer.measure(
                    View.MeasureSpec.makeMeasureSpec(Math.max(0, width), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            targetHeight = reportUrlContainer.getMeasuredHeight();
            startHeight = reportUrlContainer.getVisibility() == View.VISIBLE
                    ? reportUrlContainer.getHeight() : 0;
            params.height = startHeight;
            reportUrlContainer.setVisibility(View.VISIBLE);
        } else {
            startHeight = reportUrlContainer.getHeight();
            targetHeight = 0;
        }

        if (startHeight == targetHeight) {
            params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            reportUrlContainer.setAlpha(1f);
            reportUrlContainer.setVisibility(expand ? View.VISIBLE : View.GONE);
            reportUrlContainer.requestLayout();
            return;
        }

        final ValueAnimator animator = ValueAnimator.ofInt(startHeight, targetHeight);
        reportUrlAnimator = animator;
        animator.setDuration(240L);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(animation -> {
            float fraction = animation.getAnimatedFraction();
            params.height = (Integer) animation.getAnimatedValue();
            reportUrlContainer.setAlpha(expand
                    ? Math.min(1f, fraction * 1.4f)
                    : Math.max(0f, 1f - fraction * 1.2f));
            reportUrlContainer.requestLayout();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (reportUrlAnimator != animation) {
                    return;
                }
                reportUrlAnimator = null;
                params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                reportUrlContainer.setAlpha(1f);
                reportUrlContainer.setVisibility(expand ? View.VISIBLE : View.GONE);
                reportUrlContainer.requestLayout();
            }
        });
        animator.start();
    }

    /**
     * LSPosed keeps module preferences outside the module's data dir, so the
     * target app can only read them after the file is made world-readable.
     * Android resets the mode on every save, so call this after each commit.
     */
    private void makePrefsWorldReadable() {
        try {
            SharedPreferences prefs =
                    getSharedPreferences(SettingsKeys.PREFS_NAME, Context.MODE_PRIVATE);
            java.io.File file = null;
            try {
                java.lang.reflect.Field field = prefs.getClass().getDeclaredField("mFile");
                field.setAccessible(true);
                Object value = field.get(prefs);
                if (value instanceof java.io.File) {
                    file = (java.io.File) value;
                }
            } catch (Throwable ignored) {
                for (java.lang.reflect.Field field : prefs.getClass().getDeclaredFields()) {
                    if (field.getType() == java.io.File.class) {
                        field.setAccessible(true);
                        Object value = field.get(prefs);
                        if (value instanceof java.io.File) {
                            file = (java.io.File) value;
                            break;
                        }
                    }
                }
            }
            if (file != null) {
                file.setReadable(true, false);
                java.io.File dir = file.getParentFile();
                if (dir != null) {
                    dir.setReadable(true, false);
                    dir.setExecutable(true, false);
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            java.io.File direct = new java.io.File(
                    new java.io.File(getApplicationInfo().dataDir, "shared_prefs"),
                    SettingsKeys.PREFS_NAME + ".xml");
            if (direct.isFile()) {
                direct.setReadable(true, false);
                java.io.File dir = direct.getParentFile();
                if (dir != null) {
                    dir.setReadable(true, false);
                    dir.setExecutable(true, false);
                }
            }
        } catch (Throwable ignored) {
        }
        // The Xposed API classes are compile-time stubs and are not packaged in
        // the APK, so only call XSharedPreferences reflectively when present.
        try {
            Class<?> cls = Class.forName("de.robv.android.xposed.XSharedPreferences");
            Object prefs = cls.getConstructor(String.class, String.class)
                    .newInstance(getPackageName(), SettingsKeys.PREFS_NAME);
            cls.getMethod("makeWorldReadable").invoke(prefs);
        } catch (Throwable ignored) {
        }
    }

    private void openLsposed() {
        try {
            Intent intent = getPackageManager().getLaunchIntentForPackage("org.lsposed.manager");
            if (intent == null) {
                Toast.makeText(this, "未找到 LSPosed 管理器", Toast.LENGTH_SHORT).show();
                return;
            }
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "未找到 LSPosed 管理器", Toast.LENGTH_SHORT).show();
        }
    }

    private String versionName() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (info.versionName != null && !info.versionName.isEmpty()) {
                return info.versionName;
            }
        } catch (Exception ignored) {
        }
        return "0.2.9";
    }

    private void configureWindow() {
        Window window = getWindow();
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        window.setBackgroundDrawable(new ColorDrawable(BG));
        window.getDecorView().setBackgroundColor(BG);

        if (Build.VERSION.SDK_INT >= 30) {
            Api30.configure(window);
        } else {
            window.setStatusBarColor(BG);
            window.setNavigationBarColor(BG);
            window.getDecorView().setSystemUiVisibility(0);
            if (Build.VERSION.SDK_INT >= 29) {
                Api29.setContrast(window);
            }
        }
        window.setNavigationBarDividerColor(BG);
    }

    private static final class Api29 {
        static void setContrast(Window window) {
            window.setNavigationBarContrastEnforced(false);
        }
    }

    private static final class Api30 {
        static void configure(Window window) {
            window.setDecorFitsSystemWindows(false);
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(Color.TRANSPARENT);
            window.setNavigationBarContrastEnforced(false);
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                controller.setSystemBarsAppearance(0,
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
            }
        }

        static int[] bars(WindowInsets windowInsets) {
            Insets insets = windowInsets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            return new int[]{insets.top, insets.bottom};
        }
    }
}
