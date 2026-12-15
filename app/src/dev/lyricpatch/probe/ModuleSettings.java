package dev.lyricpatch.probe;

import de.robv.android.xposed.XSharedPreferences;

/**
 * Read-only settings snapshot for code running inside the target process.
 */
final class ModuleSettings {
    static final String MODULE_PACKAGE = "dev.lyricpatch.probe";
    static final String VERSION_NAME = "0.2.2";

    final boolean enabled;
    final boolean writeLyricon;
    final boolean debugLog;
    final String sourceUrl;
    final boolean autoReport;
    final String reportUrl;

    private ModuleSettings(boolean enabled, boolean writeLyricon,
                           boolean debugLog, String sourceUrl,
                           boolean autoReport, String reportUrl) {
        this.enabled = enabled;
        this.writeLyricon = writeLyricon;
        this.debugLog = debugLog;
        this.sourceUrl = sourceUrl == null ? "" : sourceUrl.trim();
        this.autoReport = autoReport;
        this.reportUrl = reportUrl == null ? "" : reportUrl.trim();
    }

    static ModuleSettings load() {
        try {
            XSharedPreferences prefs = new XSharedPreferences(
                    MODULE_PACKAGE, SettingsKeys.PREFS_NAME);
            prefs.reload();
            return new ModuleSettings(
                    prefs.getBoolean(SettingsKeys.KEY_ENABLED, true),
                    prefs.getBoolean(SettingsKeys.KEY_WRITE_LYRICON, false),
                    prefs.getBoolean(SettingsKeys.KEY_DEBUG_LOG, false),
                    prefs.getString(SettingsKeys.KEY_SOURCE_URL, SettingsKeys.DEFAULT_SOURCE_URL),
                    prefs.getBoolean(SettingsKeys.KEY_AUTO_REPORT, false),
                    prefs.getString(SettingsKeys.KEY_REPORT_URL, SettingsKeys.DEFAULT_REPORT_URL));
        } catch (Throwable ignored) {
            return new ModuleSettings(true, false, false, "", false, "");
        }
    }
}
