package dev.superink.sketchpad;

import android.os.SystemClock;
import java.util.Arrays;
import java.util.Locale;
import dev.superink.InkDocument;
import dev.superink.InkDocument.Stroke;
import dev.superink.SuperInkView;

/** Fixed-memory diagnostics. No coordinates, names or persistent logs. */
final class InkStats implements SuperInkView.Observer {
    private final Runnable unavailable;
    private final SuperInkView ink;
    private SuperInkView.PenMode pen;
    private SuperInkView.EraserMode eraser;
    private float minWidth, maxWidth;
    private final long[] delays = new long[1024], draws = new long[1024];
    private int samples, batched, events, frames;
    private float peak;
    private float lastMin = -1, lastMax;
    private long lastDotEnd = -1, lastDotDraw;
    private long awaitingDotSince = -1;
    private boolean drawnBeforeLift;
    private float lastLiftDistance = -1;

    InkStats(SuperInkView ink, Runnable unavailable) {
        this.ink = ink;
        this.unavailable = unavailable;
    }

    @Override public void input(long delay, int count, int history, float pressure) {
        checkTool();
        delays[events++ % delays.length] = delay;
        samples += count;
        batched += history;
        peak = Math.max(peak,pressure);
    }

    @Override public void frame(long nanos) {
        draws[frames++ % draws.length] = nanos;
        if (awaitingDotSince >= 0) {
            lastDotDraw = lastDotEnd + (SystemClock.uptimeMillis()-awaitingDotSince);
            awaitingDotSince = -1;
        }
    }

    @Override public void previewUnavailable() { unavailable.run(); }

    @Override public void dot(long finishMillis, long earlyDrawMillis) {
        lastDotEnd = finishMillis;
        lastDotDraw = earlyDrawMillis;
        drawnBeforeLift = earlyDrawMillis >= 0;
        awaitingDotSince = drawnBeforeLift ? -1 : SystemClock.uptimeMillis();
    }

    @Override public void penLift(float distance) { lastLiftDistance = distance; }

    @Override public void penPressure(float min, float max) {
        lastMin = min;
        lastMax = max;
        InkDocument page = ink.document();
        InkDocument.StrokeStyle pen = page.strokeStyle(page.count()-1);
        minWidth = pen.tool == Stroke.Tool.DIRECTIONAL_CALLIGRAPHY ?
                .15f*pen.diameter : pen.diameterAtPressure(min);
        maxWidth = pen.diameterAtPressure(max);
        peak = Math.max(peak,max);
    }

    private void checkTool() {
        SuperInkView.EraserMode mode = ink.isErasing() ? ink.eraserMode() : null;
        if (ink.penMode()!=pen || mode!=eraser) reset();
    }

    void reset() {
        pen = ink.penMode();
        eraser = ink.isErasing() ? ink.eraserMode() : null;
        samples = batched = events = frames = 0;
        peak = 0;
        lastMin = -1;
        lastDotEnd = awaitingDotSince = -1;
        lastLiftDistance = -1;
    }

    // Read the actual undo history on demand. A change of tool or a stats reset
    // must not lose evidence of a width change earlier on the sheet.
    static String penHistory(InkDocument page) {
        int[] counts = new int[SketchpadActivity.WIDTHS.length];
        int pressure = 0, other = 0, marker = 0, calligraphy = 0;
        for (int i=page.count()-1; i>=0; --i) {
            InkDocument.StrokeStyle stroke = page.strokeStyle(i);
            if (stroke.tool == Stroke.Tool.CLEAR) break;
            if (stroke.tool == Stroke.Tool.PEN) ++pressure;
            if (stroke.tool.isMarker()) ++marker;
            if (stroke.tool.isCalligraphy()) ++calligraphy;
            if (stroke.tool != Stroke.Tool.FIXED_PEN) continue;
            int j = 0;
            while (j < counts.length && SketchpadActivity.WIDTHS[j] != stroke.diameter) ++j;
            if (j == counts.length) ++other;
            else ++counts[j];
        }
        StringBuilder text = new StringBuilder("Pen history since clear (includes erased)\n");
        for (int i=0; i<counts.length; ++i) {
            if (counts[i] == 0) continue;
            text.append(SketchpadActivity.NAMES[i]).append(" fixed (")
                .append(SketchpadActivity.WIDTHS[i]).append(" px)   ").append(counts[i]).append('\n');
        }
        if (other > 0) text.append("Other fixed widths   ").append(other).append('\n');
        if (marker > 0) text.append("Marker   ").append(marker).append('\n');
        if (calligraphy > 0) text.append("Calligraphy   ").append(calligraphy).append('\n');
        return text.append("Pressure-sensitive   ").append(pressure).toString();
    }

    private static String distribution(long[] times, int length, double multiplier) {
        if (length == 0) return "—";
        long[] sorted = Arrays.copyOf(times,Math.min(length,times.length));
        Arrays.sort(sorted);
        return String.format(Locale.ROOT,"%.2f / %.2f ms",
                sorted[(sorted.length-1)/2]*multiplier,
                sorted[(int)Math.ceil(sorted.length*0.95)-1]*multiplier);
    }

    String report(String mode, int width, int height) {
        checkTool();
        String dot = lastDotEnd < 0 ? "" : "Last tap   " + lastDotEnd + " ms to finish\n" +
                "Android draw   " + (lastDotDraw < 0 ? "Pending" :
                lastDotDraw + " ms from contact (" + (drawnBeforeLift ? "before" : "after") +
                        " lift)") + "\n\n";
        String lift = lastLiftDistance < 0 ? "" : String.format(Locale.ROOT,
                "Last lift   %.1f px of movement ignored\n\n",lastLiftDistance);
        return mode + "  ·  " + width + " × " + height + " px\n\n" +
            samples + " samples  ·  " + batched + " batched\n" +
            String.format(Locale.ROOT,"Peak pressure   %.2f\n",peak) +
            (lastMin < 0 ? "" : String.format(Locale.ROOT,
                    "Last stroke pressure   %.3f – %.3f\nDocument tip range   %.1f – %.1f px\n",
                    lastMin,lastMax,minWidth,maxWidth)) + "\n" +
            lift + dot +
            "Median / 95th percentile\n" +
            "Input queue   " + distribution(delays,events,1) + "\n" +
            "View draw   " + distribution(draws,frames,0.000001) + "\n\n" +
            "These timings cover Android dispatch and drawing calls. Measure physical pen lag with a camera.";
    }
}
