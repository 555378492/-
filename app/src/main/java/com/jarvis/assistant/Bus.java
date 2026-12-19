package com.jarvis.assistant;

import android.os.Handler;
import android.os.Looper;

/** Tiny in-process channel between the service and the screen. */
final class Bus {
    interface Listener {
        void onStatus(String s);
        void onLog(String s);
        void onRunning(boolean running);
    }

    static volatile Listener listener;
    static volatile String lastStatus = "";
    static final StringBuilder logBuf = new StringBuilder();
    private static final Handler main = new Handler(Looper.getMainLooper());

    static void status(final String s) {
        lastStatus = s;
        main.post(() -> { Listener l = listener; if (l != null) l.onStatus(s); });
    }

    static void log(final String s) {
        synchronized (logBuf) {
            logBuf.append(s).append('\n');
            if (logBuf.length() > 4000) logBuf.delete(0, logBuf.length() - 3000);
        }
        main.post(() -> { Listener l = listener; if (l != null) l.onLog(s); });
    }

    static void running(final boolean r) {
        main.post(() -> { Listener l = listener; if (l != null) l.onRunning(r); });
    }
}
