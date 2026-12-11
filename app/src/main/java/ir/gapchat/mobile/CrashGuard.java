package ir.gapchat.mobile;

import android.app.Activity;
import android.util.Log;
import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.util.Date;

/** Keeps a crash log inside the app data folder and lets the platform dialog still show. */
final class CrashGuard {
    static void install(final Activity activity) {
        final File dir = activity.getFilesDir();
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try (PrintWriter writer = new PrintWriter(new FileWriter(new File(dir, "crash.log"), true))) {
                writer.println("--- " + new Date() + " thread=" + thread.getName());
                error.printStackTrace(writer);
            } catch (Throwable ignored) { }
            Log.e("GapGPT", "uncaught error", error);
            if (previous != null) previous.uncaughtException(thread, error);
        });
    }
}
