package dev.lyricpatch.probe;

import android.app.AndroidAppHelper;
import android.app.Application;
import android.os.Environment;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import de.robv.android.xposed.XposedBridge;

/**
 * File log under the host app's external files dir:
 * files/LyricPatch/logs/lyricpatch.log.
 */
final class LpLog {
    private static final String TAG = "LyricPatch ";
    private static final String LOG_DIR = "LyricPatch/logs";
    private static final String LOG_NAME = "lyricpatch.log";
    private static final long MAX_FILE_BYTES = 1024L * 1024L;

    private LpLog() {
    }

    static String logFilePath() {
        File file = logFile();
        return file == null ? "" : file.getAbsolutePath();
    }

    static void info(String message) {
        write("I", message);
    }

    static void debug(ModuleSettings settings, String message) {
        if (settings != null && settings.debugLog) {
            write("D", message);
        }
    }

    static void error(String action, Throwable throwable) {
        write("E", action + " " + throwable);
    }

    private static File logFile() {
        try {
            Application app = AndroidAppHelper.currentApplication();
            File files = app == null ? null : app.getExternalFilesDir(null);
            if (files == null) {
                File storage = Environment.getExternalStorageDirectory();
                if (storage != null) {
                    files = new File(storage, "Android/data/com.netease.cloudmusic/files");
                }
            }
            if (files == null) {
                return null;
            }
            File dir = new File(files, LOG_DIR);
            if (!dir.exists() && !dir.mkdirs()) {
                return null;
            }
            return new File(dir, LOG_NAME);
        } catch (Throwable t) {
            return null;
        }
    }

    private static synchronized void write(String level, String message) {
        String timestamp = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
                .format(new Date());
        String line = timestamp + " " + level + "/" + Thread.currentThread().getName()
                + " " + message;
        try {
            File file = logFile();
            if (file == null) {
                throw new IllegalStateException("log file unavailable");
            }
            if (file.length() > MAX_FILE_BYTES) {
                File previous = new File(file.getParentFile(), "lyricpatch.prev.log");
                if (previous.exists()) {
                    previous.delete();
                }
                file.renameTo(previous);
            }
            FileOutputStream out = new FileOutputStream(file, true);
            try {
                out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
            } finally {
                out.close();
            }
        } catch (Throwable t) {
            try {
                XposedBridge.log(TAG + line);
            } catch (Throwable ignored) {
            }
        }
    }
}
