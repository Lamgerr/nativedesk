package com.termux.x11;

/**
 * Loads libXlorie once. A failed load is recorded and reported by the display
 * activity instead of being thrown from a static initializer, which would
 * close the whole app before it can show a useful message.
 */
final class X11NativeLibrary {
    private static volatile boolean loaded;
    private static volatile Throwable loadError;

    private X11NativeLibrary() {
    }

    static synchronized void load() {
        if (loaded) return;
        try {
            System.loadLibrary("Xlorie");
            loaded = true;
            loadError = null;
        } catch (Throwable throwable) {
            loadError = throwable;
            try {
                android.util.Log.e("NativeDesk", "libXlorie could not be loaded", throwable);
            } catch (Throwable ignored) {
                // android.util.Log is a stub on a plain host JVM.
            }
        }
    }

    static boolean isLoaded() {
        return loaded;
    }

    static Throwable getLoadError() {
        return loadError;
    }
}
