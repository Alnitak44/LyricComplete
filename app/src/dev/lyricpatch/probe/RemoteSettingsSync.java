package dev.lyricpatch.probe;

import android.content.Context;
import android.content.SharedPreferences;

import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;

/**
 * The modern API stores module settings in LSPosed remote preferences. The
 * settings page keeps its local SharedPreferences as the editable copy and
 * mirrors every value through the libxposed service connection.
 */
final class RemoteSettingsSync {
    private static final Object LOCK = new Object();
    private static Context sContext;
    private static XposedService sService;
    private static boolean sRegistered;

    private RemoteSettingsSync() {
    }

    static void register(Context context) {
        if (context == null) {
            return;
        }
        synchronized (LOCK) {
            sContext = context.getApplicationContext();
            if (sRegistered) {
                if (sService != null) {
                    syncLocked();
                }
                return;
            }
            sRegistered = true;
        }
        try {
            XposedServiceHelper.registerListener(new XposedServiceHelper.OnServiceListener() {
                @Override
                public void onServiceBind(XposedService service) {
                    synchronized (LOCK) {
                        sService = service;
                        syncLocked();
                    }
                }

                @Override
                public void onServiceDied(XposedService service) {
                    synchronized (LOCK) {
                        if (sService == service) {
                            sService = null;
                        }
                    }
                }
            });
        } catch (Throwable ignored) {
        }
    }

    static void syncNow(Context context) {
        if (context != null) {
            synchronized (LOCK) {
                sContext = context.getApplicationContext();
            }
        }
        synchronized (LOCK) {
            syncLocked();
        }
    }

    private static void syncLocked() {
        Context context = sContext;
        XposedService service = sService;
        if (context == null || service == null) {
            return;
        }
        try {
            SharedPreferences local = context.getSharedPreferences(
                    SettingsKeys.PREFS_NAME, Context.MODE_PRIVATE);
            SharedPreferences remote = service.getRemotePreferences(SettingsKeys.PREFS_NAME);
            if (remote == null) {
                return;
            }
            SharedPreferences.Editor editor = remote.edit();
            copyBoolean(local, editor, SettingsKeys.KEY_ENABLED, true);
            copyBoolean(local, editor, SettingsKeys.KEY_WRITE_LYRICON, false);
            copyBoolean(local, editor, SettingsKeys.KEY_DEBUG_LOG, false);
            copyBoolean(local, editor, SettingsKeys.KEY_TOAST_FEEDBACK, true);
            copyBoolean(local, editor, SettingsKeys.KEY_AUTO_REPORT, false);
            copyBoolean(local, editor, SettingsKeys.KEY_CLOUD_LIBRARY_ENABLED, true);
            copyBoolean(local, editor, SettingsKeys.KEY_LOCAL_LIBRARY_ENABLED, true);
            copyString(local, editor, SettingsKeys.KEY_LOCAL_LIBRARY_MODE,
                    SettingsKeys.LOCAL_LIBRARY_MODE_MODULE);
            copyString(local, editor, SettingsKeys.KEY_LOCAL_LIBRARY_DIR, "");
            copyString(local, editor, SettingsKeys.KEY_WORKER_DOMAIN,
                    SettingsKeys.DEFAULT_WORKER_BASE_URL);
            if (local.contains(SettingsKeys.KEY_REPORT_URL)) {
                copyString(local, editor, SettingsKeys.KEY_REPORT_URL, "");
            } else {
                editor.remove(SettingsKeys.KEY_REPORT_URL);
            }
            editor.commit();
        } catch (Throwable ignored) {
        }
    }

    private static void copyBoolean(SharedPreferences local,
                                    SharedPreferences.Editor editor,
                                    String key, boolean fallback) {
        editor.putBoolean(key, local.getBoolean(key, fallback));
    }

    private static void copyString(SharedPreferences local,
                                   SharedPreferences.Editor editor,
                                   String key, String fallback) {
        String value = local.getString(key, fallback);
        editor.putString(key, value == null ? fallback : value);
    }
}
