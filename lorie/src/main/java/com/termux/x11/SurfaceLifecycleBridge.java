package com.termux.x11;

/**
 * Surface callbacks without forcing MainActivity (and its native library) to
 * load during Application.onCreate(). The host app registers here; the
 * display activity publishes here.
 */
public final class SurfaceLifecycleBridge {
    public interface Listener {
        void onSurfaceAttached();
        void onSurfaceDetached();
        void onFrame();

        /** Rendered frames per second, published once per heartbeat. */
        default void onFrameRate(int framesPerSecond) {
        }
    }

    private static volatile Listener listener;

    private SurfaceLifecycleBridge() {
    }

    public static void setListener(Listener value) {
        listener = value;
    }

    public static Listener listener() {
        return listener;
    }
}
