package dev.lyricpatch.probe;

import android.app.Application;
import android.app.Instrumentation;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.Environment;

import java.io.File;
import java.lang.reflect.Method;

import io.github.libxposed.api.XposedModule;

/**
 * Gives hooks access to the host application context without the legacy
 * AndroidAppHelper class. The modern API removes AndroidAppHelper, so capture
 * the Application from the framework creation path and keep a reflection
 * fallback for calls that happen later.
 */
final class AppContext {
    private static volatile Application sApplication;
    private static volatile ApplicationInfo sAppInfo;
    private static volatile boolean sInstalled;

    private AppContext() {
    }

    static void install(XposedModule module, ApplicationInfo appInfo) {
        if (appInfo != null) {
            sAppInfo = appInfo;
        }
        if (sInstalled) {
            return;
        }
        sInstalled = true;

        // onPackageReady is called before Application is created. Hooking
        // Application.attach catches the instance before any app code runs.
        try {
            Method attach = Application.class.getDeclaredMethod("attach", Context.class);
            attach.setAccessible(true);
            module.hook(attach).intercept(chain -> {
                Object result = chain.proceed();
                Object self = chain.getThisObject();
                if (self instanceof Application) {
                    sApplication = (Application) self;
                }
                return result;
            });
        } catch (Throwable ignored) {
        }

        // A second chance for ROMs where attach is not intercepted.
        try {
            Method callCreate = Instrumentation.class.getDeclaredMethod(
                    "callApplicationOnCreate", Application.class);
            callCreate.setAccessible(true);
            module.hook(callCreate).intercept(chain -> {
                Object result = chain.proceed();
                Object arg = chain.getArg(0);
                if (arg instanceof Application) {
                    sApplication = (Application) arg;
                }
                return result;
            });
        } catch (Throwable ignored) {
        }
    }

    static Application currentApplication() {
        Application application = sApplication;
        if (application != null) {
            return application;
        }
        try {
            Class<?> activityThread = Class.forName("android.app.ActivityThread");
            Method currentApplication = activityThread.getDeclaredMethod("currentApplication");
            currentApplication.setAccessible(true);
            Object value = currentApplication.invoke(null);
            if (value instanceof Application) {
                sApplication = (Application) value;
                return sApplication;
            }
        } catch (Throwable ignored) {
        }
        try {
            Class<?> activityThread = Class.forName("android.app.ActivityThread");
            Method currentActivityThread = activityThread.getDeclaredMethod(
                    "currentActivityThread");
            currentActivityThread.setAccessible(true);
            Object thread = currentActivityThread.invoke(null);
            if (thread != null) {
                Method getApplication = activityThread.getDeclaredMethod("getApplication");
                getApplication.setAccessible(true);
                Object value = getApplication.invoke(thread);
                if (value instanceof Application) {
                    sApplication = (Application) value;
                    return sApplication;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    static File externalFilesDir() {
        Application application = currentApplication();
        if (application != null) {
            try {
                File dir = application.getExternalFilesDir(null);
                if (dir != null) {
                    return dir;
                }
            } catch (Throwable ignored) {
            }
        }
        try {
            ApplicationInfo info = sAppInfo;
            if (info != null && info.packageName != null) {
                File storage = Environment.getExternalStorageDirectory();
                if (storage != null) {
                    return new File(storage,
                            "Android/data/" + info.packageName + "/files");
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }
}
