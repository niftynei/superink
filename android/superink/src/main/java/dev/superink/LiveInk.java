package dev.superink;

import android.graphics.Rect;
import android.view.View;

/**
 * Optional transient ink path, confined to the host view's UI thread.
 * The host owns samples, history and export. An adapter only paints the
 * stylus while it is down. Bounds are physical screen pixels.
 */
public interface LiveInk {
    /** Reconfigure or claim the preview. Return false to use software ink. */
    boolean start(View host, Rect screenBounds, float diameterPixels);
    /** Select a pen style. Existing single-pen adapters fall back to software
     * when the requested pen does not match their native behavior. */
    default boolean startPen(View host, Rect screenBounds, float diameterPixels, boolean fixed) {
        return fixed == fixedWidth() && start(host,screenBounds,diameterPixels);
    }
    /** Receives the resolved style. Legacy adapters can still handle both round pens. */
    default boolean startPen(View host, Rect bounds, float diameter, SuperInkView.PenMode mode) {
        if (mode == SuperInkView.PenMode.FIXED || mode == SuperInkView.PenMode.PRESSURE)
            return startPen(host,bounds,diameter,mode == SuperInkView.PenMode.FIXED);
        return false;
    }
    /** Existing adapters continue to receive the original gray marker.
     * Unsupported shades use the document renderer during contact. */
    default boolean startMarker(View host, Rect bounds, float diameter, SuperInkView.MarkerShade shade) {
        return shade == SuperInkView.MarkerShade.GRAY &&
                startPen(host,bounds,diameter,SuperInkView.PenMode.MARKER);
    }
    /** Request transient eraser feedback. The host still performs the edit.
     * Returning false suspends the adapter just for erasure. */
    default boolean startEraser(View host, Rect screenBounds, float diameterPixels,
            SuperInkView.EraserMode mode) { return false; }
    boolean active();
    /** Default pen style when selected. The view retains it on software fallback. */
    default boolean fixedWidth() { return false; }
    /** Clear stale overlay pixels after undo, erasure or cancellation. */
    void flush();
    /** Release device ownership on focus loss. Must be idempotent. */
    void stop();
}
