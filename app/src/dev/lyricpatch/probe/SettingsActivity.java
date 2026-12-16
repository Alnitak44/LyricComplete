package dev.lyricpatch.probe;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.InputType;
import android.transition.AutoTransition;
import android.transition.TransitionManager;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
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

public final class SettingsActivity extends Activity {
    private static final int BASE_BG = 0xFFEEF4FC;
    private static final int INK = 0xFF182235;
    private static final int INK_SOFT = 0xFF40506A;
    private static final int MUTED = 0xFF6A788E;
    private static final int MUTED_LIGHT = 0xFF8D9AAF;
    private static final int ACCENT = 0xFF2F6FED;
    private static final int ACCENT_DEEP = 0xFF235FD4;
    private static final int ACCENT_SOFT = 0x1A2F6FED;
    private static final int OK = 0xFF14815B;
    private static final int WARN = 0xFFA55C08;
    private static final int ERROR = 0xFFBE3F3A;
    private static final int DIVIDER = 0x14233149;
    private static final int FIELD_FILL = 0xB8FFFFFF;
    private static final int FIELD_STROKE = 0x99C6D3E5;
    private static final int TEAL = 0xFF0F8D86;
    private static final int TEAL_TILE = 0x2414B8A6;
    private static final int AMBER = 0xFFC06A12;
    private static final int AMBER_TILE = 0x24F59E0B;
    private static final int VIOLET = 0xFF7653D5;
    private static final int VIOLET_TILE = 0x247C56D6;

    private ToggleSwitch enabledSwitch;
    private ToggleSwitch lyriconSwitch;
    private ToggleSwitch debugSwitch;
    private ToggleSwitch reportSwitch;
    private ToggleSwitch toastSwitch;
    private ToggleSwitch cloudLibrarySwitch;
    private ToggleSwitch localLibrarySwitch;
    private EditText workerDomainEdit;
    private EditText localDirEdit;
    private TextView dirtyHint;
    private TextView workerTestButton;
    private TextView workerTestStatus;
    private TextView localModeModuleButton;
    private TextView localModeCustomButton;
    private TextView updateButton;
    private TextView updateStatus;
    private LinearLayout cloudBody;
    private LinearLayout localBody;
    private LinearLayout localModuleGroup;
    private LinearLayout localCustomGroup;
    private String localLibraryMode = SettingsKeys.LOCAL_LIBRARY_MODE_MODULE;
    private boolean workerTestRunning;
    private int workerTestGeneration;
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

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(BASE_BG);
        root.addView(new MicaBackdropView(this),
                new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setBackgroundColor(Color.TRANSPARENT);
        root.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(18), dp(14), dp(18), dp(30));
        scroll.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        if (Build.VERSION.SDK_INT >= 30) {
            scroll.setOnApplyWindowInsetsListener((view, insets) -> {
                int[] bars = Api30.bars(insets);
                view.setPadding(0, bars[0], 0, bars[1]);
                return insets;
            });
        }

        content.addView(buildHeader());
        content.addView(space(20));
        content.addView(buildMasterCard(prefs));
        content.addView(space(26));

        content.addView(sectionLabel("歌词库"));
        content.addView(space(9));
        content.addView(buildCloudCard(prefs));
        content.addView(space(12));
        content.addView(buildLocalCard(prefs));
        content.addView(space(26));

        content.addView(sectionLabel("功能"));
        content.addView(space(9));
        content.addView(buildFeatureCard(prefs));
        content.addView(space(26));

        content.addView(buildUpdateCard());
        content.addView(space(24));

        dirtyHint = text("未保存", 12, WARN, true, 0f);
        dirtyHint.setPadding(dp(12), dp(5), dp(12), dp(5));
        dirtyHint.setBackground(rounded(0x24F59E0B, 14, 0x36F59E0B, 1));
        dirtyHint.setVisibility(View.GONE);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        hintLp.gravity = Gravity.CENTER_HORIZONTAL;
        hintLp.bottomMargin = dp(10);
        content.addView(dirtyHint, hintLp);

        TextView save = primaryButton("保存设置");
        save.setOnClickListener(v -> saveSettings());
        content.addView(save, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(54)));
        content.addView(space(10));

        TextView lsposed = secondaryButton("打开 LSPosed");
        lsposed.setOnClickListener(v -> openLsposed());
        content.addView(lsposed, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));

        setContentView(root);
        if (Build.VERSION.SDK_INT >= 30) {
            scroll.post(scroll::requestApplyInsets);
        }
        checkForUpdates(false);
    }

    private LinearLayout buildHeader() {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, dp(4), 0, 0);

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_note);
        logo.setColorFilter(0xFFFFFFFF);
        logo.setPadding(dp(11), dp(11), dp(11), dp(11));
        GradientDrawable logoBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF4D8EF7, 0xFF2F6FED, 0xFF655FE8});
        logoBg.setCornerRadius(dp(15));
        logoBg.setStroke(dp(1), 0x66FFFFFF);
        logo.setBackground(logoBg);
        logo.setElevation(dp(5));
        header.addView(logo, new LinearLayout.LayoutParams(dp(50), dp(50)));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(text("歌词补全", 29, INK, true, -0.01f),
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
        titles.addView(space(3));
        titles.addView(text("LYRICCOMPLETE", 10.5f, MUTED, true, 0.15f),
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams titlesLp = new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        titlesLp.leftMargin = dp(14);
        titlesLp.weight = 1f;
        header.addView(titles, titlesLp);
        return header;
    }

    private LinearLayout buildMasterCard(SharedPreferences prefs) {
        LinearLayout card = glassCard(true);
        card.setPadding(dp(17), dp(15), dp(15), dp(15));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(48));
        row.addView(iconTile(R.drawable.ic_bolt, ACCENT, 0x292F6FED, 42, 14));

        TextView label = text("自动补全", 17.5f, INK, true, 0f);
        LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        labelLp.leftMargin = dp(13);
        labelLp.rightMargin = dp(12);
        row.addView(label, labelLp);

        enabledSwitch = new ToggleSwitch(this);
        enabledSwitch.setChecked(prefs.getBoolean(SettingsKeys.KEY_ENABLED, true));
        enabledSwitch.setContentDescription("自动补全");
        enabledSwitch.setOnCheckedChangeListener((button, isChecked) -> markDirty());
        row.addView(enabledSwitch);
        makeToggleTarget(row, enabledSwitch);
        card.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return card;
    }

    private LinearLayout buildCloudCard(SharedPreferences prefs) {
        LinearLayout card = glassCard(false);
        card.setPadding(dp(18), dp(10), dp(18), dp(14));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setMinimumHeight(dp(48));
        head.addView(iconTile(R.drawable.ic_cloud, ACCENT, ACCENT_SOFT, 36, 12));

        TextView title = text("云歌词库", 15.5f, INK, true, 0f);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleLp.leftMargin = dp(12);
        titleLp.rightMargin = dp(12);
        head.addView(title, titleLp);

        cloudLibrarySwitch = new ToggleSwitch(this);
        boolean cloudOn = prefs.getBoolean(SettingsKeys.KEY_CLOUD_LIBRARY_ENABLED, true);
        cloudLibrarySwitch.setChecked(cloudOn);
        cloudLibrarySwitch.setContentDescription("云歌词库");
        head.addView(cloudLibrarySwitch);
        makeToggleTarget(head, cloudLibrarySwitch);
        card.addView(head);

        cloudBody = new LinearLayout(this);
        cloudBody.setOrientation(LinearLayout.VERTICAL);
        cloudBody.setPadding(0, dp(4), 0, 0);
        card.addView(cloudBody);

        cloudBody.addView(text("服务地址", 12.5f, MUTED, true, 0f));
        cloudBody.addView(space(7));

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
        cloudBody.addView(workerDomainEdit);

        LinearLayout testRow = new LinearLayout(this);
        testRow.setOrientation(LinearLayout.HORIZONTAL);
        testRow.setGravity(Gravity.CENTER_VERTICAL);
        workerTestButton = smallButton("测试服务");
        workerTestButton.setContentDescription("测试服务");
        workerTestButton.setOnClickListener(v -> testWorkerService());
        testRow.addView(workerTestButton);
        workerTestStatus = text("", 12.5f, MUTED, false, 0f);
        workerTestStatus.setGravity(Gravity.CENTER_VERTICAL);
        workerTestStatus.setMaxLines(2);
        workerTestStatus.setVisibility(View.GONE);
        LinearLayout.LayoutParams testStatusLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        testStatusLp.leftMargin = dp(10);
        testRow.addView(workerTestStatus, testStatusLp);
        LinearLayout.LayoutParams testRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        testRowLp.topMargin = dp(10);
        cloudBody.addView(testRow, testRowLp);

        View divider = new View(this);
        divider.setBackgroundColor(DIVIDER);
        LinearLayout.LayoutParams dividerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        dividerLp.topMargin = dp(14);
        dividerLp.bottomMargin = dp(2);
        cloudBody.addView(divider, dividerLp);

        LinearLayout reportRow = new LinearLayout(this);
        reportRow.setOrientation(LinearLayout.HORIZONTAL);
        reportRow.setGravity(Gravity.CENTER_VERTICAL);
        reportRow.setMinimumHeight(dp(44));
        reportRow.setPadding(0, dp(6), 0, 0);
        TextView reportLabel = text("自动上报", 15.5f, INK, false, 0f);
        reportRow.addView(reportLabel, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        reportSwitch = new ToggleSwitch(this);
        reportSwitch.setChecked(SettingsKeys.migrateAutoReport(
                prefs.getString(SettingsKeys.KEY_WORKER_DOMAIN, null),
                prefs.getString(SettingsKeys.KEY_REPORT_URL, null),
                prefs.getBoolean(SettingsKeys.KEY_AUTO_REPORT, false)));
        reportSwitch.setContentDescription("自动上报");
        reportSwitch.setOnCheckedChangeListener((button, isChecked) -> markDirty());
        reportRow.addView(reportSwitch);
        makeToggleTarget(reportRow, reportSwitch);
        cloudBody.addView(reportRow);

        cloudBody.setVisibility(cloudOn ? View.VISIBLE : View.GONE);
        cloudLibrarySwitch.setOnCheckedChangeListener((button, isChecked) -> {
            setExpanded(cloudBody, isChecked, true);
            if (!isChecked) {
                resetWorkerTestStatus();
            }
            markDirty();
        });
        return card;
    }

    private LinearLayout buildLocalCard(SharedPreferences prefs) {
        LinearLayout card = glassCard(false);
        card.setPadding(dp(18), dp(10), dp(18), dp(14));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setMinimumHeight(dp(48));
        head.addView(iconTile(R.drawable.ic_folder, AMBER, AMBER_TILE, 36, 12));

        TextView title = text("本地歌词库", 15.5f, INK, true, 0f);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleLp.leftMargin = dp(12);
        titleLp.rightMargin = dp(12);
        head.addView(title, titleLp);

        localLibrarySwitch = new ToggleSwitch(this);
        boolean localOn = prefs.getBoolean(SettingsKeys.KEY_LOCAL_LIBRARY_ENABLED, true);
        localLibrarySwitch.setChecked(localOn);
        localLibrarySwitch.setContentDescription("本地歌词库");
        head.addView(localLibrarySwitch);
        makeToggleTarget(head, localLibrarySwitch);
        card.addView(head);

        localBody = new LinearLayout(this);
        localBody.setOrientation(LinearLayout.VERTICAL);
        localBody.setPadding(0, dp(4), 0, 0);
        card.addView(localBody);

        localBody.addView(text("目录来源", 12.5f, MUTED, true, 0f));
        localBody.addView(space(8));

        LinearLayout segment = new LinearLayout(this);
        segment.setOrientation(LinearLayout.HORIZONTAL);
        segment.setBackground(rounded(0x99E9F0F8, 15, 0x66C7D4E6, 1));
        segment.setPadding(dp(3), dp(3), dp(3), dp(3));
        localModeModuleButton = segmentButton("模块目录");
        localModeCustomButton = segmentButton("自定义目录");
        LinearLayout.LayoutParams moduleLp = new LinearLayout.LayoutParams(0, dp(40), 1f);
        segment.addView(localModeModuleButton, moduleLp);
        Space segmentGap = new Space(this);
        segment.addView(segmentGap, new LinearLayout.LayoutParams(dp(2), 1));
        LinearLayout.LayoutParams customLp = new LinearLayout.LayoutParams(0, dp(40), 1f);
        segment.addView(localModeCustomButton, customLp);
        localBody.addView(segment, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        localModuleGroup = new LinearLayout(this);
        localModuleGroup.setOrientation(LinearLayout.VERTICAL);
        localModuleGroup.addView(codeBlock(SettingsKeys.MODULE_LIBRARY_PATH),
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams moduleGroupLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        moduleGroupLp.topMargin = dp(10);
        localBody.addView(localModuleGroup, moduleGroupLp);

        localCustomGroup = new LinearLayout(this);
        localCustomGroup.setOrientation(LinearLayout.VERTICAL);
        localDirEdit = inputField(
                prefs.getString(SettingsKeys.KEY_LOCAL_LIBRARY_DIR, ""),
                "/storage/emulated/0/LyricPatch/community",
                InputType.TYPE_TEXT_VARIATION_URI);
        localDirEdit.addTextChangedListener(new SimpleWatcher(this::markDirty));
        localCustomGroup.addView(localDirEdit);
        LinearLayout.LayoutParams customGroupLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        customGroupLp.topMargin = dp(10);
        localBody.addView(localCustomGroup, customGroupLp);

        localLibraryMode = SettingsKeys.normalizeLocalLibraryMode(
                prefs.getString(SettingsKeys.KEY_LOCAL_LIBRARY_MODE,
                        SettingsKeys.LOCAL_LIBRARY_MODE_MODULE));
        localModeModuleButton.setOnClickListener(
                v -> selectLocalLibraryMode(SettingsKeys.LOCAL_LIBRARY_MODE_MODULE));
        localModeCustomButton.setOnClickListener(
                v -> selectLocalLibraryMode(SettingsKeys.LOCAL_LIBRARY_MODE_CUSTOM));
        applyLocalLibraryMode();

        localBody.setVisibility(localOn ? View.VISIBLE : View.GONE);
        localLibrarySwitch.setOnCheckedChangeListener((button, isChecked) -> {
            setExpanded(localBody, isChecked, true);
            markDirty();
        });
        return card;
    }

    private LinearLayout buildFeatureCard(SharedPreferences prefs) {
        LinearLayout card = glassCard(false);
        card.setPadding(0, dp(4), 0, dp(4));

        lyriconSwitch = addFeatureRow(card, R.drawable.ic_lyricon,
                "同时写入词幕文件",
                prefs.getBoolean(SettingsKeys.KEY_WRITE_LYRICON, false),
                TEAL, TEAL_TILE, false);
        toastSwitch = addFeatureRow(card, R.drawable.ic_toast,
                "运行提示",
                prefs.getBoolean(SettingsKeys.KEY_TOAST_FEEDBACK, true),
                AMBER, AMBER_TILE, true);
        debugSwitch = addFeatureRow(card, R.drawable.ic_log,
                "诊断日志",
                prefs.getBoolean(SettingsKeys.KEY_DEBUG_LOG, false),
                VIOLET, VIOLET_TILE, true);
        return card;
    }

    private ToggleSwitch addFeatureRow(LinearLayout parent, int iconRes, String title,
                                       boolean checked, int tint, int tile, boolean dividerBefore) {
        if (dividerBefore) {
            addDivider(parent, 65);
        }
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(12), dp(15), dp(12));
        row.addView(iconTile(iconRes, tint, tile, 36, 12));

        TextView label = text(title, 15.5f, INK, false, 0f);
        LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        labelLp.leftMargin = dp(13);
        labelLp.rightMargin = dp(12);
        row.addView(label, labelLp);

        ToggleSwitch control = new ToggleSwitch(this);
        control.setChecked(checked);
        control.setContentDescription(title);
        control.setOnCheckedChangeListener((button, isChecked) -> markDirty());
        row.addView(control);
        makeToggleTarget(row, control);
        parent.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return control;
    }

    private LinearLayout buildUpdateCard() {
        LinearLayout card = glassCard(false);
        card.setPadding(dp(18), dp(14), dp(18), dp(16));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(iconTile(R.drawable.ic_update, VIOLET, VIOLET_TILE, 36, 12));

        TextView title = text("版本更新", 15.5f, INK, true, 0f);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleLp.leftMargin = dp(12);
        head.addView(title, titleLp);

        TextView version = text("v" + versionName(), 12.5f, ACCENT_DEEP, true, 0f);
        version.setPadding(dp(10), dp(4), dp(10), dp(4));
        version.setBackground(rounded(0x1F2F6FED, 12, 0, 0));
        head.addView(version);
        card.addView(head);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        updateButton = smallButton("检查更新");
        updateButton.setContentDescription("检查更新");
        updateButton.setOnClickListener(v -> {
            UpdateChecker.Result current = updateResult;
            if (current != null && current.updateAvailable) {
                showUpdateDialog(current);
            } else {
                checkForUpdates(true);
            }
        });
        row.addView(updateButton);

        updateStatus = text("", 12.5f, MUTED, false, 0f);
        updateStatus.setMaxLines(2);
        updateStatus.setVisibility(View.GONE);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        statusLp.leftMargin = dp(12);
        row.addView(updateStatus, statusLp);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(12);
        card.addView(row, rowLp);
        return card;
    }

    private void makeToggleTarget(View target, ToggleSwitch control) {
        target.setClickable(true);
        target.setFocusable(true);
        target.setOnClickListener(v -> control.toggle());
        target.setForeground(rippleOnly(0x142F6FED, 20));
    }

    private void setExpanded(View body, boolean expanded, boolean animate) {
        if ((body.getVisibility() == View.VISIBLE) == expanded) {
            return;
        }
        if (animate && body.getParent() instanceof ViewGroup) {
            AutoTransition transition = new AutoTransition();
            transition.setDuration(220L);
            TransitionManager.beginDelayedTransition((ViewGroup) body.getParent(), transition);
        }
        body.setVisibility(expanded ? View.VISIBLE : View.GONE);
    }

    private void selectLocalLibraryMode(String mode) {
        localLibraryMode = SettingsKeys.normalizeLocalLibraryMode(mode);
        applyLocalLibraryMode();
        markDirty();
    }

    private void applyLocalLibraryMode() {
        boolean custom = SettingsKeys.LOCAL_LIBRARY_MODE_CUSTOM.equals(localLibraryMode);
        styleSegment(localModeModuleButton, !custom);
        styleSegment(localModeCustomButton, custom);
        if (localModuleGroup != null) {
            localModuleGroup.setVisibility(custom ? View.GONE : View.VISIBLE);
        }
        if (localCustomGroup != null) {
            localCustomGroup.setVisibility(custom ? View.VISIBLE : View.GONE);
        }
    }

    private void styleSegment(TextView button, boolean selected) {
        if (button == null) {
            return;
        }
        button.setTextColor(selected ? ACCENT_DEEP : INK_SOFT);
        button.setTypeface(Typeface.create(
                selected ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        button.setSelected(selected);
        GradientDrawable fill = rounded(
                selected ? 0xF2FFFFFF : 0x00FFFFFF,
                12,
                selected ? 0xE6FFFFFF : 0x00000000,
                selected ? 1 : 0);
        button.setBackground(rippleBackground(0x1F2F6FED, fill, 12));
        button.setElevation(dp(selected ? 1 : 0));
    }

    private void resetWorkerTestStatus() {
        workerTestGeneration++;
        workerTestRunning = false;
        if (workerTestButton != null) {
            workerTestButton.setEnabled(true);
            workerTestButton.setAlpha(1f);
        }
        if (workerTestStatus != null) {
            workerTestStatus.setText("");
            workerTestStatus.setVisibility(View.GONE);
        }
    }

    private void setWorkerTestStatus(String message, int color) {
        if (workerTestStatus == null) {
            return;
        }
        workerTestStatus.setText(message);
        workerTestStatus.setTextColor(color);
        workerTestStatus.setVisibility(View.VISIBLE);
    }

    private void testWorkerService() {
        if (workerTestRunning) {
            return;
        }
        String entered = workerDomainEdit.getText().toString().trim();
        final String base = SettingsKeys.normalizeWorkerBase(entered);
        if (base == null) {
            setWorkerTestStatus("地址格式无效", ERROR);
            return;
        }

        workerTestRunning = true;
        final int generation = ++workerTestGeneration;
        workerTestButton.setEnabled(false);
        workerTestButton.setAlpha(0.55f);
        setWorkerTestStatus("正在测试…", MUTED);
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
                        message = "服务响应异常";
                        color = WARN;
                    }
                } else if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                    message = "未找到服务";
                } else {
                    message = "服务异常 · HTTP " + code;
                }
            } catch (SocketTimeoutException e) {
                message = "连接超时";
            } catch (UnknownHostException e) {
                message = "无法解析域名";
            } catch (SSLException e) {
                message = "TLS 连接失败";
            } catch (Exception e) {
                message = "连接失败：" + shortError(e);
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
                if (isFinishing() || isDestroyed()
                        || generation != workerTestGeneration) {
                    return;
                }
                workerTestRunning = false;
                workerTestButton.setEnabled(true);
                workerTestButton.setAlpha(1f);
                setWorkerTestStatus(resultMessage, resultColor);
            });
        }, "LyricPatch-service-test").start();
    }

    private void setUpdateStatus(String message, int color) {
        if (updateStatus == null) {
            return;
        }
        updateStatus.setText(message);
        updateStatus.setTextColor(color);
        updateStatus.setVisibility(View.VISIBLE);
    }

    private void checkForUpdates(boolean manual) {
        if (updateChecking || updateButton == null) {
            return;
        }
        updateChecking = true;
        final int generation = ++updateCheckGeneration;
        updateButton.setEnabled(false);
        updateButton.setAlpha(0.55f);
        setUpdateStatus("正在检查…", MUTED);

        new Thread(() -> {
            final UpdateChecker.Result result = UpdateChecker.check(versionName());
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()
                        || generation != updateCheckGeneration) {
                    return;
                }
                updateChecking = false;
                updateButton.setEnabled(true);
                updateButton.setAlpha(1f);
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
                    setUpdateStatus("发现新版本 v" + result.version, ACCENT_DEEP);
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
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("发现新版本 v" + result.version)
                .setMessage("当前版本 v" + versionName() + "\n\n是否前往 GitHub 下载更新？")
                .setPositiveButton("前往下载", (d, which) -> openUpdateUrl(result.downloadUrl))
                .setNegativeButton("稍后", null)
                .create();
        dialog.show();
        TextView positive = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
        if (positive != null) {
            positive.setTextColor(ACCENT_DEEP);
        }
        TextView negative = dialog.getButton(DialogInterface.BUTTON_NEGATIVE);
        if (negative != null) {
            negative.setTextColor(MUTED);
        }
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

    private void markDirty() {
        if (dirtyHint == null) {
            return;
        }
        if (dirtyHint.getVisibility() != View.VISIBLE) {
            dirtyHint.setVisibility(View.VISIBLE);
            dirtyHint.setAlpha(0f);
            dirtyHint.animate().alpha(1f).setDuration(160L).start();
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

        SharedPreferences.Editor editor = getSharedPreferences(
                SettingsKeys.PREFS_NAME, Context.MODE_PRIVATE).edit();
        editor.putBoolean(SettingsKeys.KEY_ENABLED, enabledSwitch.isChecked());
        editor.putBoolean(SettingsKeys.KEY_WRITE_LYRICON, lyriconSwitch.isChecked());
        editor.putBoolean(SettingsKeys.KEY_DEBUG_LOG, debugSwitch.isChecked());
        editor.putBoolean(SettingsKeys.KEY_AUTO_REPORT, reportSwitch.isChecked());
        editor.putBoolean(SettingsKeys.KEY_TOAST_FEEDBACK, toastSwitch.isChecked());
        editor.putBoolean(SettingsKeys.KEY_CLOUD_LIBRARY_ENABLED,
                cloudLibrarySwitch.isChecked());
        editor.putBoolean(SettingsKeys.KEY_LOCAL_LIBRARY_ENABLED,
                localLibrarySwitch.isChecked());
        editor.putString(SettingsKeys.KEY_LOCAL_LIBRARY_MODE, localLibraryMode);
        editor.putString(SettingsKeys.KEY_LOCAL_LIBRARY_DIR, localDir);
        editor.putString(SettingsKeys.KEY_WORKER_DOMAIN, workerBase);
        editor.remove(SettingsKeys.KEY_REPORT_URL);
        editor.commit();

        suppressUiEvents = true;
        String shown = SettingsKeys.displayWorkerDomain(workerBase);
        workerDomainEdit.setText(shown);
        workerDomainEdit.setSelection(shown.length());
        suppressUiEvents = false;
        resetWorkerTestStatus();
        makePrefsWorldReadable();
        dirtyHint.animate().cancel();
        dirtyHint.setAlpha(1f);
        dirtyHint.setVisibility(View.GONE);
        Toast.makeText(this,
                invalidDomain ? "域名格式无效，已恢复默认并保存" : "已保存，重新打开网易云后生效",
                Toast.LENGTH_SHORT).show();
    }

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
        return "1.2";
    }

    private void configureWindow() {
        Window window = getWindow();
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        window.setBackgroundDrawable(new ColorDrawable(BASE_BG));
        window.getDecorView().setBackgroundColor(BASE_BG);
        if (Build.VERSION.SDK_INT >= 30) {
            Api30.configure(window);
        } else {
            window.setStatusBarColor(0xFFEDF4FC);
            window.setNavigationBarColor(0xFFF4F8FD);
            window.getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                            | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
            if (Build.VERSION.SDK_INT >= 29) {
                Api29.setContrast(window);
            }
        }
        window.setNavigationBarDividerColor(Color.TRANSPARENT);
    }

    private LinearLayout glassCard(boolean emphasized) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable fill = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                emphasized
                        ? new int[]{0xF7FFFFFF, 0xE3E9F4FF}
                        : new int[]{0xF2FFFFFF, 0xDBFFFFFF});
        fill.setCornerRadius(dp(24));
        fill.setStroke(dp(1), emphasized ? 0xD9C3DBFF : 0xD9FFFFFF);
        card.setBackground(fill);
        card.setElevation(dp(emphasized ? 4 : 2));
        return card;
    }

    private ImageView iconTile(int iconRes, int tint, int fill, int sizeDp, int radiusDp) {
        ImageView icon = new ImageView(this);
        icon.setImageResource(iconRes);
        icon.setColorFilter(tint);
        icon.setPadding(dp(9), dp(9), dp(9), dp(9));
        icon.setBackground(rounded(fill, radiusDp, 0x66FFFFFF, 1));
        icon.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return icon;
    }

    private TextView codeBlock(String value) {
        TextView block = text(value, 12.5f, INK_SOFT, false, 0f);
        block.setTypeface(Typeface.MONOSPACE);
        block.setTextIsSelectable(true);
        block.setBackground(rounded(0xA6FFFFFF, 14, 0x80D4DFEC, 1));
        block.setPadding(dp(14), dp(12), dp(14), dp(12));
        block.setLineSpacing(0f, 1.18f);
        return block;
    }

    private EditText inputField(String value, String hint, int variation) {
        EditText edit = new EditText(this);
        edit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        edit.setTextColor(INK);
        edit.setHintTextColor(MUTED_LIGHT);
        edit.setHint(hint);
        edit.setSingleLine(true);
        edit.setInputType(InputType.TYPE_CLASS_TEXT | variation);
        edit.setImeOptions(EditorInfo.IME_ACTION_DONE);
        edit.setSelectAllOnFocus(false);
        edit.setIncludeFontPadding(false);
        edit.setBackground(rounded(FIELD_FILL, 14, FIELD_STROKE, 1));
        edit.setPadding(dp(14), 0, dp(14), 0);
        edit.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));
        edit.setText(value);
        return edit;
    }

    private TextView segmentButton(String label) {
        TextView button = text(label, 13.5f, INK_SOFT, false, 0f);
        button.setGravity(Gravity.CENTER);
        button.setClickable(true);
        button.setFocusable(true);
        return button;
    }

    private TextView smallButton(String label) {
        TextView button = text(label, 13, ACCENT_DEEP, true, 0f);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(16), dp(9), dp(16), dp(9));
        button.setClickable(true);
        button.setFocusable(true);
        button.setBackground(rippleBackground(
                0x242F6FED, rounded(ACCENT_SOFT, 19, 0x382F6FED, 1), 19));
        return button;
    }

    private TextView primaryButton(String label) {
        TextView button = text(label, 16.5f, 0xFFFFFFFF, true, 0f);
        button.setGravity(Gravity.CENTER);
        button.setClickable(true);
        button.setFocusable(true);
        GradientDrawable fill = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF4C8DF8, 0xFF2F6FED});
        fill.setCornerRadius(dp(27));
        fill.setStroke(dp(1), 0x40FFFFFF);
        button.setBackground(rippleBackground(0x55FFFFFF, fill, 27));
        button.setElevation(dp(4));
        return button;
    }

    private TextView secondaryButton(String label) {
        TextView button = text(label, 14.5f, INK_SOFT, true, 0f);
        button.setGravity(Gravity.CENTER);
        button.setClickable(true);
        button.setFocusable(true);
        button.setBackground(rippleBackground(
                0x1F2F6FED, rounded(0x99FFFFFF, 24, 0xCCFFFFFF, 1), 24));
        button.setElevation(dp(1));
        return button;
    }

    private RippleDrawable rippleBackground(int rippleColor, GradientDrawable content, int radiusDp) {
        GradientDrawable mask = rounded(0xFFFFFFFF, radiusDp, 0, 0);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask);
    }

    private RippleDrawable rippleOnly(int rippleColor, int radiusDp) {
        GradientDrawable mask = rounded(0xFFFFFFFF, radiusDp, 0, 0);
        return new RippleDrawable(
                ColorStateList.valueOf(rippleColor),
                new ColorDrawable(0x00000000),
                mask);
    }

    private GradientDrawable rounded(int fill, int radiusDp, int strokeColor, int strokeDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0 && strokeDp > 0) {
            drawable.setStroke(dp(strokeDp), strokeColor);
        }
        return drawable;
    }

    private TextView sectionLabel(String label) {
        TextView view = text(label, 12.5f, MUTED, true, 0.1f);
        view.setPadding(dp(6), 0, 0, 0);
        return view;
    }

    private TextView text(String value, float sizeSp, int color, boolean medium, float letterSpacing) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        view.setTextColor(color);
        view.setTypeface(Typeface.create(
                medium ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        view.setIncludeFontPadding(false);
        if (letterSpacing != 0f) {
            view.setLetterSpacing(letterSpacing);
        }
        return view;
    }

    private Space space(int value) {
        Space space = new Space(this);
        space.setLayoutParams(new LinearLayout.LayoutParams(1, dp(value)));
        return space;
    }

    private void addDivider(LinearLayout parent, int leftMarginDp) {
        View line = new View(this);
        line.setBackgroundColor(DIVIDER);
        LinearLayout.LayoutParams lineLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        lineLp.leftMargin = dp(leftMarginDp);
        parent.addView(line, lineLp);
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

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
                controller.setSystemBarsAppearance(
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
            }
        }

        static int[] bars(WindowInsets windowInsets) {
            Insets bars = windowInsets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            Insets ime = windowInsets.getInsets(WindowInsets.Type.ime());
            return new int[]{bars.top, Math.max(bars.bottom, ime.bottom)};
        }
    }
}
