package dev.lyricpatch.probe;

import android.app.Activity;
import android.app.AlertDialog;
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
import android.os.SystemClock;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Space;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;

import javax.net.ssl.SSLException;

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
    private static final int WARN = 0xFFFFB454;
    private static final int ERROR = 0xFFFF7B72;
    private static final int DIVIDER = 0x10FFFFFF;
    private static final int MASTER_START = 0xFF2B1517;
    private static final int MASTER_END = 0xFF13161D;

    private ToggleSwitch enabledSwitch;
    private ToggleSwitch lyriconSwitch;
    private ToggleSwitch debugSwitch;
    private ToggleSwitch reportSwitch;
    private ToggleSwitch toastSwitch;
    private ToggleSwitch localLibrarySwitch;
    private EditText workerDomainEdit;
    private EditText localDirEdit;
    private TextView masterState;
    private TextView dirtyHint;
    private TextView workerTestButton;
    private TextView workerTestStatus;
    private TextView localModeModuleButton;
    private TextView localModeCustomButton;
    private LinearLayout localLibraryBody;
    private LinearLayout localModuleGroup;
    private LinearLayout localCustomGroup;
    private String localLibraryMode = SettingsKeys.LOCAL_LIBRARY_MODE_MODULE;
    private boolean workerTestRunning;
    private int workerTestGeneration;
    private TextView updateButton;
    private TextView updateStatus;
    private boolean updateChecking;
    private int updateCheckGeneration;
    private UpdateChecker.Result updateResult;
    private boolean suppressUiEvents;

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
        content.addView(space(26));

        content.addView(sectionLabel("功能"));
        content.addView(space(8));
        content.addView(buildFeatureCard(prefs));
        content.addView(space(26));

        content.addView(sectionLabel("配置"));
        content.addView(space(8));
        content.addView(buildConfigCard(prefs));
        content.addView(space(26));

        content.addView(sectionLabel("更新"));
        content.addView(space(8));
        content.addView(buildUpdateCard());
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

        setContentView(scroll);

        if (Build.VERSION.SDK_INT >= 30) {
            scroll.post(scroll::requestApplyInsets);
        }
        checkForUpdates(false);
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
        reportSwitch.setChecked(SettingsKeys.migrateAutoReport(
                prefs.getString(SettingsKeys.KEY_WORKER_DOMAIN, null),
                prefs.getString(SettingsKeys.KEY_REPORT_URL, null),
                prefs.getBoolean(SettingsKeys.KEY_AUTO_REPORT, false)));
        addToggleRow(card, R.drawable.ic_report,
                "自动上报缺失歌词",
                "社区也没有时上报音乐 ID，等待社区补全",
                reportSwitch, true);
        reportSwitch.setOnCheckedChangeListener((button, isChecked) -> markDirty());

        toastSwitch = new ToggleSwitch(this);
        toastSwitch.setChecked(prefs.getBoolean(SettingsKeys.KEY_TOAST_FEEDBACK, true));
        addToggleRow(card, R.drawable.ic_toast,
                "运行提示",
                "补全或上报成功时弹出短提示",
                toastSwitch, true);
        return card;
    }

    private LinearLayout buildConfigCard(SharedPreferences prefs) {
        LinearLayout card = card();
        card.setPadding(dp(16), dp(16), dp(16), dp(16));

        card.addView(configHead(R.drawable.ic_cloud, "服务提供商", "歌词拉取与自动上报"));
        card.addView(space(14));
        card.addView(text("服务域名", 12, TEXT_2, Typeface.NORMAL, 0f));
        card.addView(space(6));

        String currentBase = SettingsKeys.migrateWorkerBase(
                prefs.getString(SettingsKeys.KEY_WORKER_DOMAIN, null),
                prefs.getString(SettingsKeys.KEY_REPORT_URL, null));
        workerDomainEdit = inputField(
                SettingsKeys.displayWorkerDomain(currentBase),
                SettingsKeys.DEFAULT_WORKER_HOST,
                InputType.TYPE_TEXT_VARIATION_URI);
        workerDomainEdit.addTextChangedListener(new SimpleWatcher(() -> {
            if (!suppressUiEvents) {
                markDirty();
                resetWorkerTestStatus();
            }
        }));
        card.addView(workerDomainEdit, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        card.addView(space(8));
        LinearLayout testRow = new LinearLayout(this);
        testRow.setOrientation(LinearLayout.HORIZONTAL);
        testRow.setGravity(Gravity.CENTER_VERTICAL);
        workerTestButton = smallActionButton("测试服务");
        workerTestButton.setContentDescription("测试服务连通性");
        workerTestButton.setOnClickListener(v -> testWorkerService());
        testRow.addView(workerTestButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        workerTestStatus = text("尚未测试", 12, TEXT_3, Typeface.NORMAL, 0f);
        workerTestStatus.setMaxLines(2);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        statusLp.leftMargin = dp(10);
        testRow.addView(workerTestStatus, statusLp);
        card.addView(testRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        card.addView(space(16));
        View divider = new View(this);
        divider.setBackgroundColor(DIVIDER);
        card.addView(divider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        card.addView(space(14));

        localLibrarySwitch = new ToggleSwitch(this);
        localLibrarySwitch.setChecked(prefs.getBoolean(
                SettingsKeys.KEY_LOCAL_LIBRARY_ENABLED, true));
        localLibrarySwitch.setContentDescription("本地歌词库");
        LinearLayout localHead = configHead(
                R.drawable.ic_folder, "本地歌词库", "优先读取本地文件，未命中时再查询服务");
        localHead.setClickable(true);
        localHead.setFocusable(true);
        localHead.addView(localLibrarySwitch);
        localHead.setOnClickListener(v -> localLibrarySwitch.toggle());
        card.addView(localHead);

        localLibraryBody = new LinearLayout(this);
        localLibraryBody.setOrientation(LinearLayout.VERTICAL);
        localLibraryBody.setPadding(0, dp(12), 0, 0);
        localLibraryBody.addView(text("目录来源", 12, TEXT_2, Typeface.NORMAL, 0f));
        localLibraryBody.addView(space(6));

        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        localModeModuleButton = modeButton("模块目录");
        localModeCustomButton = modeButton("自定义目录");
        LinearLayout.LayoutParams modeLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        modeRow.addView(localModeModuleButton, modeLp);
        LinearLayout.LayoutParams gapLp = new LinearLayout.LayoutParams(dp(8), 1);
        modeRow.addView(new Space(this), gapLp);
        LinearLayout.LayoutParams customLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        modeRow.addView(localModeCustomButton, customLp);
        localLibraryBody.addView(modeRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        localModuleGroup = new LinearLayout(this);
        localModuleGroup.setOrientation(LinearLayout.VERTICAL);
        localModuleGroup.setPadding(0, dp(10), 0, 0);
        localModuleGroup.addView(codeBlock(SettingsKeys.MODULE_LIBRARY_PATH));
        localModuleGroup.addView(space(6));
        localModuleGroup.addView(text(
                "把 <音乐ID>.lrc 放进此目录即可。",
                12, TEXT_3, Typeface.NORMAL, 0f));
        localLibraryBody.addView(localModuleGroup, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        localCustomGroup = new LinearLayout(this);
        localCustomGroup.setOrientation(LinearLayout.VERTICAL);
        localCustomGroup.setPadding(0, dp(10), 0, 0);
        localDirEdit = inputField(
                prefs.getString(SettingsKeys.KEY_LOCAL_LIBRARY_DIR, ""),
                "/storage/emulated/0/LyricPatch/community",
                InputType.TYPE_TEXT_VARIATION_URI);
        localDirEdit.addTextChangedListener(new SimpleWatcher(this::markDirty));
        localCustomGroup.addView(localDirEdit, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        localCustomGroup.addView(space(6));
        localCustomGroup.addView(text(
                "填写绝对路径，并把 <音乐ID>.lrc 放在目录内；未命中时继续查询在线服务。",
                12, TEXT_3, Typeface.NORMAL, 0f));
        localLibraryBody.addView(localCustomGroup, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        card.addView(localLibraryBody, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        localLibraryBody.setVisibility(localLibrarySwitch.isChecked() ? View.VISIBLE : View.GONE);
        localLibrarySwitch.setOnCheckedChangeListener((button, isChecked) -> {
            localLibraryBody.setVisibility(isChecked ? View.VISIBLE : View.GONE);
            markDirty();
        });

        localLibraryMode = SettingsKeys.normalizeLocalLibraryMode(
                prefs.getString(SettingsKeys.KEY_LOCAL_LIBRARY_MODE,
                        SettingsKeys.LOCAL_LIBRARY_MODE_MODULE));
        localModeModuleButton.setOnClickListener(
                v -> selectLocalLibraryMode(SettingsKeys.LOCAL_LIBRARY_MODE_MODULE));
        localModeCustomButton.setOnClickListener(
                v -> selectLocalLibraryMode(SettingsKeys.LOCAL_LIBRARY_MODE_CUSTOM));
        applyLocalLibraryMode();
        return card;
    }

    private LinearLayout buildUpdateCard() {
        LinearLayout card = card();
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.addView(configHead(R.drawable.ic_update, "版本更新", "当前版本 v" + versionName()));
        card.addView(space(12));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        updateButton = smallActionButton("检查更新");
        updateButton.setContentDescription("检查更新");
        updateButton.setOnClickListener(v -> {
            UpdateChecker.Result current = updateResult;
            if (current != null && current.updateAvailable) {
                showUpdateDialog(current);
            } else {
                checkForUpdates(true);
            }
        });
        row.addView(updateButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        updateStatus = text("尚未检查", 12, TEXT_3, Typeface.NORMAL, 0f);
        updateStatus.setMaxLines(2);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        statusLp.leftMargin = dp(10);
        row.addView(updateStatus, statusLp);
        card.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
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

    private LinearLayout configHead(int iconRes, String title, String subtitle) {
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(iconTile(iconRes, ACCENT_SOFT, ACCENT, 36, 11));

        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.addView(text(title, 15, TEXT, Typeface.BOLD, 0f));
        labels.addView(space(2));
        labels.addView(text(subtitle, 12.5f, TEXT_3, Typeface.NORMAL, 0f));
        LinearLayout.LayoutParams labelsLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        labelsLp.leftMargin = dp(14);
        labelsLp.rightMargin = dp(12);
        head.addView(labels, labelsLp);
        return head;
    }

    private EditText inputField(String value, String hint, int variation) {
        EditText edit = new EditText(this);
        edit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        edit.setTextColor(TEXT);
        edit.setHintTextColor(TEXT_3);
        edit.setHint(hint);
        edit.setSingleLine(true);
        edit.setInputType(InputType.TYPE_CLASS_TEXT | variation);
        edit.setTypeface(Typeface.MONOSPACE);
        edit.setBackground(rounded(SURFACE_2, 12, LINE, 1));
        edit.setPadding(dp(14), dp(12), dp(14), dp(12));
        edit.setText(value);
        return edit;
    }

    private TextView smallActionButton(String label) {
        TextView button = text(label, 13, ACCENT_TEXT, Typeface.BOLD, 0f);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(14), dp(9), dp(14), dp(9));
        button.setClickable(true);
        button.setFocusable(true);
        button.setBackground(rippleBackground(
                0x33FFFFFF, rounded(ACCENT_SOFT, 12, 0x66FF5A4F, 1), 12));
        return button;
    }

    private TextView modeButton(String label) {
        TextView button = text(label, 13, TEXT_2, Typeface.NORMAL, 0f);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(10), dp(10), dp(10), dp(10));
        button.setClickable(true);
        button.setFocusable(true);
        return button;
    }

    private void styleModeButton(TextView button, boolean selected) {
        if (button == null) {
            return;
        }
        button.setTextColor(selected ? ACCENT_TEXT : TEXT_2);
        button.setTypeface(Typeface.create("sans-serif",
                selected ? Typeface.BOLD : Typeface.NORMAL));
        button.setSelected(selected);
        button.setBackground(rippleBackground(
                0x33FFFFFF,
                rounded(selected ? ACCENT_SOFT : SURFACE_2, 12,
                        selected ? 0x66FF5A4F : LINE, 1),
                12));
    }

    private void selectLocalLibraryMode(String mode) {
        localLibraryMode = SettingsKeys.normalizeLocalLibraryMode(mode);
        applyLocalLibraryMode();
        markDirty();
    }

    private void applyLocalLibraryMode() {
        boolean custom = SettingsKeys.LOCAL_LIBRARY_MODE_CUSTOM.equals(localLibraryMode);
        styleModeButton(localModeModuleButton, !custom);
        styleModeButton(localModeCustomButton, custom);
        if (localModuleGroup != null) {
            localModuleGroup.setVisibility(custom ? View.GONE : View.VISIBLE);
        }
        if (localCustomGroup != null) {
            localCustomGroup.setVisibility(custom ? View.VISIBLE : View.GONE);
        }
    }

    private void resetWorkerTestStatus() {
        workerTestGeneration++;
        if (workerTestStatus != null) {
            workerTestStatus.setText("尚未测试");
            workerTestStatus.setTextColor(TEXT_3);
        }
    }

    private void setWorkerTestStatus(String message, int color) {
        if (workerTestStatus != null) {
            workerTestStatus.setText(message);
            workerTestStatus.setTextColor(color);
        }
    }

    private void testWorkerService() {
        if (workerTestRunning) {
            return;
        }
        String entered = workerDomainEdit.getText().toString().trim();
        final String base = SettingsKeys.normalizeWorkerBase(entered);
        if (base == null) {
            setWorkerTestStatus("域名格式无效", ERROR);
            return;
        }

        final int generation = workerTestGeneration;
        workerTestRunning = true;
        workerTestButton.setEnabled(false);
        workerTestButton.setAlpha(0.55f);
        setWorkerTestStatus("正在测试…", TEXT_2);
        final long started = SystemClock.elapsedRealtime();

        new Thread(() -> {
            String message = "连接失败";
            int color = ERROR;
            HttpURLConnection connection = null;
            try {
                URL url = new URL(base + "/health");
                connection = (HttpURLConnection) url.openConnection();
                connection.setConnectTimeout(5000);
                connection.setReadTimeout(5000);
                connection.setInstanceFollowRedirects(true);
                connection.setRequestProperty("Accept", "application/json");
                connection.setRequestProperty(
                        "User-Agent", "LyricPatch/" + ModuleSettings.VERSION_NAME);
                int code = connection.getResponseCode();
                long elapsed = SystemClock.elapsedRealtime() - started;
                if (code == HttpURLConnection.HTTP_OK) {
                    String body = readSmallResponse(connection.getInputStream());
                    String compact = body.replace(" ", "")
                            .replace("\n", "")
                            .replace("\r", "")
                            .replace("\t", "");
                    if (compact.contains("\"ok\":true")) {
                        message = "服务可用 · " + elapsed + " ms";
                        color = OK;
                    } else {
                        message = "服务可连接，但健康检查响应异常";
                        color = WARN;
                    }
                } else if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                    message = "未找到 /health 接口";
                    color = ERROR;
                } else {
                    message = "服务响应异常（HTTP " + code + "）";
                    color = ERROR;
                }
            } catch (SocketTimeoutException e) {
                message = "连接超时";
                color = ERROR;
            } catch (UnknownHostException e) {
                message = "无法解析域名";
                color = ERROR;
            } catch (SSLException e) {
                message = "TLS 连接失败";
                color = ERROR;
            } catch (Exception e) {
                message = "连接失败：" + shortError(e);
                color = ERROR;
            } finally {
                if (connection != null) {
                    try {
                        connection.disconnect();
                    } catch (Throwable ignored) {
                    }
                }
            }

            final String resultMessage = message;
            final int resultColor = color;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                workerTestRunning = false;
                workerTestButton.setEnabled(true);
                workerTestButton.setAlpha(1f);
                if (generation == workerTestGeneration) {
                    setWorkerTestStatus(resultMessage, resultColor);
                }
            });
        }, "LyricPatch-service-test").start();
    }

    private void setUpdateStatus(String message, int color) {
        if (updateStatus != null) {
            updateStatus.setText(message);
            updateStatus.setTextColor(color);
        }
    }

    private void checkForUpdates(boolean manual) {
        if (updateChecking || updateButton == null) {
            return;
        }
        updateChecking = true;
        final int generation = ++updateCheckGeneration;
        updateButton.setEnabled(false);
        updateButton.setAlpha(0.55f);
        setUpdateStatus("正在检查…", TEXT_2);

        new Thread(() -> {
            final UpdateChecker.Result result = UpdateChecker.check(versionName());
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                updateChecking = false;
                updateButton.setEnabled(true);
                updateButton.setAlpha(1f);
                if (generation != updateCheckGeneration) {
                    return;
                }
                if (!result.error.isEmpty()) {
                    setUpdateStatus("检查更新失败", ERROR);
                    if (manual) {
                        Toast.makeText(this, "检查更新失败：" + result.error,
                                Toast.LENGTH_SHORT).show();
                    }
                    return;
                }
                updateResult = result;
                if (result.updateAvailable) {
                    setUpdateStatus("发现新版本 v" + result.version, ACCENT_TEXT);
                    updateButton.setText("查看更新");
                    showUpdateDialog(result);
                } else {
                    setUpdateStatus("已是最新版本", OK);
                    updateButton.setText("检查更新");
                    if (manual) {
                        Toast.makeText(this, "当前已是最新版本", Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }, "LyricPatch-update-check").start();
    }

    private void showUpdateDialog(UpdateChecker.Result result) {
        new AlertDialog.Builder(this)
                .setTitle("发现新版本 v" + result.version)
                .setMessage("当前版本 v" + versionName() + "\n\n是否前往 GitHub 下载更新？")
                .setPositiveButton("前往下载", (dialog, which) -> openUpdateUrl(result.downloadUrl))
                .setNegativeButton("稍后", null)
                .show();
    }

    private void openUpdateUrl(String url) {
        if (url == null || !url.startsWith("https://")) {
            Toast.makeText(this, "没有可用的下载链接", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, "无法打开下载链接", Toast.LENGTH_SHORT).show();
        }
    }

    private static String readSmallResponse(InputStream input) throws IOException {
        try (InputStream stream = input) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[512];
            int total = 0;
            int read;
            while (total < 2048 && (read = stream.read(buffer)) != -1) {
                output.write(buffer, 0, read);
                total += read;
            }
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static String shortError(Throwable error) {
        String detail = error.getMessage();
        if (detail == null || detail.trim().isEmpty()) {
            return error.getClass().getSimpleName();
        }
        detail = detail.replace('\n', ' ').replace('\r', ' ').trim();
        return detail.length() > 80 ? detail.substring(0, 80) + "…" : detail;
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
        return rippleBackground(rippleColor, content, 16);
    }

    private android.graphics.drawable.RippleDrawable rippleBackground(
            int rippleColor, GradientDrawable content, int radiusDp) {
        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.RECTANGLE);
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(dp(radiusDp));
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
        String enteredDomain = workerDomainEdit.getText().toString().trim();
        String workerBase = SettingsKeys.normalizeWorkerBase(enteredDomain);
        boolean invalidDomain = workerBase == null;
        if (invalidDomain) {
            workerBase = SettingsKeys.DEFAULT_WORKER_BASE_URL;
        }
        String localDir = localDirEdit.getText().toString().trim();
        if (localLibrarySwitch.isChecked()
                && SettingsKeys.LOCAL_LIBRARY_MODE_CUSTOM.equals(localLibraryMode)) {
            if (localDir.isEmpty()) {
                Toast.makeText(this, "请填写自定义歌词目录", Toast.LENGTH_SHORT).show();
                localDirEdit.requestFocus();
                return;
            }
            if (!localDir.startsWith("/")) {
                Toast.makeText(this, "自定义歌词目录需为绝对路径", Toast.LENGTH_SHORT).show();
                localDirEdit.requestFocus();
                return;
            }
        }

        SharedPreferences.Editor editor = getSharedPreferences(SettingsKeys.PREFS_NAME, Context.MODE_PRIVATE).edit();
        editor.putBoolean(SettingsKeys.KEY_ENABLED, enabledSwitch.isChecked());
        editor.putBoolean(SettingsKeys.KEY_WRITE_LYRICON, lyriconSwitch.isChecked());
        editor.putBoolean(SettingsKeys.KEY_DEBUG_LOG, debugSwitch.isChecked());
        editor.putBoolean(SettingsKeys.KEY_AUTO_REPORT, reportSwitch.isChecked());
        editor.putBoolean(SettingsKeys.KEY_TOAST_FEEDBACK, toastSwitch.isChecked());
        editor.putBoolean(SettingsKeys.KEY_LOCAL_LIBRARY_ENABLED, localLibrarySwitch.isChecked());
        editor.putString(SettingsKeys.KEY_LOCAL_LIBRARY_MODE, localLibraryMode);
        editor.putString(SettingsKeys.KEY_LOCAL_LIBRARY_DIR, localDir);
        editor.putString(SettingsKeys.KEY_WORKER_DOMAIN, workerBase);
        editor.remove(SettingsKeys.KEY_REPORT_URL);
        editor.commit();
        suppressUiEvents = true;
        workerDomainEdit.setText(SettingsKeys.displayWorkerDomain(workerBase));
        suppressUiEvents = false;
        resetWorkerTestStatus();
        makePrefsWorldReadable();
        dirtyHint.setVisibility(View.GONE);
        Toast.makeText(this,
                invalidDomain ? "域名格式无效，已恢复默认并保存" : "已保存，重新打开网易云后生效",
                Toast.LENGTH_SHORT).show();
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
        return "1.0";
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
