package dev.lyricpatch.probe;

import android.app.Application;

/**
 * Keeps the modern Xposed remote preferences in sync with the settings page.
 */
public final class LyricPatchApplication extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        RemoteSettingsSync.register(this);
    }
}
