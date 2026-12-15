package dev.lyricpatch.probe;

import android.app.AndroidAppHelper;
import android.app.Application;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

/**
 * Short, user-visible feedback from inside the host process. The host app's
 * application context is available through AndroidAppHelper; all toasts are
 * posted to the main looper because hooks run on arbitrary threads.
 */
final class LpToast {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private LpToast() {
    }

    static void show(ModuleSettings settings, String message) {
        if (settings == null || !settings.toastFeedback) {
            return;
        }
        try {
            final Application application = AndroidAppHelper.currentApplication();
            if (application == null) {
                return;
            }
            MAIN.post(new Runnable() {
                @Override
                public void run() {
                    try {
                        Toast.makeText(application, message, Toast.LENGTH_SHORT).show();
                    } catch (Throwable t) {
                        LpLog.error("LpToast.show", t);
                    }
                }
            });
        } catch (Throwable t) {
            LpLog.error("LpToast.show", t);
        }
    }
}
