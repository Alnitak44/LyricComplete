package dev.lyricpatch.probe;

import android.app.AndroidAppHelper;
import android.app.Application;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import dev.lyricpatch.probe.core.LyricsCodec;
import dev.lyricpatch.probe.core.LyricsDocument;

/**
 * Resolves community lyrics by music id. The local community directory is
 * checked first, then the configured Worker domain at the fixed
 * /lyrics/<id>.lrc endpoint. A small in-memory cache avoids querying the same
 * id again while the host process lives.
 */
final class CommunityRepository {
    interface Listener {
        void onDocumentAvailable(long musicId, LyricsDocument document);
    }

    private static final CommunityRepository INSTANCE = new CommunityRepository();
    private static final long FAILURE_TTL_MS = 30_000L;
    private static final int HTTP_CONNECT_TIMEOUT_MS = 4000;
    private static final int HTTP_READ_TIMEOUT_MS = 4000;

    private final ConcurrentHashMap<Long, LyricsDocument> cache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, FutureTask<LyricsDocument>> inflight =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Long> failures = new ConcurrentHashMap<>();
    private final ExecutorService executor = Executors.newFixedThreadPool(2, new ThreadFactory() {
        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "LyricPatch-community");
            thread.setDaemon(true);
            return thread;
        }
    });
    private volatile Listener listener;

    private CommunityRepository() {
    }

    static CommunityRepository get() {
        return INSTANCE;
    }

    void setListener(Listener listener) {
        this.listener = listener;
    }

    LyricsDocument cached(long musicId) {
        LyricsDocument document = cache.get(musicId);
        return document != null && document.getMusicId() == musicId ? document : null;
    }

    /** Starts a background request if the id is not cached or already in flight. */
    void prefetch(long musicId) {
        if (cached(musicId) != null) {
            return;
        }
        ModuleSettings settings = ModuleSettings.load();
        if (!settings.enabled || !hasAnyLibrary(settings)) {
            return;
        }
        if (recentlyFailed(musicId)) {
            return;
        }
        start(musicId, settings);
    }

    /**
     * Returns a cached document, starting/waiting for a request when allowed.
     * Callers on the main thread should pass a zero timeout and use prefetch().
     */
    LyricsDocument getBlocking(long musicId, long timeoutMs) {
        LyricsDocument document = cached(musicId);
        if (document != null) {
            return document;
        }
        ModuleSettings settings = ModuleSettings.load();
        if (!settings.enabled || !hasAnyLibrary(settings) || recentlyFailed(musicId)) {
            return null;
        }
        FutureTask<LyricsDocument> task = start(musicId, settings);
        if (task == null || timeoutMs <= 0L) {
            return null;
        }
        try {
            return task.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    void execute(Runnable runnable) {
        try {
            executor.execute(runnable);
        } catch (Throwable t) {
            LpLog.error("CommunityRepository.execute", t);
        }
    }

    private FutureTask<LyricsDocument> start(long musicId, final ModuleSettings settings) {
        FutureTask<LyricsDocument> existing = inflight.get(musicId);
        if (existing != null) {
            return existing;
        }
        FutureTask<LyricsDocument> task = new FutureTask<>(new Callable<LyricsDocument>() {
            @Override
            public LyricsDocument call() {
                return fetch(musicId, settings);
            }
        });
        FutureTask<LyricsDocument> previous = inflight.putIfAbsent(musicId, task);
        if (previous != null) {
            return previous;
        }
        try {
            executor.execute(task);
        } catch (Throwable t) {
            inflight.remove(musicId, task);
            LpLog.error("CommunityRepository.start", t);
            return null;
        }
        return task;
    }

    private LyricsDocument fetch(long musicId, ModuleSettings settings) {
        try {
            LyricsDocument document = readLocal(musicId, settings);
            boolean definitiveMiss = false;
            if (document == null && settings.cloudLibraryEnabled) {
                HttpResult http = readHttp(musicId, settings);
                document = http.document;
                definitiveMiss = http.definitiveMiss;
            }
            if (document != null) {
                document = LyricsCodec.withFixedNotice(document);
                cache.put(musicId, document);
                failures.remove(musicId);
                Listener current = listener;
                if (current != null) {
                    current.onDocumentAvailable(musicId, document);
                }
                return document;
            }
            failures.put(musicId, System.currentTimeMillis());
            if (definitiveMiss) {
                LpLog.info("community miss id=" + musicId);
                ReportClient.get().report(musicId, settings);
            }
            return null;
        } catch (Throwable t) {
            failures.put(musicId, System.currentTimeMillis());
            LpLog.debug(settings, "community fetch failed id=" + musicId + " " + t);
            return null;
        } finally {
            inflight.remove(musicId);
        }
    }

    private boolean recentlyFailed(long musicId) {
        Long when = failures.get(musicId);
        return when != null && System.currentTimeMillis() - when < FAILURE_TTL_MS;
    }

    private static boolean hasAnyLibrary(ModuleSettings settings) {
        return settings.cloudLibraryEnabled || settings.localLibraryEnabled;
    }

    private LyricsDocument readLocal(long musicId, ModuleSettings settings) {
        File file = localCommunityFile(musicId, settings);
        if (file == null || !file.isFile()) {
            return null;
        }
        try {
            long length = file.length();
            if (length <= 0L || length > LyricsCodec.MAX_INPUT_CHARS) {
                return null;
            }
            byte[] bytes = Files.readAllBytes(file.toPath());
            LyricsDocument document = LyricsCodec.parseCommunity(
                    musicId, new String(bytes, StandardCharsets.UTF_8));
            LpLog.info("community local hit id=" + musicId
                    + " weight=" + document.getWeight()
                    + " lines=" + document.getLineCount());
            return document;
        } catch (Throwable t) {
            LpLog.debug(settings, "community local parse failed id=" + musicId + " " + t);
            return null;
        }
    }

    private static final class HttpResult {
        final LyricsDocument document;
        final boolean definitiveMiss;

        HttpResult(LyricsDocument document, boolean definitiveMiss) {
            this.document = document;
            this.definitiveMiss = definitiveMiss;
        }

        static HttpResult hit(LyricsDocument document) {
            return new HttpResult(document, false);
        }

        static HttpResult miss(boolean definitive) {
            return new HttpResult(null, definitive);
        }
    }

    private HttpResult readHttp(long musicId, ModuleSettings settings) {
        return readHttpOne(
                musicId, SettingsKeys.lyricsUrl(settings.workerBaseUrl, musicId), settings);
    }

    private HttpResult readHttpOne(long musicId, String sourceUrl, ModuleSettings settings) {
        HttpURLConnection connection = null;
        try {
            String value = sourceUrl;
            URL url = new URL(value);
            String protocol = url.getProtocol();
            if (!"http".equalsIgnoreCase(protocol) && !"https".equalsIgnoreCase(protocol)) {
                return HttpResult.miss(false);
            }
            connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(HTTP_CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(HTTP_READ_TIMEOUT_MS);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("Accept", "text/plain");
            connection.setRequestProperty("User-Agent", "LyricPatch/" + ModuleSettings.VERSION_NAME);
            int code = connection.getResponseCode();
            if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                LpLog.debug(settings, "community http miss id=" + musicId + " code=404 url=" + value);
                return HttpResult.miss(true);
            }
            if (code != HttpURLConnection.HTTP_OK) {
                LpLog.debug(settings, "community http miss id=" + musicId + " code=" + code + " url=" + value);
                return HttpResult.miss(false);
            }
            String text = readLimited(connection.getInputStream(), LyricsCodec.MAX_INPUT_CHARS);
            try {
                LyricsDocument document = LyricsCodec.parseCommunity(musicId, text);
                LpLog.info("community http hit id=" + musicId
                        + " weight=" + document.getWeight()
                        + " lines=" + document.getLineCount()
                        + " url=" + value);
                return HttpResult.hit(document);
            } catch (Throwable parseError) {
                // The server answered with a payload that is not usable. That
                // is a definitive community miss, not a transport failure.
                LpLog.debug(settings, "community http invalid id=" + musicId + " url=" + value + " " + parseError);
                return HttpResult.miss(true);
            }
        } catch (Throwable t) {
            LpLog.debug(settings, "community http failed id=" + musicId + " url=" + sourceUrl + " " + t);
            return HttpResult.miss(false);
        } finally {
            if (connection != null) {
                try {
                    connection.disconnect();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static String readLimited(InputStream input, int maxBytes) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int total = 0;
        int read;
        try {
            while ((read = input.read(buffer)) != -1) {
                total += read;
                if (total > maxBytes) {
                    throw new IOException("response exceeds " + maxBytes + " bytes");
                }
                output.write(buffer, 0, read);
            }
        } finally {
            input.close();
        }
        return new String(output.toByteArray(), StandardCharsets.UTF_8);
    }

    private static File localCommunityFile(long musicId, ModuleSettings settings) {
        try {
            if (settings == null || !settings.localLibraryEnabled) {
                return null;
            }
            if (SettingsKeys.LOCAL_LIBRARY_MODE_CUSTOM.equals(settings.localLibraryMode)) {
                String directory = settings.localLibraryDir;
                if (directory == null || directory.isEmpty()) {
                    return null;
                }
                File custom = new File(directory);
                if (!custom.isAbsolute()) {
                    return null;
                }
                return new File(custom, Long.toString(musicId) + ".lrc");
            }
            Application application = AndroidAppHelper.currentApplication();
            if (application == null) {
                return null;
            }
            File files = application.getExternalFilesDir(null);
            if (files == null) {
                return null;
            }
            return new File(new File(new File(files, "LyricPatch"), "community"),
                    Long.toString(musicId) + ".lrc");
        } catch (Throwable t) {
            return null;
        }
    }
}
