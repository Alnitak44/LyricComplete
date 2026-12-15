package dev.lyricpatch.probe;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public final class LyricPatchEntry implements IXposedHookLoadPackage {
    private static final String TARGET = "com.netease.cloudmusic";

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        try {
            if (lpparam == null || !TARGET.equals(lpparam.packageName)) {
                return;
            }
            if (lpparam.processName != null && !TARGET.equals(lpparam.processName)) {
                return;
            }
            ModuleSettings settings = ModuleSettings.load();
            if (!settings.enabled) {
                LpLog.info("module disabled in settings, process=" + lpparam.processName);
                return;
            }
            LpLog.info("module loaded version=" + ModuleSettings.VERSION_NAME
                    + " process=" + lpparam.processName);
            LyricPatchEngine.install(lpparam.classLoader);
        } catch (Throwable t) {
            LpLog.error("handleLoadPackage", t);
        }
    }
}
