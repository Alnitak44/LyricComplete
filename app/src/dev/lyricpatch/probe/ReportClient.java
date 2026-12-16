package dev.lyricpatch.probe;

import android.app.AndroidAppHelper;
import android.app.Application;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Optional "auto report": tells the configured Worker domain that a song has
 * no usable official lyrics and no community document yet. Only the numeric
 * music id and client version are sent. Enabled only when the user turns it on.
 */
final class ReportClient {
    interface Listener {
        void onReportSucceeded(long musicId);
    }

    private static final ReportClient INSTANCE = new ReportClient();
    private static final long ATTEMPT_TTL_MS = 60_000L;
    private static final int HTTP_CONNECT_TIMEOUT_MS = 3000;
    private static final int HTTP_READ_TIMEOUT_MS = 8000;
    private static final int REPORT_ATTEMPTS = 2;
    private static final long REPORT_RETRY_DELAY_MS = 700L;

    private final Set<Long> reported = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<Long, Long> attempts = new ConcurrentHashMap<>();
    private final AtomicBoolean loaded = new AtomicBoolean(false);
    private final Object fileLock = new Object();
    private volatile Listener listener;

    private ReportClient() {
    }

    static ReportClient get() {
        return INSTANCE;
    }

    void setListener(Listener listener) {
        this.listener = listener;
    }

    boolean wasReported(long musicId) {
        return isReported(musicId);
    }

    /**
     * Called only after an official weight-0 result produced no community
     * document. Never throws, never blocks the caller.
     */
    void report(long musicId, ModuleSettings settings) {
        if (musicId <= 0L || settings == null || !settings.autoReport) {
            return;
        }
        final String url = settings.reportUrl;
        if (url.isEmpty()) {
            return;
        }
        if (isReported(musicId)) {
            return;
        }
        long now = System.currentTimeMillis();
        Long last = attempts.get(musicId);
        if (last != null && now - last < ATTEMPT_TTL_MS) {
            return;
        }
        attempts.put(musicId, now);
        LpLog.info("report queued id=" + musicId);
        CommunityRepository.get().execute(new Runnable() {
            @Override
            public void run() {
                send(musicId, url, settings);
            }
        });
    }

    private boolean isReported(long musicId) {
        if (reported.contains(musicId)) {
            return true;
        }
        loadReported();
        return reported.contains(musicId);
    }

    private void loadReported() {
        if (loaded.get()) {
            return;
        }
        synchronized (fileLock) {
            if (loaded.get()) {
                return;
            }
            File file = stateFile();
            if (file != null && file.isFile()) {
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                        new FileInputStream(file), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        String value = line.trim();
                        if (value.isEmpty()) {
                            continue;
                        }
                        try {
                            reported.add(Long.parseLong(value));
                        } catch (NumberFormatException ignored) {
                        }
                    }
                } catch (Throwable t) {
                    LpLog.error("ReportClient.load", t);
                }
            }
            loaded.set(true);
        }
    }

    private void send(long musicId, String url, ModuleSettings settings) {
        for (int attempt = 1; attempt <= REPORT_ATTEMPTS; attempt++) {
            SendResult result = sendOnce(musicId, url, settings, attempt);
            if (result.success) {
                onReportSucceeded(musicId, result.code, settings);
                return;
            }
            if (!result.retryable || attempt >= REPORT_ATTEMPTS) {
                return;
            }
            try {
                Thread.sleep(REPORT_RETRY_DELAY_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private static final class SendResult {
        final boolean success;
        final boolean retryable;
        final int code;

        SendResult(boolean success, boolean retryable, int code) {
            this.success = success;
            this.retryable = retryable;
            this.code = code;
        }
    }

    private SendResult sendOnce(long musicId, String url, ModuleSettings settings, int attempt) {
        HttpURLConnection connection = null;
        try {
            URL target = new URL(url);
            String protocol = target.getProtocol();
            if (!"http".equalsIgnoreCase(protocol) && !"https".equalsIgnoreCase(protocol)) {
                return new SendResult(false, false, -1);
            }
            String body = "{\"musicId\":" + musicId
                    + ",\"client\":\"LyricPatch\",\"version\":\""
                    + ModuleSettings.VERSION_NAME + "\"}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);

            connection = (HttpURLConnection) target.openConnection();
            connection.setConnectTimeout(HTTP_CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(HTTP_READ_TIMEOUT_MS);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("User-Agent", "LyricPatch/" + ModuleSettings.VERSION_NAME);
            connection.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream output = connection.getOutputStream()) {
                output.write(bytes);
            }

            int code = connection.getResponseCode();
            drain(connection, code);
            if (code >= 200 && code < 300) {
                return new SendResult(true, false, code);
            }
            LpLog.info("report http id=" + musicId + " code=" + code
                    + " attempt=" + attempt);
            boolean retryable = code == 408 || code >= 500;
            return new SendResult(false, retryable, code);
        } catch (Throwable t) {
            LpLog.info("report attempt failed id=" + musicId + " attempt=" + attempt
                    + " " + t);
            return new SendResult(false, true, -1);
        } finally {
            if (connection != null) {
                try {
                    connection.disconnect();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private void onReportSucceeded(long musicId, int code, ModuleSettings settings) {
        markReported(musicId);
        LpLog.info("report ok id=" + musicId + " code=" + code);
        LpToast.show(settings, "LyricPatch：已上报缺失歌词（ID " + musicId + "）");
        Listener current = listener;
        if (current != null) {
            try {
                current.onReportSucceeded(musicId);
            } catch (Throwable t) {
                LpLog.error("report listener", t);
            }
        }
    }

    private static void drain(HttpURLConnection connection, int code) {
        InputStream stream = null;
        try {
            stream = code >= 400 ? connection.getErrorStream() : connection.getInputStream();
            if (stream == null) {
                return;
            }
            byte[] buffer = new byte[1024];
            int total = 0;
            int read;
            while (total < 4096 && (read = stream.read(buffer)) != -1) {
                total += read;
            }
        } catch (Throwable ignored) {
        } finally {
            if (stream != null) {
                try {
                    stream.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private void markReported(long musicId) {
        synchronized (fileLock) {
            if (!reported.add(musicId)) {
                return;
            }
            File file = stateFile();
            if (file == null) {
                return;
            }
            try {
                File parent = file.getParentFile();
                if (parent != null && !parent.exists()) {
                    parent.mkdirs();
                }
                try (FileOutputStream output = new FileOutputStream(file, true)) {
                    output.write((musicId + "\n").getBytes(StandardCharsets.UTF_8));
                    output.flush();
                    output.getFD().sync();
                }
            } catch (Throwable t) {
                LpLog.error("ReportClient.save", t);
            }
        }
    }

    private static File stateFile() {
        try {
            Application application = AndroidAppHelper.currentApplication();
            if (application == null) {
                return null;
            }
            File files = application.getExternalFilesDir(null);
            if (files == null) {
                return null;
            }
            return new File(new File(files, "LyricPatch"), "reported.txt");
        } catch (Throwable t) {
            return null;
        }
    }
}
