package dev.lyricpatch.probe;

import android.content.SharedPreferences;

/**
 * Read-only settings snapshot for code running inside the target process.
 */
final class ModuleSettings {
    static final String MODULE_PACKAGE = "dev.lyricpatch.probe";
    static final String VERSION_NAME = "1.5";

    final boolean enabled;
    final boolean writeLyricon;
    final boolean debugLog;
    final boolean toastFeedback;
    final boolean autoReport;
    final String workerBaseUrl;
    final String reportUrl;
    final boolean cloudLibraryEnabled;
    final boolean localLibraryEnabled;
    final String localLibraryMode;
    final String localLibraryDir;

    private ModuleSettings(boolean enabled, boolean writeLyricon,
                           boolean debugLog, boolean toastFeedback,
                           boolean autoReport, String workerBaseUrl,
                           boolean cloudLibraryEnabled, boolean localLibraryEnabled,
                           String localLibraryMode, String localLibraryDir) {
        this.enabled = enabled;
        this.writeLyricon = writeLyricon;
        this.debugLog = debugLog;
        this.toastFeedback = toastFeedback;
        this.autoReport = autoReport;
        this.workerBaseUrl = SettingsKeys.normalizeWorkerBaseOrDefault(workerBaseUrl);
        this.reportUrl = SettingsKeys.reportUrl(this.workerBaseUrl);
        this.cloudLibraryEnabled = cloudLibraryEnabled;
        this.localLibraryEnabled = localLibraryEnabled;
        this.localLibraryMode = SettingsKeys.normalizeLocalLibraryMode(localLibraryMode);
        this.localLibraryDir = SettingsKeys.normalizeLocalLibraryDir(localLibraryDir);
    }

    static ModuleSettings load() {
        try {
            SharedPreferences prefs = LyricPatchEntry.remotePrefs();
            if (prefs == null) {
                return defaults();
            }
            String savedDomain = prefs.getString(SettingsKeys.KEY_WORKER_DOMAIN, "");
            String legacyReportUrl = prefs.getString(SettingsKeys.KEY_REPORT_URL, "");
            boolean cloudLibraryEnabled = prefs.getBoolean(
                    SettingsKeys.KEY_CLOUD_LIBRARY_ENABLED, true);
            boolean autoReport = cloudLibraryEnabled
                    && prefs.getBoolean(SettingsKeys.KEY_AUTO_REPORT, false);
            String localMode = prefs.getString(
                    SettingsKeys.KEY_LOCAL_LIBRARY_MODE,
                    SettingsKeys.LOCAL_LIBRARY_MODE_MODULE);
            String localDir = prefs.getString(SettingsKeys.KEY_LOCAL_LIBRARY_DIR, "");
            return new ModuleSettings(
                    prefs.getBoolean(SettingsKeys.KEY_ENABLED, true),
                    prefs.getBoolean(SettingsKeys.KEY_WRITE_LYRICON, false),
                    prefs.getBoolean(SettingsKeys.KEY_DEBUG_LOG, false),
                    prefs.getBoolean(SettingsKeys.KEY_TOAST_FEEDBACK, true),
                    SettingsKeys.migrateAutoReport(
                            savedDomain, legacyReportUrl, autoReport),
                    SettingsKeys.migrateWorkerBase(savedDomain, legacyReportUrl),
                    cloudLibraryEnabled,
                    prefs.getBoolean(SettingsKeys.KEY_LOCAL_LIBRARY_ENABLED, true),
                    localMode,
                    localDir);
        } catch (Throwable ignored) {
            return defaults();
        }
    }

    private static ModuleSettings defaults() {
        return new ModuleSettings(
                true, false, false, true, false, SettingsKeys.DEFAULT_WORKER_BASE_URL,
                true, true, SettingsKeys.LOCAL_LIBRARY_MODE_MODULE, "");
    }
}
