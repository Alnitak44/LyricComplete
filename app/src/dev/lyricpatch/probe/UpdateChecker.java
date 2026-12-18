package dev.lyricpatch.probe;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Reads the latest public GitHub Release and compares it with this build. */
final class UpdateChecker {
    static final String REPOSITORY_URL =
            "https://github.com/Alnitak44/LyricComplete";
    private static final String RELEASES_API =
            "https://api.github.com/repos/Alnitak44/LyricComplete/releases/latest";
    private static final int CONNECT_TIMEOUT_MS = 6000;
    private static final int READ_TIMEOUT_MS = 6000;
    private static final int MAX_RESPONSE_BYTES = 256 * 1024;

    static final class Result {
        final boolean updateAvailable;
        final String version;
        final String releaseUrl;
        final String downloadUrl;
        final String error;

        Result(boolean updateAvailable, String version, String releaseUrl,
               String downloadUrl, String error) {
            this.updateAvailable = updateAvailable;
            this.version = version;
            this.releaseUrl = releaseUrl;
            this.downloadUrl = downloadUrl;
            this.error = error;
        }

        static Result failure(String error) {
            return new Result(false, "", "", "", error == null ? "未知错误" : error);
        }
    }

    private UpdateChecker() {
    }

    static Result check(String currentVersion) {
        HttpURLConnection connection = null;
        try {
            URL url = new URL(RELEASES_API);
            connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
            connection.setRequestProperty("User-Agent", "LyricPatch/" + currentVersion);

            int code = connection.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                return Result.failure("HTTP " + code);
            }
            String body = readLimited(connection.getInputStream(), MAX_RESPONSE_BYTES);
            JSONObject root = new JSONObject(body);
            String latest = normalizeVersion(root.optString("tag_name", ""));
            if (latest.isEmpty()) {
                return Result.failure("响应缺少版本号");
            }

            String releaseUrl = root.optString("html_url", "").trim();
            String downloadUrl = findApkUrl(root.optJSONArray("assets"));
            if (downloadUrl.isEmpty()) {
                downloadUrl = releaseUrl;
            }
            boolean newer = compareVersions(latest, normalizeVersion(currentVersion)) > 0;
            return new Result(newer, latest, releaseUrl, downloadUrl, "");
        } catch (Throwable t) {
            return Result.failure(t.getClass().getSimpleName());
        } finally {
            if (connection != null) {
                try {
                    connection.disconnect();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static String findApkUrl(JSONArray assets) {
        if (assets == null) {
            return "";
        }
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset == null) {
                continue;
            }
            String name = asset.optString("name", "");
            String url = asset.optString("browser_download_url", "").trim();
            if (name.endsWith(".apk") && url.startsWith("https://")) {
                return url;
            }
        }
        return "";
    }

    static String normalizeVersion(String value) {
        String version = value == null ? "" : value.trim();
        if (version.startsWith("v") || version.startsWith("V")) {
            version = version.substring(1).trim();
        }
        int dash = version.indexOf('-');
        if (dash > 0) {
            version = version.substring(0, dash);
        }
        return version;
    }

    static int compareVersions(String left, String right) {
        String[] a = normalizeVersion(left).split("\\.");
        String[] b = normalizeVersion(right).split("\\.");
        int length = Math.max(a.length, b.length);
        for (int i = 0; i < length; i++) {
            int av = parsePart(a, i);
            int bv = parsePart(b, i);
            if (av != bv) {
                return av < bv ? -1 : 1;
            }
        }
        return 0;
    }

    private static int parsePart(String[] parts, int index) {
        if (index >= parts.length) {
            return 0;
        }
        String digits = parts[index].replaceAll("[^0-9].*$", "");
        if (digits.isEmpty()) {
            return 0;
        }
        try {
            return Math.max(0, Integer.parseInt(digits));
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private static String readLimited(InputStream input, int maxBytes) throws IOException {
        try (InputStream stream = input) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int total = 0;
            int read;
            while ((read = stream.read(buffer)) != -1) {
                total += read;
                if (total > maxBytes) {
                    throw new IOException("response too large");
                }
                output.write(buffer, 0, read);
            }
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
