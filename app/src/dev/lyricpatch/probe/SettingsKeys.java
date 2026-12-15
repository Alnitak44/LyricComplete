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
     * Primary Worker host. The old *.workers.dev hostname is DNS-poisoned on
     * some mobile networks, so the same Worker is also bound to this custom
     * domain (see worker/wrangler.toml).
     */
    public static final String WORKER_HOST = "https://lyriccomplete.nayo.indevs.in";
    public static final String LEGACY_WORKER_HOST = "https://lyriccomplete.naayo.workers.dev";

    /**
     * Community lyric sources, tried in order. The Worker proxies GitHub
     * (and is reachable where raw.githubusercontent.com is reset); the CDN
     * and raw URLs are fallbacks.
     */
    public static final String[] SOURCE_URLS = {
            WORKER_HOST + "/lyrics/{id}.lrc",
            "https://cdn.jsdelivr.net/gh/Alnitak44/LyricComplete@main/data/{shard}/{id}.lrc",
            "https://raw.githubusercontent.com/Alnitak44/LyricComplete/main/data/{shard}/{id}.lrc"
    };

    public static final String DEFAULT_SOURCE_URL = SOURCE_URLS[0];

    public static final String DEFAULT_REPORT_URL = WORKER_HOST + "/report";

    /** Rewrites a saved workers.dev report URL to the custom-domain host. */
    public static String migrateLegacyReportUrl(String value) {
        if (value == null) {
            return DEFAULT_REPORT_URL;
        }
        String trimmed = value.trim();
        if (trimmed.startsWith(LEGACY_WORKER_HOST)) {
            return WORKER_HOST + trimmed.substring(LEGACY_WORKER_HOST.length());
        }
        return trimmed;
    }

    private SettingsKeys() {
    }
}
