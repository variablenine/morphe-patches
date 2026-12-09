package app.variablenine.archive.core;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

/**
 * A short message at the bottom of the screen, for the one thing a person cannot see
 * from the list itself: that the archive did not answer, so that what they are looking
 * at is Reddit's list and not the whole story.
 */
public final class Notice {

    /** Not more often than this. Scrolling asks for page after page. */
    private static final long QUIET_MS = 30_000;

    private static volatile Context context;
    private static long lastShown;

    private Notice() {
    }

    public static void attach(Context app) {
        if (app == null) return;
        Context application = app.getApplicationContext();
        context = application != null ? application : app;
    }

    public static void show(final String message) {
        try {
            final Context app = context;
            if (app == null) return;
            synchronized (Notice.class) {
                long now = System.nanoTime() / 1_000_000;
                if (lastShown != 0 && now - lastShown < QUIET_MS) return;
                lastShown = now;
            }
            new Handler(Looper.getMainLooper()).post(new Runnable() {
                @Override
                public void run() {
                    try {
                        Toast.makeText(app, message, Toast.LENGTH_LONG).show();
                    } catch (Throwable ignored) {
                        // A message that cannot be shown is not worth more than that.
                    }
                }
            });
        } catch (Throwable ignored) {
            // See above.
        }
    }
}
