package com.termux.x11;

/**
 * Loads libXlorie once. Unit tests run the X11 classes on a host JVM where the
 * Android native library cannot load, so only that case is tolerated. On a
 * device a missing library is a real error and must not be swallowed: doing so
 * lets rendering continue until a native method crashes with a less useful
 * signal.
 */
final class X11NativeLibrary {
    private static volatile boolean loaded;

    private X11NativeLibrary() {
    }

    static synchronized void load() {
        if (loaded) return;
        try {
            System.loadLibrary("Xlorie");
            loaded = true;
        } catch (Throwable throwable) {
            if (isHostJvm()) return;
            throw new ExceptionInInitializerError(throwable);
        }
    }

    static boolean isLoaded() {
        return loaded;
    }

    private static boolean isHostJvm() {
        if (Boolean.getBoolean("nativedesk.hostJvm")) return true;
        String vm = System.getProperty("java.vm.name", "");
        String vendor = System.getProperty("java.vendor", "");
        return vm.contains("HotSpot") || vm.contains("OpenJDK") || vendor.contains("Robolectric");
    }
}
