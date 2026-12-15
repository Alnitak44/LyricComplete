package dev.lyricpatch.probe;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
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
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Space;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Plain-Android settings screen for the LyricPatch Xposed module.
 *
 * The UI is built in code on purpose: the module APK has no AppCompat or other
 * UI dependencies, keeping the install footprint and build reproducible.
 */
public final class SettingsActivity extends Activity {
    private static final int BG = 0xFF08090C;
    private static final int SURFACE = 0xFF101218;
    private static final int SURFACE_2 = 0xFF161A22;
    private static final int SURFACE_3 = 0xFF1C212B;
    private static final int LINE = 0xFF222733;
    private static final int LINE_STRONG = 0xFF2F3543;
    private static final int TEXT = 0xFFF2F4F7;
    private static final int TEXT_2 = 0xFFA9B0BD;
    private static final int TEXT_3 = 0xFF6C7380;
    private static final int ACCENT = 0xFFFF5A4F;
    private static final int ACCENT_SOFT = 0x24FF5A4F;
    private static final int ACCENT_TEXT = 0xFFFF8D85;
    private static final int OK = 0xFF3DDC97;
    private static final int DIVIDER = 0x10FFFFFF;
    private static final int MASTER_START = 0xFF2B1517;
    private static final int MASTER_END = 0xFF13161D;

    private ToggleSwitch enabledSwitch;
    private ToggleSwitch lyriconSwitch;
    private ToggleSwitch debugSwitch;
    private ToggleSwitch reportSwitch;
    private ToggleSwitch toastSwitch;
    private EditText reportUrlEdit;
    private LinearLayout reportUrlContainer;
    private TextView masterState;
    private TextView dirtyHint;
    private ImageView advancedArrow;
    private LinearLayout advancedBody;
    private ValueAnimator reportUrlAnimator;
    private ValueAnimator advancedAnimator;
    private boolean reportUrlExpanded;
    private boolean advancedExpanded;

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
        content.setPadding(dp(20), dp(16), dp(20), dp(36));
        scroll.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (Build.VERSION.SDK_INT >= 30) {
            scroll.setOnApplyWindowInsetsListener((view, insets) -> {
                int[] bars = Api30.bars(insets);
                view.setPadding(0, bars[0], 0, bars[1]);
                return insets;
            });
        }

        content.addView(buildHeader());
        content.addView(space(22));
        content.addView(buildMasterCard(prefs));
        content.addView(space(14));
        content.addView(buildStepsCard());
        content.addView(space(26));

        content.addView(sectionLabel("功能"));
        content.addView(space(8));
        content.addView(buildFeatureCard(prefs));
        content.addView(space(26));

        content.addView(sectionLabel("工作方式"));
        content.addView(space(8));
        content.addView(buildModeCard());
        content.addView(space(26));

        content.addView(sectionLabel("高级"));
        content.addView(space(8));
        content.addView(buildAdvancedCard());
        content.addView(space(26));

        dirtyHint = text("有未保存的修改", 12, ACCENT_TEXT, Typeface.NORMAL, 0f);
        dirtyHint.setGravity(Gravity.CENTER);
        dirtyHint.setVisibility(View.GONE);
        content.addView(dirtyHint, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        View save = actionButton("保存设置", true);
        save.setOnClickListener(v -> saveSettings());
        content.addView(save, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));
        content.addView(space(10));

        View lsposed = actionButton("打开 LSPosed", false);
        lsposed.setOnClickListener(v -> openLsposed());
        content.addView(lsposed, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));

        content.addView(space(24));
        TextView footer = text("版本 " + versionName() + " · 设置仅保存在本机",
                11, TEXT_3, Typeface.NORMAL, 0.02f);
        footer.setGravity(Gravity.CENTER);
        content.addView(footer);

        setContentView(scroll);

        if (Build.VERSION.SDK_INT >= 30) {
            scroll.post(scroll::requestApplyInsets);
        }
    }

    private LinearLayout buildHeader() {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_note);
        logo.setColorFilter(0xFFFFFFFF);
        logo.setPadding(dp(14), dp(14), dp(14), dp(14));
        GradientDrawable logoBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, new int[]{0xFFFF6A5E, 0xFFC8372F});
        logoBg.setCornerRadius(dp(16));
        logo.setBackground(logoBg);
        row.addView(logo, new LinearLayout.LayoutParams(dp(56), dp(56)));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(text("歌词补全", 25, TEXT, Typeface.BOLD, 0f));
        titles.addView(space(2));
        titles.addView(text("网易云音乐 · 社区歌词补全", 13, TEXT_3, Typeface.NORMAL, 0f));
        LinearLayout.LayoutParams titlesLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titlesLp.leftMargin = dp(14);
        row.addView(titles, titlesLp);
        header.addView(row);

        header.addView(space(14));

        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.addView(chip("LSPosed 模块"));
        chips.addView(spaceHorizontal(8));
        chips.addView(chip("v" + versionName()));
        header.addView(chips);
        return header;
    }

    private LinearLayout buildMasterCard(SharedPreferences prefs) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(18), dp(18), dp(18), dp(18));

        GradientDrawable background = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, new int[]{MASTER_START, MASTER_END});
        background.setCornerRadius(dp(22));
        background.setStroke(dp(1), 0x61FF5A4F);
        card.setBackground(background);

        card.addView(iconTile(R.drawable.ic_bolt, ACCENT_SOFT, ACCENT, 44, 14));

        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.addView(text("自动补全", 18, TEXT, Typeface.BOLD, 0f));
        labels.addView(space(2));
        masterState = text("", 13, 0xFFFFB4AE, Typeface.NORMAL, 0f);
        labels.addView(masterState);
        LinearLayout.LayoutParams labelsLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        labelsLp.leftMargin = dp(14);
        labelsLp.rightMargin = dp(14);
        card.addView(labels, labelsLp);

        enabledSwitch = new ToggleSwitch(this);
        enabledSwitch.setChecked(prefs.getBoolean(SettingsKeys.KEY_ENABLED, true));
        enabledSwitch.setOnCheckedChangeListener((button, isChecked) -> {
            updateMasterState();
            markDirty();
        });
        card.addView(enabledSwitch);
        updateMasterState();
        return card;
    }

    private LinearLayout buildStepsCard() {
        LinearLayout card = card();
        card.setPadding(dp(18), dp(16), dp(18), dp(16));
        card.addView(text("使用前确认", 13, TEXT_2, Typeface.BOLD, 0f));
        card.addView(space(10));
        card.addView(stepRow("1", "在 LSPosed 中启用本模块，并勾选「网易云音乐」作用域"));
        card.addView(space(10));
        card.addView(stepRow("2", "修改设置后，强行停止并重新打开网易云音乐"));
        return card;
    }

    private LinearLayout buildFeatureCard(SharedPreferences prefs) {
        LinearLayout card = card();

        lyriconSwitch = new ToggleSwitch(this);
        lyriconSwitch.setChecked(prefs.getBoolean(SettingsKeys.KEY_WRITE_LYRICON, false));
        addToggleRow(card, R.drawable.ic_lyricon,
                "同时写入词幕文件",
                "额外生成一份歌词，供词幕状态栏歌词使用",
                lyriconSwitch, false);

        debugSwitch = new ToggleSwitch(this);
        debugSwitch.setChecked(prefs.getBoolean(SettingsKeys.KEY_DEBUG_LOG, false));
        addToggleRow(card, R.drawable.ic_log,
                "诊断日志",
                "记录更详细的运行细节，关键事件始终记录",
                debugSwitch, true);

        reportSwitch = new ToggleSwitch(this);
        reportSwitch.setChecked(prefs.getBoolean(SettingsKeys.KEY_AUTO_REPORT, false));
        addToggleRow(card, R.drawable.ic_report,
                "自动上报缺失歌词",
                "社区也没有时上报音乐 ID，等待社区补全",
                reportSwitch, true);

        reportUrlContainer = new LinearLayout(this);
        reportUrlContainer.setOrientation(LinearLayout.VERTICAL);
        reportUrlContainer.setPadding(dp(16), 0, dp(16), dp(14));
        reportUrlContainer.addView(text("上报地址", 12, TEXT_2, Typeface.NORMAL, 0f));
        reportUrlContainer.addView(space(6));

        reportUrlEdit = new EditText(this);
        reportUrlEdit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        reportUrlEdit.setTextColor(TEXT);
        reportUrlEdit.setHintTextColor(TEXT_3);
        reportUrlEdit.setHint(SettingsKeys.DEFAULT_REPORT_URL);
        reportUrlEdit.setSingleLine(true);
        reportUrlEdit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        reportUrlEdit.setTypeface(Typeface.MONOSPACE);
        reportUrlEdit.setBackground(rounded(SURFACE_2, 12, LINE, 1));
        reportUrlEdit.setPadding(dp(14), dp(12), dp(14), dp(12));
        reportUrlEdit.setText(SettingsKeys.migrateLegacyReportUrl(
                prefs.getString(SettingsKeys.KEY_REPORT_URL, SettingsKeys.DEFAULT_REPORT_URL)));
        reportUrlEdit.addTextChangedListener(new SimpleWatcher(this::markDirty));
        reportUrlContainer.addView(reportUrlEdit, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        reportUrlContainer.addView(space(6));
        reportUrlContainer.addView(text(
                "只发送音乐 ID 和客户端版本，不含账号与播放记录；留空则不上报。",
                12, TEXT_3, Typeface.NORMAL, 0f));
        reportUrlExpanded = reportSwitch.isChecked();
        reportUrlContainer.setVisibility(reportUrlExpanded ? View.VISIBLE : View.GONE);
        reportSwitch.setOnCheckedChangeListener((button, isChecked) -> {
            animateSection(reportUrlContainer, isChecked, true);
            markDirty();
        });
        card.addView(reportUrlContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        toastSwitch = new ToggleSwitch(this);
        toastSwitch.setChecked(prefs.getBoolean(SettingsKeys.KEY_TOAST_FEEDBACK, true));
        addToggleRow(card, R.drawable.ic_toast,
                "运行提示",
                "补全或上报成功时弹出短提示",
                toastSwitch, true);
        return card;
    }

    private LinearLayout buildModeCard() {
        LinearLayout card = card();
        card.setPadding(dp(16), dp(6), dp(16), dp(6));
        addModeRow(card, 0xFF8B93A1, "官方逐字歌词", "保持官方", 0xFF1C212B, TEXT_2, false);
        addModeRow(card, 0xFF8B93A1, "官方滚动歌词", "保持官方", 0xFF1C212B, TEXT_2, true);
        addModeRow(card, ACCENT, "无歌词 / 不滚动", "查询社区", ACCENT_SOFT, ACCENT_TEXT, true);
        addModeRow(card, OK, "纯音乐", "跳过", 0x0DFFFFFF, TEXT_3, true);
        return card;
    }

    private LinearLayout buildAdvancedCard() {
        LinearLayout card = card();

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(16), dp(14), dp(16), dp(14));
        head.setClickable(true);
        head.setFocusable(true);
        head.addView(iconTile(R.drawable.ic_code, SURFACE_2, TEXT_2, 36, 11));

        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.addView(text("数据来源与目录", 15, TEXT, Typeface.NORMAL, 0f));
        labels.addView(space(2));
        labels.addView(text("社区源地址、本地优先目录", 12.5f, TEXT_3, Typeface.NORMAL, 0f));
        LinearLayout.LayoutParams labelsLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        labelsLp.leftMargin = dp(14);
        labelsLp.rightMargin = dp(12);
        head.addView(labels, labelsLp);

        advancedArrow = new ImageView(this);
        advancedArrow.setImageResource(R.drawable.ic_chevron_down);
        advancedArrow.setColorFilter(TEXT_3);
        head.addView(advancedArrow, new LinearLayout.LayoutParams(dp(18), dp(18)));
        card.addView(head);

        advancedBody = new LinearLayout(this);
        advancedBody.setOrientation(LinearLayout.VERTICAL);
        advancedBody.setPadding(dp(16), 0, dp(16), dp(16));
        advancedBody.addView(text("社区源（固定）", 12, TEXT_2, Typeface.NORMAL, 0f));
        advancedBody.addView(space(6));
        advancedBody.addView(codeBlock(SettingsKeys.DEFAULT_SOURCE_URL));
        advancedBody.addView(space(10));
        advancedBody.addView(text("本地优先目录（存在即命中）", 12, TEXT_2, Typeface.NORMAL, 0f));
        advancedBody.addView(space(6));
        advancedBody.addView(codeBlock("/storage/emulated/0/Android/data/com.netease.cloudmusic/files/"
                + "LyricPatch/community/<音乐ID>.lrc"));
        advancedBody.setVisibility(View.GONE);
        card.addView(advancedBody, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        head.setOnClickListener(v -> {
            advancedExpanded = !advancedExpanded;
            advancedArrow.animate().rotation(advancedExpanded ? 180f : 0f)
                    .setDuration(200L).start();
            animateSection(advancedBody, advancedExpanded, true);
        });
        return card;
    }

    private void addToggleRow(LinearLayout parent, int iconRes, String title, String subtitle,
                              ToggleSwitch control, boolean dividerAbove) {
        if (dividerAbove) {
            View divider = new View(this);
            divider.setBackgroundColor(DIVIDER);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
            parent.addView(divider, dlp);
        }

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(14), dp(16), dp(14));
        row.addView(iconTile(iconRes, SURFACE_2, TEXT_2, 36, 11));

        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.addView(text(title, 15, TEXT, Typeface.NORMAL, 0f));
        labels.addView(space(2));
        labels.addView(text(subtitle, 12.5f, TEXT_3, Typeface.NORMAL, 0f));
        LinearLayout.LayoutParams labelsLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        labelsLp.leftMargin = dp(14);
        labelsLp.rightMargin = dp(14);
        row.addView(labels, labelsLp);
        row.addView(control);
        control.setContentDescription(title);
        row.setOnClickListener(v -> control.toggle());

        control.setOnCheckedChangeListener((button, isChecked) -> markDirty());
        parent.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void addModeRow(LinearLayout parent, int dotColor, String name, String result,
                            int chipFill, int chipText, boolean dividerAbove) {
        if (dividerAbove) {
            View divider = new View(this);
            divider.setBackgroundColor(DIVIDER);
            parent.addView(divider, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        }
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(11), 0, dp(11));

        View dot = new View(this);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(dotColor);
        dot.setBackground(dotBg);
        row.addView(dot, new LinearLayout.LayoutParams(dp(8), dp(8)));

        TextView label = text(name, 14, TEXT, Typeface.NORMAL, 0f);
        LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        labelLp.leftMargin = dp(12);
        row.addView(label, labelLp);

        TextView chip = text(result, 12, chipText, Typeface.BOLD, 0f);
        chip.setPadding(dp(10), dp(3), dp(10), dp(3));
        chip.setBackground(rounded(chipFill, 20, 0, 0));
        row.addView(chip);
        parent.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private LinearLayout stepRow(String number, String body) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        TextView badge = text(number, 12, ACCENT_TEXT, Typeface.BOLD, 0f);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(rounded(ACCENT_SOFT, 11, 0, 0));
        row.addView(badge, new LinearLayout.LayoutParams(dp(22), dp(22)));

        TextView label = text(body, 13, TEXT_2, Typeface.NORMAL, 0f);
        LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        labelLp.leftMargin = dp(12);
        row.addView(label, labelLp);
        return row;
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(SURFACE, 20, LINE, 1));
        return card;
    }

    private ImageView iconTile(int iconRes, int fill, int tint, int sizeDp, int radiusDp) {
        ImageView icon = new ImageView(this);
        icon.setImageResource(iconRes);
        icon.setColorFilter(tint);
        int inner = dp(9);
        icon.setPadding(inner, inner, inner, inner);
        icon.setBackground(rounded(fill, radiusDp, 0, 0));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp));
        icon.setLayoutParams(lp);
        return icon;
    }

    private TextView codeBlock(String value) {
        TextView block = text(value, 12, TEXT, Typeface.NORMAL, 0f);
        block.setTypeface(Typeface.MONOSPACE);
        block.setTextIsSelectable(true);
        block.setBackground(rounded(SURFACE_2, 12, LINE, 1));
        block.setPadding(dp(14), dp(12), dp(14), dp(12));
        return block;
    }

    private TextView chip(String label) {
        TextView chip = text(label, 11, TEXT_2, Typeface.BOLD, 0f);
        chip.setPadding(dp(10), dp(4), dp(10), dp(4));
        chip.setBackground(rounded(SURFACE_2, 20, LINE_STRONG, 1));
        return chip;
    }

    private View actionButton(String label, boolean primary) {
        TextView button = new TextView(this);
        button.setText(label);
        button.setGravity(Gravity.CENTER);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, primary ? 16 : 14);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setTextColor(primary ? 0xFFFFFFFF : TEXT_2);
        button.setClickable(true);
        button.setFocusable(true);
        if (primary) {
            button.setBackground(rippleBackground(0x33FFFFFF, rounded(ACCENT, 16, 0, 0)));
        } else {
            button.setBackground(rippleBackground(0x1FFFFFFF,
                    rounded(0x00000000, 16, LINE_STRONG, 1)));
        }
        return button;
    }

    private android.graphics.drawable.RippleDrawable rippleBackground(
            int rippleColor, GradientDrawable content) {
        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.RECTANGLE);
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(dp(16));
        return new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(rippleColor), content, mask);
    }

    private TextView sectionLabel(String label) {
        TextView tv = text(label, 12, TEXT_3, Typeface.BOLD, 0.12f);
        tv.setPadding(dp(4), 0, 0, 0);
        return tv;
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

    private Space spaceHorizontal(int dp) {
        Space s = new Space(this);
        s.setLayoutParams(new LinearLayout.LayoutParams(dp(dp), 1));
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

    private void updateMasterState() {
        if (masterState == null || enabledSwitch == null) {
            return;
        }
        if (enabledSwitch.isChecked()) {
            masterState.setText("已启用 · 正在补全缺失歌词");
            masterState.setTextColor(0xFFFFB4AE);
        } else {
            masterState.setText("已停用 · 不介入歌词加载");
            masterState.setTextColor(TEXT_3);
        }
    }

    private void markDirty() {
        if (dirtyHint != null) {
            dirtyHint.setVisibility(View.VISIBLE);
        }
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
        dirtyHint.setVisibility(View.GONE);
        Toast.makeText(this, "已保存，重新打开网易云后生效", Toast.LENGTH_SHORT).show();
    }

    /** Height + fade animation for a collapsible block (report URL, advanced panel). */
    private void animateSection(final LinearLayout container, boolean expand, boolean animate) {
        if (container == null) {
            return;
        }
        final boolean isReport = container == reportUrlContainer;
        if (isReport) {
            if (reportUrlExpanded == expand) {
                return;
            }
            reportUrlExpanded = expand;
        }

        ValueAnimator running = isReport ? reportUrlAnimator : advancedAnimator;
        if (running != null) {
            if (isReport) {
                reportUrlAnimator = null;
            } else {
                advancedAnimator = null;
            }
            running.cancel();
        }

        final ViewGroup.LayoutParams params = container.getLayoutParams();
        if (params == null || !animate) {
            container.setVisibility(expand ? View.VISIBLE : View.GONE);
            return;
        }

        final int startHeight;
        final int targetHeight;
        if (expand) {
            int width = container.getWidth();
            if (width <= 0) {
                width = getResources().getDisplayMetrics().widthPixels - dp(40);
            }
            container.measure(
                    View.MeasureSpec.makeMeasureSpec(Math.max(0, width), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            targetHeight = container.getMeasuredHeight();
            startHeight = container.getVisibility() == View.VISIBLE ? container.getHeight() : 0;
            params.height = startHeight;
            container.setVisibility(View.VISIBLE);
        } else {
            startHeight = container.getHeight();
            targetHeight = 0;
        }

        if (startHeight == targetHeight) {
            params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            container.setAlpha(1f);
            container.setVisibility(expand ? View.VISIBLE : View.GONE);
            container.requestLayout();
            return;
        }

        final ValueAnimator animator = ValueAnimator.ofInt(startHeight, targetHeight);
        if (isReport) {
            reportUrlAnimator = animator;
        } else {
            advancedAnimator = animator;
        }
        animator.setDuration(240L);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(animation -> {
            float fraction = animation.getAnimatedFraction();
            params.height = (Integer) animation.getAnimatedValue();
            container.setAlpha(expand
                    ? Math.min(1f, fraction * 1.4f)
                    : Math.max(0f, 1f - fraction * 1.2f));
            container.requestLayout();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if ((isReport ? reportUrlAnimator : advancedAnimator) != animation) {
                    return;
                }
                if (isReport) {
                    reportUrlAnimator = null;
                } else {
                    advancedAnimator = null;
                }
                params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                container.setAlpha(1f);
                container.setVisibility(expand ? View.VISIBLE : View.GONE);
                container.requestLayout();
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
        return "0.2.12";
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

    /** Minimal text watcher that only reacts to edits. */
    private static final class SimpleWatcher implements android.text.TextWatcher {
        private final Runnable onChanged;

        SimpleWatcher(Runnable onChanged) {
            this.onChanged = onChanged;
        }

        @Override
        public void beforeTextChanged(CharSequence s, int start, int count, int after) {
        }

        @Override
        public void onTextChanged(CharSequence s, int start, int before, int count) {
        }

        @Override
        public void afterTextChanged(android.text.Editable s) {
            onChanged.run();
        }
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
