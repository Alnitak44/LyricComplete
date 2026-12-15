package dev.lyricpatch.probe;

import de.robv.android.xposed.XSharedPreferences;

/**
 * Read-only settings snapshot for code running inside the target process.
 */
final class ModuleSettings {
    static final String MODULE_PACKAGE = "dev.lyricpatch.probe";
    static final String VERSION_NAME = "0.2.13";

    final boolean enabled;
    final boolean writeLyricon;
    final boolean debugLog;
    final boolean toastFeedback;
    final boolean autoReport;
    final String reportUrl;

    private ModuleSettings(boolean enabled, boolean writeLyricon,
                           boolean debugLog, boolean toastFeedback,
                           boolean autoReport, String reportUrl) {
        this.enabled = enabled;
        this.writeLyricon = writeLyricon;
        this.debugLog = debugLog;
        this.toastFeedback = toastFeedback;
        this.autoReport = autoReport;
        this.reportUrl = reportUrl == null ? "" : reportUrl.trim();
    }

    static ModuleSettings load() {
        try {
            XSharedPreferences prefs = new XSharedPreferences(
                    MODULE_PACKAGE, SettingsKeys.PREFS_NAME);
            prefs.reload();
            String reportUrl = prefs.getString(
                    SettingsKeys.KEY_REPORT_URL, SettingsKeys.DEFAULT_REPORT_URL);
            return new ModuleSettings(
                    prefs.getBoolean(SettingsKeys.KEY_ENABLED, true),
                    prefs.getBoolean(SettingsKeys.KEY_WRITE_LYRICON, false),
                    prefs.getBoolean(SettingsKeys.KEY_DEBUG_LOG, false),
                    prefs.getBoolean(SettingsKeys.KEY_TOAST_FEEDBACK, true),
                    prefs.getBoolean(SettingsKeys.KEY_AUTO_REPORT, false),
                    SettingsKeys.migrateLegacyReportUrl(reportUrl));
        } catch (Throwable ignored) {
            return new ModuleSettings(true, false, false, true, false, "");
        }
    }
}
