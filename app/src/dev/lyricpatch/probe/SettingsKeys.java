package dev.lyricpatch.probe;

/**
 * SharedPreference keys shared by the settings activity and the Xposed module.
 *
 * The activity writes these through its own Context. The module reads the same
 * file through XSharedPreferences, so the file name and key names must stay
 * stable.
 */
public final class SettingsKeys {
    public static final String PREFS_NAME = "settings";
    public static final String KEY_ENABLED = "enabled";
    public static final String KEY_WRITE_LYRICON = "write_lyricon";
    public static final String KEY_DEBUG_LOG = "debug_log";
    public static final String KEY_TOAST_FEEDBACK = "toast_feedback";
    public static final String KEY_AUTO_REPORT = "auto_report";
    public static final String KEY_REPORT_URL = "report_url";

    /**
     * Default community lyrics source: this repository's data/ directory,
     * sharded by the last two digits of the music id.
     */
    public static final String DEFAULT_SOURCE_URL =
            "https://raw.githubusercontent.com/Alnitak44/LyricComplete/main/data/{shard}/{id}.json";

    /**
     * Default auto-report endpoint: the LyricComplete Worker deployed on
     * Cloudflare Workers. Only used when the "auto report" switch is on.
     */
    public static final String DEFAULT_REPORT_URL =
            "https://lyriccomplete.naayo.workers.dev/report";

    private SettingsKeys() {
    }
}
