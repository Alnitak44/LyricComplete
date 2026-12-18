package dev.lyricpatch.probe;

import java.net.URI;
import java.util.Locale;

/**
 * SharedPreference keys shared by the settings activity and the module.
 *
 * The activity keeps the editable copy in its own Context and mirrors it to
 * libxposed remote preferences; the hooked process reads that same group.
 * The group and key names must stay stable.
 */
public final class SettingsKeys {
    public static final String PREFS_NAME = "settings";
    public static final String KEY_ENABLED = "enabled";
    public static final String KEY_WRITE_LYRICON = "write_lyricon";
    public static final String KEY_DEBUG_LOG = "debug_log";
    public static final String KEY_TOAST_FEEDBACK = "toast_feedback";
    public static final String KEY_AUTO_REPORT = "auto_report";
    public static final String KEY_WORKER_DOMAIN = "worker_domain";
    public static final String KEY_CLOUD_LIBRARY_ENABLED = "cloud_library_enabled";
    public static final String KEY_LOCAL_LIBRARY_ENABLED = "local_library_enabled";
    public static final String KEY_LOCAL_LIBRARY_MODE = "local_library_mode";
    public static final String KEY_LOCAL_LIBRARY_DIR = "local_library_dir";

    public static final String LOCAL_LIBRARY_MODE_MODULE = "module";
    public static final String LOCAL_LIBRARY_MODE_CUSTOM = "custom";
    public static final String MODULE_LIBRARY_PATH =
            "/storage/emulated/0/Android/data/com.netease.cloudmusic/files/LyricPatch/community";

    /** Retained only to migrate installations upgraded from 0.2.16 or older. */
    @Deprecated
    public static final String KEY_REPORT_URL = "report_url";

    public static final String DEFAULT_WORKER_HOST = "lyriccomplete.ruzmarin.xyz";
    public static final String DEFAULT_WORKER_BASE_URL = "https://" + DEFAULT_WORKER_HOST;
    public static final String DEFAULT_SOURCE_URL =
            DEFAULT_WORKER_BASE_URL + "/lyrics/{id}.lrc";
    public static final String DEFAULT_REPORT_URL = DEFAULT_WORKER_BASE_URL + "/report";

    /**
     * Accepts a bare domain or a full http(s) URL and reduces it to an origin.
     * Query strings, fragments and paths are discarded so clients always use
     * the fixed Worker endpoints. Returns null for an invalid value.
     */
    public static String normalizeWorkerBase(String value) {
        String raw = cleanWorkerInput(value);
        if (raw.isEmpty()) {
            return DEFAULT_WORKER_BASE_URL;
        }
        URI uri = parseHttpUri(raw);
        String host = normalizedHost(uri);
        if (uri == null || host == null) {
            return null;
        }
        return buildBase(uri, host);
    }

    public static String normalizeWorkerBaseOrDefault(String value) {
        String normalized = normalizeWorkerBase(value);
        return normalized == null ? DEFAULT_WORKER_BASE_URL : normalized;
    }

    /**
     * Moves old report URLs to the unified service domain. A custom legacy host
     * is kept only when it already used the standard /report endpoint. Retired
     * hosts, nonstandard endpoints and malformed values fall back to the
     * built-in Worker so lyric fetching never targets an unrelated service.
     */
    public static String migrateWorkerBase(String savedDomain, String legacyReportUrl) {
        String saved = savedDomain == null ? "" : savedDomain.trim();
        if (!saved.isEmpty()) {
            URI uri = parseHttpUri(saved);
            String host = normalizedHost(uri);
            if (uri == null || host == null || isRetiredHost(host)) {
                return DEFAULT_WORKER_BASE_URL;
            }
            return buildBase(uri, host);
        }
        String legacy = legacyReportUrl == null ? "" : legacyReportUrl.trim();
        if (legacy.isEmpty()) {
            return DEFAULT_WORKER_BASE_URL;
        }
        URI uri = parseHttpUri(legacy);
        String host = normalizedHost(uri);
        if (uri == null || host == null || isRetiredHost(host)) {
            return DEFAULT_WORKER_BASE_URL;
        }
        if (!isStandardLegacyReportEndpoint(uri)) {
            return DEFAULT_WORKER_BASE_URL;
        }
        return buildBase(uri, host);
    }

    /**
     * Keeps the user's auto-report choice through migration, except when the
     * legacy endpoint cannot be represented by the fixed /report path (for
     * example an explicit empty value, a custom path, or a query token).
     */
    public static boolean migrateAutoReport(String savedDomain, String legacyReportUrl,
                                            boolean autoReport) {
        if (!autoReport) {
            return false;
        }
        String saved = savedDomain == null ? "" : savedDomain.trim();
        if (!saved.isEmpty()) {
            return normalizeWorkerBase(saved) != null;
        }
        if (legacyReportUrl == null) {
            return true;
        }
        String legacy = legacyReportUrl.trim();
        if (legacy.isEmpty()) {
            return false;
        }
        URI uri = parseHttpUri(legacy);
        return normalizedHost(uri) != null && isStandardLegacyReportEndpoint(uri);
    }

    public static String displayWorkerDomain(String baseUrl) {
        return normalizeWorkerBaseOrDefault(baseUrl);
    }

    public static String lyricsUrl(String baseUrl, long musicId) {
        return normalizeWorkerBaseOrDefault(baseUrl) + "/lyrics/" + musicId + ".lrc";
    }

    public static String reportUrl(String baseUrl) {
        return normalizeWorkerBaseOrDefault(baseUrl) + "/report";
    }

    public static boolean isOfficialWorkerBase(String baseUrl) {
        return DEFAULT_WORKER_BASE_URL.equals(normalizeWorkerBase(baseUrl));
    }

    public static String normalizeLocalLibraryMode(String value) {
        return LOCAL_LIBRARY_MODE_CUSTOM.equals(value)
                ? LOCAL_LIBRARY_MODE_CUSTOM : LOCAL_LIBRARY_MODE_MODULE;
    }

    public static String normalizeLocalLibraryDir(String value) {
        String raw = value == null ? "" : value.trim();
        if (raw.isEmpty() || !raw.startsWith("/")) {
            return "";
        }
        for (int i = 0; i < raw.length(); i++) {
            if (Character.isISOControl(raw.charAt(i))) {
                return "";
            }
        }
        return raw;
    }

    private static URI parseHttpUri(String raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (Character.isWhitespace(c) || Character.isISOControl(c)) {
                return null;
            }
        }
        String normalized;
        String lower = raw.toLowerCase(Locale.ROOT);
        if (lower.startsWith("//")) {
            normalized = "https:" + raw;
        } else if (lower.startsWith("https:")) {
            normalized = "https://" + stripLeadingSlashes(raw.substring(6));
        } else if (lower.startsWith("http:")) {
            normalized = "http://" + stripLeadingSlashes(raw.substring(5));
        } else if (lower.contains("://")) {
            return null;
        } else {
            normalized = "https://" + raw;
        }
        try {
            URI uri = new URI(normalized);
            String scheme = uri.getScheme();
            if (scheme == null || uri.isOpaque() || uri.getRawUserInfo() != null) {
                return null;
            }
            scheme = scheme.toLowerCase(Locale.ROOT);
            if (!"http".equals(scheme) && !"https".equals(scheme)) {
                return null;
            }
            int port = uri.getPort();
            if (port == 0 || port > 65535) {
                return null;
            }
            return uri;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String cleanWorkerInput(String value) {
        if (value == null) {
            return "";
        }
        String s = value.replace("\uFEFF", "")
                .replace("\u200B", "")
                .replace("\u200C", "")
                .replace("\u200D", "")
                .replace("\u2060", "")
                .replace('\u00A0', ' ')
                .trim();
        while (s.length() >= 2) {
            char first = s.charAt(0);
            char last = s.charAt(s.length() - 1);
            boolean wrapped = (first == '"' && last == '"')
                    || (first == '\'' && last == '\'')
                    || (first == '<' && last == '>')
                    || (first == '“' && last == '”')
                    || (first == '「' && last == '」');
            if (!wrapped) {
                break;
            }
            s = s.substring(1, s.length() - 1).trim();
        }
        s = s.replace('：', ':')
                .replace('／', '/')
                .replace('．', '.')
                .replace('。', '.')
                .replaceAll("\\s*:\\s*/\\s*/\\s*", "://");
        while (!s.isEmpty()) {
            char last = s.charAt(s.length() - 1);
            if (last == ',' || last == '，' || last == ';' || last == '；') {
                s = s.substring(0, s.length() - 1).trim();
            } else {
                break;
            }
        }
        return s;
    }

    private static String stripLeadingSlashes(String value) {
        int index = 0;
        while (index < value.length() && value.charAt(index) == '/') {
            index++;
        }
        return value.substring(index);
    }

    private static String normalizedHost(URI uri) {
        if (uri == null) {
            return null;
        }
        String host = uri.getHost();
        if (host == null || host.isEmpty()) {
            return null;
        }
        host = host.toLowerCase(Locale.ROOT);
        if (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);
        }
        if (host.startsWith("[")) {
            return host.endsWith("]") && host.length() > 2
                    && host.substring(1, host.length() - 1).matches("[0-9a-f:.]+")
                    ? host : null;
        }
        if (host.length() > 253) {
            return null;
        }
        String[] labels = host.split("\\.", -1);
        for (String label : labels) {
            if (label.isEmpty() || label.length() > 63
                    || label.startsWith("-") || label.endsWith("-")
                    || !label.matches("[a-z0-9-]+")) {
                return null;
            }
        }
        return host;
    }

    private static String buildBase(URI uri, String host) {
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        int port = uri.getPort();
        boolean defaultPort = port < 0
                || ("https".equals(scheme) && port == 443)
                || ("http".equals(scheme) && port == 80);
        return scheme + "://" + host + (defaultPort ? "" : ":" + port);
    }

    private static boolean isRetiredHost(String host) {
        return "lyriccomplete.nayo.indevs.in".equals(host)
                || "lyriccomplete.naayo.workers.dev".equals(host);
    }

    private static boolean isStandardLegacyReportEndpoint(URI uri) {
        return "/report".equals(uri.getRawPath())
                && uri.getRawQuery() == null
                && uri.getRawFragment() == null;
    }

    private SettingsKeys() {
    }
}
