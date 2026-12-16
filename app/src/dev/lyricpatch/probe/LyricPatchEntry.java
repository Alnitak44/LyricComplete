package dev.lyricpatch.probe;

import android.content.SharedPreferences;

import io.github.libxposed.api.XposedModule;

/**
 * libxposed modern API 102 entry point.
 *
 * <p>LSPosed discovers this class through {@code META-INF/xposed/java_init.list}
 * and only calls {@link #onModuleLoaded} and {@link #onPackageReady} after the
 * framework has attached itself. Do not initialize the module before those
 * callbacks.</p>
 */
public final class LyricPatchEntry extends XposedModule {
    private static final String TARGET = "com.netease.cloudmusic";
    private static final String TAG = "LyricPatch";

    private static volatile LyricPatchEntry sInstance;
    private static volatile SharedPreferences sRemotePrefs;
    private String processName;

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        sInstance = this;
        processName = param == null ? null : param.getProcessName();
        try {
            sRemotePrefs = getRemotePreferences(SettingsKeys.PREFS_NAME);
        } catch (Throwable t) {
            sRemotePrefs = null;
        }
    }

    @Override
    public void onPackageReady(PackageReadyParam param) {
        try {
            if (param == null || !TARGET.equals(param.getPackageName())) {
                return;
            }
            if (processName != null && !TARGET.equals(processName)) {
                return;
            }
            AppContext.install(this, param.getApplicationInfo());
            ModuleSettings settings = ModuleSettings.load();
            if (!settings.enabled) {
                LpLog.info("module disabled in settings, process=" + processName);
                return;
            }
            LpLog.info("module loaded version=" + ModuleSettings.VERSION_NAME
                    + " process=" + processName);
            LyricPatchEngine.install(param.getClassLoader());
        } catch (Throwable t) {
            LpLog.error("onPackageReady", t);
        }
    }

    static XposedModule module() {
        return sInstance;
    }

    static SharedPreferences remotePrefs() {
        SharedPreferences prefs = sRemotePrefs;
        if (prefs != null) {
            return prefs;
        }
        XposedModule module = sInstance;
        if (module == null) {
            return null;
        }
        try {
            prefs = module.getRemotePreferences(SettingsKeys.PREFS_NAME);
            sRemotePrefs = prefs;
        } catch (Throwable ignored) {
            prefs = null;
        }
        return prefs;
    }

    static void log(int priority, String message) {
        XposedModule module = sInstance;
        if (module != null) {
            try {
                module.log(priority, TAG, message);
            } catch (Throwable ignored) {
            }
        }
    }
}
