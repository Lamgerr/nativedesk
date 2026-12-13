package com.termux.x11.input;

/**
 * Keeps fractional trackpad motion between Android input events.
 *
 * X11 pointer positions are whole pixels. Sending a sequence of 0.3 px relative
 * moves lets the server round every event to zero and then jump when enough
 * motion accumulates, which feels sticky at slow speeds. This accumulator
 * carries the fraction forward so no movement is lost.
 */
public final class TrackpadMotionAccumulator {
    private float pendingX;
    private float pendingY;

    /** Whole-pixel motion produced by the most recent {@link #add(float, float)}. */
    public float x;
    public float y;

    public void add(float deltaX, float deltaY) {
        pendingX += deltaX;
        pendingY += deltaY;
        x = truncate(pendingX);
        y = truncate(pendingY);
        pendingX -= x;
        pendingY -= y;
    }

    public boolean hasMotion() {
        return x != 0f || y != 0f;
    }

    public void reset() {
        pendingX = 0f;
        pendingY = 0f;
        x = 0f;
        y = 0f;
    }

    private static float truncate(float value) {
        return value < 0f ? (float) Math.ceil(value) : (float) Math.floor(value);
    }
}
