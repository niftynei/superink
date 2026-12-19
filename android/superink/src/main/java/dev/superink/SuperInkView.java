package dev.superink;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.Shader;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import java.util.HashMap;
import dev.superink.InkDocument.Stroke.Tool;

/** Handwriting surface with a fixed logical sheet, scaled to fit on resize.
 * Use on the UI thread. A view owns the dirty region of its InkDocument. */
public final class SuperInkView extends View {
    private InkDocument page;
    private InkTiles tiles;
    private final Paint pathPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trail = new Paint();
    private final Path path = new Path();
    private final Rect visible = new Rect();
    private final Rect paper = new Rect();
    private final Rect contactArea = new Rect();
    private boolean outside, skipEntryEdge;
    private float previousX, previousY, previousPressure;
    private final Rect lastArea = new Rect();
    private final int[] position = new int[2];
    /** FIT shows the whole page. FIT_WIDTH keeps the top anchored and clips the bottom. */
    public enum ScaleMode { FIT, FIT_WIDTH }
    private ScaleMode scaleMode = ScaleMode.FIT;
    private final ViewTreeObserver.OnPreDrawListener placement = this::checkPlacement;
    private Runnable editorState;
    private float scale = 1, left, top;
    private float diameter = 5, pressureDiameter = 5;
    private boolean exactWidth;
    private float pixelEraserBase = 5;
    private final HashMap<Float,Float> pressureWidths = new HashMap<>();
    private boolean erasing, stylusOnly = true;
    public enum EraserMode { PIXEL, STROKE }
    private EraserMode eraserMode = EraserMode.PIXEL;
    private EraserMode liveEraser;
    private boolean nativeErasers;
    private boolean rubbing;
    private EraserMode erasePreview;
    // The local trail updates on every frame. Rebuilding entire touched
    // strokes and uploading the affected tiles can run less frequently.
    private static final int SELECTION_INTERVAL_MS = 48;
    private boolean selectionQueued;
    private final Runnable updateSelection = () -> {
        selectionQueued = false;
        if (rubbing && erasePreview == EraserMode.STROKE) queueFrame();
    };
    private int eraseHoldMillis = 180;
    // A missing UP and no subsequent hover must not strand a preview. Let
    // the visual effect expire independently of the actual editing gesture.
    private static final int PIXEL_IDLE_MS = 160, STROKE_IDLE_MS = 650;
    private long trailDeadline;
    private final Runnable dismissTrail = new Runnable() {
        @Override public void run() {
            long remaining = trailDeadline - SystemClock.uptimeMillis();
            if (remaining > 0) postDelayed(this,remaining);
            else endEraseTrail();
        }
    };
    private boolean androidPreview, drawingPath, tracingGuide, penContact;
    private int pointer = -1;
    private long startTime;
    private Runnable onFull, onChange;
    private LiveInk preview;
    public enum PenMode { AUTO, FIXED, PRESSURE, MARKER, CALLIGRAPHY }
    public enum MarkerShade {
        LIGHT(Tool.LIGHT_MARKER), GRAY(Tool.MARKER), DARK(Tool.DARK_MARKER);
        final Tool tool;
        MarkerShade(Tool tool) { this.tool = tool; }
    }
    private MarkerShade markerShade = MarkerShade.GRAY;
    private PenMode penMode = PenMode.AUTO;
    private boolean defaultFixedPen;
    private boolean needsUpload, suspended, aggregated, eraserInRange;
    private int overlayIdleMillis;
    // Let the frame with the guide reach the display before replacing it.
    private static final int GUIDE_FRAME_MS = 32;
    private boolean clearAfterDraw, clearPosted, clearMarkerGuide;
    private final Runnable clearIdleOverlay = () -> {
        clearPosted = false;
        if (pointer == -1 && (clearMarkerGuide || overlayActive())) {
            flushOverlay();
            invalidate();
        }
    };
    private Observer observer;
    // Allow movement samples to disqualify normal handwriting before asking
    // Android for one frame of the still-pending dot. Never synthesize pen-up.
    private static final int DOT_WAIT_MS = 12;
    private boolean earlyDots = true, dotCandidate, dotScheduled;
    private float downX, downY, dotRadiusSquared;
    private long dotDrawMillis;
    private boolean filterPenLift = true, filteringLift, sawPressure;
    private float lastContactX, lastContactY;
    private float minPressure, maxPressure;
    private final Runnable showDot = () -> {
        dotScheduled = false;
        if (dotCandidate && dotDrawMillis < 0 && overlayActive()) queueFrame();
    };

    /** Optional measurement hooks. Dispatch delay measures queueing, not panel latency. */
    public interface Observer {
        void input(long queueMillis, int samples, int historical, float pressure);
        void frame(long drawNanos);
        void previewUnavailable();
        /** Elapsed time from the down event until the app finishes a tap.
         * earlyDrawMillis is -1 when there was no Android draw before lift. */
        default void dot(long finishMillis, long earlyDrawMillis) {}
        /** Distance in sheet pixels between the last contact and the ignored up event. */
        default void penLift(float distance) {}
        /** Raw pressure range of the last committed stylus stroke, including
         * batched samples. Excludes erasers, fingers and filtered movement. */
        default void penPressure(float min, float max) {}
    }

    public void setObserver(Observer listener) { observer = listener; }

    public SuperInkView(Context context) { this(context, null); }
    public SuperInkView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setBackgroundColor(Color.WHITE);
        pathPaint.setStyle(Paint.Style.STROKE);
        pathPaint.setStrokeCap(Paint.Cap.ROUND);
        pathPaint.setStrokeJoin(Paint.Join.ROUND);
        trail.setStyle(Paint.Style.STROKE);
        trail.setStrokeCap(Paint.Cap.ROUND);
        trail.setStrokeJoin(Paint.Join.ROUND);
        // A single repeated texture in page coordinates. Even when the path
        // doubles back, the transparent spaces stay open on a two-tone panel.
        final int pitch = 10;
        int[] hatch = new int[pitch*pitch];
        for (int y=0; y<pitch; ++y)
            for (int x=0; x<pitch; ++x)
                if ((x+y)%pitch < 4) hatch[y*pitch+x] = Color.BLACK;
        Bitmap texture = Bitmap.createBitmap(hatch,pitch,pitch,Bitmap.Config.ARGB_8888);
        texture.setDensity(Bitmap.DENSITY_NONE);
        trail.setShader(new BitmapShader(texture,Shader.TileMode.REPEAT,Shader.TileMode.REPEAT));
    }

    public InkDocument document() { return page; }
    public PenMode penMode() { return penMode; }
    public MarkerShade markerShade() { return markerShade; }

    /** Change the shade of future marker strokes without switching tools. */
    public void setMarkerShade(MarkerShade shade) {
        if (shade == null) throw new IllegalArgumentException("Missing marker shade");
        if (shade == markerShade) return;
        boolean active = penMode == PenMode.MARKER && !erasing && !eraserInRange && !rubbing;
        if (active) cancel();
        markerShade = shade;
        if (active) updatePreview();
        stateChanged();
    }
    /** Maximum diameter of the selected pen in sheet pixels. */
    public float penWidth() { return resolvedPen() == PenMode.PRESSURE && !exactWidth ? pressureDiameter : diameter; }
    float widthPreset() { return diameter; }
    boolean exactWidth() { return exactWidth; }
    float widthFor(PenMode mode, float preset) {
        return mode == PenMode.PRESSURE ? pressureWidths.getOrDefault(preset,preset) : preset;
    }
    PenMode resolvedPen() {
        if (penMode != PenMode.AUTO) return penMode;
        return defaultFixedPen ? PenMode.FIXED : PenMode.PRESSURE;
    }
    static Tool penTool(PenMode mode, MarkerShade shade) {
        switch (mode) {
            case FIXED: return Tool.FIXED_PEN;
            case MARKER: return shade.tool;
            case CALLIGRAPHY: return Tool.DIRECTIONAL_CALLIGRAPHY;
            default: return Tool.PEN;
        }
    }
    public EraserMode eraserMode() { return eraserMode; }
    public boolean isErasing() { return erasing; }
    public boolean isStylusOnly() { return stylusOnly; }
    public ScaleMode scaleMode() { return scaleMode; }

    /** Page area in local view pixels, clipped to the padded viewport. */
    public Rect pageBounds() { return new Rect(paper); }

    public void setScaleMode(ScaleMode mode) {
        if (mode == null) throw new IllegalArgumentException("Missing scale mode");
        if (mode == scaleMode) return;
        scaleMode = mode;
        if (page != null) fit();
    }

    // Independent of the application's persistence and telemetry callbacks.
    void setEditorStateListener(Runnable listener) { editorState = listener; }
    private void stateChanged() { if (editorState != null) editorState.run(); }

    @Override public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        stateChanged();
        if (page == null) return;
        if (!enabled) cancel();
        updatePreview();
    }

    public void setDocument(InkDocument document) {
        if (document == null) throw new IllegalArgumentException("Missing document");
        cancel();
        flushOverlay();
        page = document;
        tiles = new InkTiles(document,preview instanceof MantaPreview);
        needsUpload = false;
        fit();
        stateChanged();
    }

    public void setStylusOnly(boolean enabled) {
        if (enabled != stylusOnly) cancel();
        stylusOnly = enabled;
    }
    public void setEraser(boolean enabled) {
        selectEraser(eraserMode,enabled);
    }

    void selectEraser(EraserMode mode, boolean enabled) {
        if (erasing == enabled && eraserMode == mode) return;
        cancel();
        eraserInRange = false;
        eraserMode = mode;
        erasing = enabled;
        updatePreview();
        stateChanged();
    }
    /** Choose how toolbar and physical erasers behave. Defaults to pixel erasure. */
    public void setEraserMode(EraserMode mode) {
        if (mode == null) throw new IllegalArgumentException("Missing eraser mode");
        if (eraserMode == mode) return;
        cancel();
        eraserMode = mode;
        if (erasing || eraserInRange) updatePreview();
        stateChanged();
    }

    /** Opt in to the adapter's eraser in addition to the hatched path.
     * Disabled by default so the firmware cannot cover the hatching. */
    public void setNativeEraserPreview(boolean enabled) {
        if (nativeErasers == enabled) return;
        if (rubbing) cancel();
        nativeErasers = enabled;
        if (erasing || eraserInRange) updatePreview();
    }

    /** The eraser accepted by the overlay, or null for pen or software. */
    public EraserMode eraserOverlay() {
        return liveEraser != null && overlayActive() ? liveEraser : null;
    }

    /** How long to show the last stroke eraser trail after lift. Zero keeps
     * the preview only during contact. The edit always commits at lift. */
    public void setStrokeEraseHoldMillis(int millis) {
        if (millis < 0) throw new IllegalArgumentException("Negative eraser hold time");
        eraseHoldMillis = millis;
    }

    private float eraserDiameter() {
        return eraserMode == EraserMode.STROKE ? 22 : Math.min(256,Math.max(30,pixelEraserBase*3));
    }
    public void setPenWidth(float pixels) {
        configurePen(penMode,pixels,false,false,markerShade);
    }

    // Apply picker changes as one transaction so the overlay never briefly
    // uses the new width with the old pen. Specialty nib sizes can be very
    // large. Retain the pixel eraser diameter from the last round pen.
    void configurePen(PenMode mode, float pixels, boolean exact, boolean resume, MarkerShade shade) {
        if (!(pixels > 0 && pixels <= 256)) throw new IllegalArgumentException("Invalid diameter");
        cancel();
        if (resume) erasing = eraserInRange = false;
        penMode = mode;
        if (mode == PenMode.MARKER) markerShade = shade;
        exactWidth = exact;
        diameter = pixels;
        if (!specialtyPen()) pixelEraserBase = pixels;
        pressureDiameter = widthFor(PenMode.PRESSURE,pixels);
        updatePreview();
        stateChanged();
    }

    /** Customize one width preset for pressure ink, leaving the fixed pen
     * and erasers alone. Pass the same value twice to restore the default. */
    public void setPressureWidthOverride(float preset, float maximum) {
        if (!(preset > 0 && preset <= 256 && maximum > 0 && maximum <= 256))
            throw new IllegalArgumentException("Invalid diameter");
        if (preset == maximum) pressureWidths.remove(preset);
        else pressureWidths.put(preset,maximum);
        if (diameter != preset || pressureDiameter == maximum) return;
        boolean applies = resolvedPen() == PenMode.PRESSURE && !exactWidth;
        if (applies && !rubbing) cancel();
        pressureDiameter = maximum;
        if (applies && !erasing && !eraserInRange) updatePreview();
        stateChanged();
    }
    public void setOnCapacityReached(Runnable listener) { onFull = listener; }
    public void setOnChange(Runnable listener) { onChange = listener; }

    /** Compare a standard Android Path to the C preview. */
    public void setAndroidPreview(boolean enabled) {
        cancel();
        if (enabled) setMantaPreview(false);
        androidPreview = enabled;
    }

    /** Select a preview. AUTO uses the adapter's default pen, or pressure
     * for software. A temporary suspension or fallback keeps that style. */
    public void setLiveInk(LiveInk adapter) {
        cancel();
        stopOverlay();
        preview = adapter;
        if (tiles != null) {
            tiles.setScreenMarkers(adapter instanceof MantaPreview);
            invalidate();
        }
        eraserInRange = false;
        defaultFixedPen = adapter != null && adapter.fixedWidth();
        if (adapter != null) androidPreview = false;
        updatePreview();
        stateChanged();
    }

    /** Explicit choices survive preview changes, erasure and software fallback.
     * The selected diameter is the maximum width for a pressure pen. */
    public void setPenMode(PenMode mode) {
        if (mode == null) throw new IllegalArgumentException("Missing pen mode");
        if (penMode == mode) return;
        if (!rubbing) cancel();
        penMode = mode;
        if (!specialtyPen()) pixelEraserBase = diameter;
        if (!erasing && !eraserInRange) updatePreview();
        stateChanged();
    }

    /** Whether the next pen stroke will keep its full diameter at all pressures. */
    public boolean isFixedWidthPen() {
        return resolvedPen() == PenMode.FIXED || penMode == PenMode.MARKER;
    }

    private boolean specialtyPen() {
        return penMode == PenMode.MARKER || penMode == PenMode.CALLIGRAPHY;
    }

    public boolean setMantaPreview(boolean enabled) {
        setLiveInk(enabled ? new MantaPreview() : null);
        return overlayActive();
    }

    /** Display stationary taps before pen-up for either Manta pen. */
    public void setEarlyDotPreview(boolean enabled) {
        earlyDots = enabled;
        if (!enabled) unscheduleDot();
    }

    /** End Manta stylus strokes at the last contact point. Applies to the
     * next stroke. Fingers and erasers are unaffected. */
    public void setPenLiftFilter(boolean enabled) { filterPenLift = enabled; }

    public boolean overlayActive() { return preview != null && preview.active(); }
    boolean usesManta() { return preview instanceof MantaPreview; }

    /** Optionally clear transient pen ink after the committed frame and a
     * quiet interval. Eraser feedback has its own cleanup after lift. */
    public void setOverlayIdleClearMillis(int millis) {
        if (millis < 0) throw new IllegalArgumentException("Negative overlay delay");
        if (liveEraser == null && !clearMarkerGuide) cancelIdleClear();
        overlayIdleMillis = millis;
    }

    private void cancelIdleClear() {
        // A tool change or another contact may beat the scheduled clear.
        if (clearMarkerGuide && clearPosted) invalidate();
        clearMarkerGuide = false;
        clearAfterDraw = false;
        if (clearPosted) removeCallbacks(clearIdleOverlay);
        clearPosted = false;
    }

    private void stopOverlay() {
        cancelIdleClear();
        liveEraser = null;
        if (preview != null) preview.stop();
    }

    private void flushOverlay() {
        cancelIdleClear();
        if (overlayActive()) preview.flush();
    }

    // Scrolling and translating an ancestor do not trigger onLayout on the
    // canvas. Only send a firmware command when the physical area changes.
    private boolean checkPlacement() {
        if (preview != null) updatePreview(false);
        return true;
    }

    private boolean screenArea() {
        if (!isEnabled() || !hasWindowFocus() || !aggregated || !isShown() ||
                paper.isEmpty() || suspended) return false;
        for (View v = this; v != null; ) {
            if (v.getScaleX() != 1 || v.getScaleY() != 1 || v.getRotation() != 0 ||
                    v.getRotationX() != 0 || v.getRotationY() != 0 || v.getAlpha() != 1)
                return false;
            ViewParent parent = v.getParent();
            v = parent instanceof View ? (View)parent : null;
        }
        if (!getLocalVisibleRect(visible) || !visible.intersect(paper)) return false;
        getLocationOnScreen(position);
        visible.offset(position[0],position[1]);
        return true;
    }

    private void updatePreview() { updatePreview(true); }

    private void updatePreview(boolean configure) {
        if (preview == null) return;
        if (!screenArea()) visible.setEmpty();
        if (!visible.equals(lastArea)) {
            if (penContact) cancel();
            lastArea.set(visible);
        } else if (!configure) return;
        if (visible.isEmpty()) { stopOverlay(); return; }
        // A pen or native eraser can reuse this area before the next
        // frame. Retire the guide now, never during the new stroke.
        if (erasing || eraserInRange) {
            if (clearMarkerGuide && nativeErasers) flushOverlay();
            if (liveEraser == null) cancelIdleClear();
            if (erasing && !nativeErasers && liveEraser == null && preview instanceof MantaPreview) {
                ((MantaPreview)preview).releaseForEraser();
                return;
            }
            if (nativeErasers && preview.startEraser(this,visible,eraserDiameter()*scale,eraserMode)
                    && preview.active()) {
                liveEraser = eraserMode;
            } else {
                // Never leave the black pen armed on a rejected eraser request.
                // Keep the adapter so writing can resume when the pen returns.
                stopOverlay();
            }
            return;
        }
        if (liveEraser != null) {
            // A fast tool change can beat the delayed clear. Never clear a
            // newly started pen stroke on behalf of the previous eraser.
            if (clearAfterDraw || clearPosted) flushOverlay();
            liveEraser = null;
        }
        if (clearMarkerGuide && penMode != PenMode.MARKER) flushOverlay();
        if (penMode == PenMode.MARKER) page.prepareMarkerScreen();
        boolean accepted = penMode == PenMode.MARKER
                ? preview.startMarker(this,visible,penWidth()*scale,markerShade)
                : preview.startPen(this,visible,penWidth()*scale,resolvedPen());
        if (!accepted) {
            // A missing nib should not disable the fast path for supported pens.
            if (specialtyPen()) stopOverlay();
            else fallback();
        }
    }

    private void fallback() {
        stopOverlay();
        preview = null;
        if (tiles != null) tiles.setScreenMarkers(false);
        refresh();
        if (observer != null) observer.previewUnavailable();
    }

    private void fit() {
        int w = getWidth()-getPaddingLeft()-getPaddingRight();
        int h = getHeight()-getPaddingTop()-getPaddingBottom();
        if (w <= 0 || h <= 0) {
            cancel();
            paper.setEmpty();
            scale = 0;
            updatePreview();
            return;
        }
        if (page == null) {
            setDocument(new InkDocument(w,h,InkDocument.DEFAULT_POINTS,InkDocument.DEFAULT_OPERATIONS));
            return;
        }
        float factor = (float)w/page.width;
        if (scaleMode == ScaleMode.FIT) factor = Math.min(factor,(float)h/page.height);
        float x = getPaddingLeft() + (w - factor*page.width)/2;
        float y = getPaddingTop() + (scaleMode == ScaleMode.FIT ? (h - factor*page.height)/2 : 0);
        int bottom = Math.min(getHeight()-getPaddingBottom(),Math.round(y+factor*page.height));
        if (x != left || y != top || factor != scale || bottom != paper.bottom) cancel();
        scale = factor;
        left = x;
        top = y;
        paper.set(Math.round(x),Math.round(y),Math.round(x+factor*page.width),bottom);
        updatePreview();
        invalidate();
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed,l,t,r,b);
        fit();
    }

    /** Synchronize the toolbar and schedule a frame after direct document edits.
     * The caller remains responsible for saving edits made outside this view. */
    public void refresh() {
        stateChanged();
        queueFrame();
    }

    private void queueFrame() {
        needsUpload = true;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        if (tiles == null || paper.isEmpty()) return;
        long start = observer == null ? 0 : System.nanoTime();
        boolean firstDotFrame = needsUpload && dotCandidate && dotDrawMillis < 0;
        if (needsUpload) {
            tiles.refresh();
            needsUpload = false;
        }
        int saved = canvas.save();
        canvas.clipRect(paper);
        canvas.translate(left,top);
        canvas.scale(scale,scale);
        canvas.clipRect(0,0,page.width,page.height);
        tiles.draw(canvas);
        // The firmware guide is invisible to Android. Mirror it only at lift
        // so removing it changes actual pixels even when the last move
        // already delivered the entire band. Keep it out of the ink tiles.
        if (drawingPath || clearMarkerGuide) canvas.drawPath(path,pathPaint);
        if (clearMarkerGuide) canvas.drawPoint(downX,downY,pathPaint);
        // Pixel erasure only lightens existing ink in the tiles. A separate
        // black path across blank paper would leave marks for the panel to clear.
        if (erasePreview == EraserMode.STROKE) {
            canvas.drawPath(path,trail);
            // Some renderers skip zero-length paths.
            canvas.drawPoint(downX,downY,trail);
        }
        canvas.restoreToCount(saved);
        // Do not clear the fast layer before Android has drawn its replacement.
        if (clearAfterDraw) {
            clearAfterDraw = false;
            if (clearMarkerGuide) {
                // A new contact takes ownership of cleanup until its lift.
                clearPosted = true;
                postOnAnimationDelayed(clearIdleOverlay,GUIDE_FRAME_MS);
            } else {
                int delay = liveEraser == null ? overlayIdleMillis :
                        liveEraser == EraserMode.STROKE ? eraseHoldMillis : 0;
                clearPosted = postDelayed(clearIdleOverlay,delay);
            }
        }
        if (firstDotFrame) dotDrawMillis = Math.max(0,SystemClock.uptimeMillis()-startTime);
        if (observer != null) observer.frame(System.nanoTime()-start);
    }

    private static boolean isStylus(int tool) {
        return tool == MotionEvent.TOOL_TYPE_STYLUS || tool == MotionEvent.TOOL_TYPE_ERASER;
    }

    // Hover exit can immediately precede contact. Keep the eraser selected
    // until the writing tip returns, even if the device skips the next hover.
    private void stylusInRange(int tool) {
        if (preview == null || erasing || !isStylus(tool)) return;
        boolean physicalEraser = tool == MotionEvent.TOOL_TYPE_ERASER;
        if (physicalEraser == eraserInRange) return;
        eraserInRange = physicalEraser;
        updatePreview();
    }

    private void begin(MotionEvent event, int i) {
        int tool = event.getToolType(i);
        if (stylusOnly && !isStylus(tool)) return;
        // A pen always takes precedence over an accidental finger stroke.
        if (pointer != -1 && isStylus(tool)) {
            int previous = event.findPointerIndex(pointer);
            if (previous >= 0 && !isStylus(event.getToolType(previous))) cancel();
        }
        if (pointer != -1) return;
        if (isAttachedToWindow()) {
            if (!getLocalVisibleRect(contactArea) || !contactArea.intersect(paper)) return;
        } else contactArea.set(paper);
        if (!onPage(event.getX(i),event.getY(i))) return;
        outside = skipEntryEdge = false;
        previousX = event.getX(i);
        previousY = event.getY(i);
        float x = (event.getX(i)-left)/scale, y = (event.getY(i)-top)/scale;
        if (x < 0 || x >= page.width || y < 0 || y >= page.height) return;
        endEraseTrail();
        rubbing = erasing || tool == MotionEvent.TOOL_TYPE_ERASER;
        if (isStylus(tool)) requestUnbufferedDispatch(event);
        stylusInRange(tool);
        cancelIdleClear();
        if (!isStylus(tool)) {
            suspended = true;
            stopOverlay();
        }
        float pressure = isStylus(tool) ? event.getPressure(i) : 1;
        previousPressure = pressure;
        Tool operation;
        if (rubbing) {
            operation = eraserMode == EraserMode.STROKE ? Tool.STROKE_ERASER : Tool.ERASER;
            lastContactX = x;
            lastContactY = y;
            previewCut();
        } else {
            // A display service dropping out must never change document ink.
            operation = penTool(resolvedPen(),markerShade);
        }
        float width = rubbing ? eraserDiameter() : penWidth();
        if (!page.begin(operation, width, x, y, pressure)) {
            failed();
            return;
        }
        pointer = event.getPointerId(i);
        penContact = isStylus(tool);
        minPressure = maxPressure = pressure;
        startTime = event.getEventTime();
        downX = x;
        downY = y;
        filteringLift = false;
        // Manta's dot and lift handling applies to both of its pen styles.
        if (defaultFixedPen && penContact && !rubbing) {
            filteringLift = filterPenLift;
            sawPressure = pressure > 0;
            lastContactX = x;
            lastContactY = y;
            float radius = Math.max(3,width/2);
            dotRadiusSquared = radius*radius;
            dotCandidate = true;
            dotDrawMillis = -1;
            if (earlyDots && overlayActive() && !(usesManta() && penMode == PenMode.MARKER)
                    && !needsPenFrame()) {
                dotScheduled = true;
                postOnAnimationDelayed(showDot,DOT_WAIT_MS);
            }
        }
        drawingPath = androidPreview && !rubbing && !specialtyPen();
        tracingGuide = penContact && !rubbing && penMode == PenMode.MARKER
                && usesManta() && overlayActive();
        if (drawingPath || tracingGuide || erasePreview == EraserMode.STROKE) {
            if (rubbing) trail.setStrokeWidth(eraserDiameter());
            else pathPaint.setStrokeWidth(tracingGuide ? MantaPreview.guideWidth(width*scale)/scale : width);
            path.rewind();
            path.moveTo(x,y);
            path.lineTo(x,y);
        }
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        measure(event,i,0);
    }

    private void measure(MotionEvent event, int i, int history) {
        if (observer != null) observer.input(
                Math.max(0, SystemClock.uptimeMillis()-event.getEventTime()),
                1+history, history, event.getPressure(i));
    }

    // Keep fast firmware ink on blank paper. From the first crossing until
    // lift, also publish the pen and the dots together in each Android frame.
    private boolean needsPenFrame() {
        if (preview instanceof MantaPreview && (penMode == PenMode.MARKER || overlayActive()))
            return page.markerFrame();
        return !overlayActive();
    }

    private boolean onPage(float x, float y) {
        return x >= contactArea.left && x < contactArea.right &&
                y >= contactArea.top && y < contactArea.bottom;
    }

    private boolean sample(MotionEvent e, int i, int history) {
        float x = history < 0 ? e.getX(i) : e.getHistoricalX(i,history);
        float y = history < 0 ? e.getY(i) : e.getHistoricalY(i,history);
        float p = history < 0 ? e.getPressure(i) : e.getHistoricalPressure(i,history);
        long time = history < 0 ? e.getEventTime() : e.getHistoricalEventTime(history);
        boolean inside = onPage(x,y);
        if (filteringLift) {
            // A release can report the nib already moving away from the page.
            // Keep batched contact samples, but never join to the up coordinate.
            if (history < 0 && e.getActionMasked() != MotionEvent.ACTION_MOVE) {
                if (observer != null)
                    observer.penLift((float)Math.hypot((x-left)/scale-lastContactX,
                            (y-top)/scale-lastContactY));
                return true;
            }
            // Some pens report zero throughout a stroke. Only treat zero as
            // lost contact after observing pressure. Keep even very light ink.
            if (p == 0 && sawPressure) {
                // A filtered trip through the margin still breaks continuity.
                // Ignore its coordinates to avoid synthesizing a lift hook.
                if (!inside) outside = skipEntryEdge = true;
                return true;
            }
            if (p > 0) sawPressure = true;
        }
        int elapsed = (int)(time-startTime);
        if (!penContact) p = 1;
        if (!inside) {
            if (!outside && !edge(previousX,previousY,x,y,previousPressure,elapsed,false)) return false;
            previousX = x;
            previousY = y;
            outside = true;
            skipEntryEdge = false;
            return true;
        }
        if (penContact && !rubbing && (history >= 0 || e.getActionMasked()==MotionEvent.ACTION_MOVE)) {
            minPressure = Math.min(minPressure,p);
            maxPressure = Math.max(maxPressure,p);
        }
        if (rubbing && e.getActionMasked()==MotionEvent.ACTION_MOVE) {
            if (outside && erasePreview == null) {
                // A pause off the page can expire the trail. Its new tap
                // marker belongs at the return, not at the old exit point.
                lastContactX = (x-left)/scale;
                lastContactY = (y-top)/scale;
            }
            previewCut();
        }
        if (outside && !skipEntryEdge && !edge(x,y,previousX,previousY,p,elapsed,true)) return false;
        boolean resume = outside && skipEntryEdge;
        outside = skipEntryEdge = false;
        previousX = x;
        previousY = y;
        previousPressure = p;
        return appendVisible(x,y,p,elapsed,resume);
    }

    // Clip a crossing from the in-bounds endpoint toward the outside sample.
    // Use the nearest visible pressure. Never route a pen or eraser along the
    // boundary, including the bottom of a partially visible FIT_WIDTH page.
    private boolean edge(float x, float y, float outX, float outY, float p,
                         int elapsed, boolean resume) {
        float dx = outX-x, dy = outY-y, t = 1;
        if (outX < contactArea.left) t = (contactArea.left-x)/dx;
        else if (outX >= contactArea.right) t = (contactArea.right-x)/dx;
        if (outY < contactArea.top) t = Math.min(t,(contactArea.top-y)/dy);
        else if (outY >= contactArea.bottom) t = Math.min(t,(contactArea.bottom-y)/dy);
        return appendVisible(x+dx*t,y+dy*t,p,elapsed,resume);
    }

    private boolean appendVisible(float x, float y, float p, int elapsed, boolean resume) {
        x = (x-left)/scale;
        y = (y-top)/scale;
        lastContactX = x;
        lastContactY = y;
        if (dotCandidate) {
            float dx = x-downX, dy = y-downY;
            if (dx*dx+dy*dy > dotRadiusSquared) stopDot();
        }
        if (drawingPath || tracingGuide || erasePreview == EraserMode.STROKE) {
            if (resume) path.moveTo(x,y);
            path.lineTo(x,y);
        }
        return resume ? page.resume(x,y,p,elapsed) : page.append(x,y,p,elapsed);
    }

    // Some firmware drops pen-up events. Hover is positive evidence that
    // contact ended, even if the pen had been held still for a long time.
    @Override public boolean onHoverEvent(MotionEvent event) {
        int action = event.getActionMasked();
        int tool = event.getToolType(0);
        if (isStylus(tool) && (action == MotionEvent.ACTION_HOVER_ENTER ||
                action == MotionEvent.ACTION_HOVER_MOVE)) {
            if (penContact) finishStroke();
            // Hover may switch the firmware tool, but never draws on the page.
            stylusInRange(tool);
            if (erasing || tool == MotionEvent.TOOL_TYPE_ERASER) return true;
        }
        return super.onHoverEvent(event);
    }

    // A tap creates a spatial mark. The sheet has no position-independent click action.
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled() || page == null || scale <= 0) return false;
        if (liveEraser != null && !overlayActive()) stopOverlay();
        if (preview != null && !specialtyPen() && !erasing && !eraserInRange && !suspended && !overlayActive()
                && !lastArea.isEmpty() && hasWindowFocus() && aggregated) fallback();
        int action = e.getActionMasked();
        int index = e.getActionIndex();
        if (action == MotionEvent.ACTION_CANCEL) { cancel(); return true; }
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            if (action == MotionEvent.ACTION_DOWN) {
                if (penContact && isStylus(e.getToolType(index))) finishStroke();
                else cancel();
            }
            begin(e,index);
            // A physical eraser or a finger may have just yielded the area
            // to a new pen session during begin().
            if (isStylus(e.getToolType(index)) && preview instanceof MantaPreview)
                ((MantaPreview)preview).contact();
        } else if (pointer != -1) {
            int i = e.findPointerIndex(pointer);
            if (i < 0) { cancel(); return true; }
            boolean up = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP;
            if (action == MotionEvent.ACTION_MOVE || (up && i == index)) {
                if (up && (e.getFlags() & MotionEvent.FLAG_CANCELED) != 0) {
                    cancel();
                    return true;
                }
                for (int j=0; j<e.getHistorySize(); j++) {
                    if (!sample(e,i,j)) { failed(); return true; }
                }
                if (!sample(e,i,-1)) { failed(); return true; }
                measure(e,i,e.getHistorySize());
                if (up) finishStroke();
            }
        }
        if (rubbing && erasePreview == EraserMode.STROKE) {
            // Hit testing still consumes every sample. Allow one pending
            // selection update, even if the nib comes to rest before lift.
            if (!needsUpload && !selectionQueued)
                selectionQueued = postDelayed(updateSelection,SELECTION_INTERVAL_MS);
            invalidate();
        } else if (drawingPath) invalidate();
        else if (pointer != -1 && !needsUpload && (rubbing || needsPenFrame())) queueFrame();
        return true;
    }

    private void finishStroke() {
        int before = page.count();
        page.commit();
        boolean edited = page.count() != before;
        if (penContact && !rubbing && observer != null) observer.penPressure(minPressure,maxPressure);
        clearMarkerGuide = tracingGuide && overlayActive();
        clearAfterDraw = clearMarkerGuide || (penContact && (rubbing ? eraserOverlay() != null
                : overlayIdleMillis > 0 && overlayActive()));
        if (dotCandidate && observer != null)
            observer.dot(Math.max(0,SystemClock.uptimeMillis()-startTime),dotDrawMillis);
        releasePointer();
        if (erasePreview == EraserMode.STROKE && eraseHoldMillis > 0) {
            removeCallbacks(dismissTrail);
            trailDeadline = SystemClock.uptimeMillis() + eraseHoldMillis;
            postDelayed(dismissTrail,eraseHoldMillis);
        } else endEraseTrail();
        if (edited) changed();
        else queueFrame(); // A missed whole-stroke erase leaves history untouched.
    }

    private void previewCut() {
        int timeout = eraserMode == EraserMode.PIXEL ? PIXEL_IDLE_MS : STROKE_IDLE_MS;
        trailDeadline = SystemClock.uptimeMillis() + timeout;
        if (erasePreview != null) return;
        // Resume from the current cut after a pause. Keep one timer per drag
        // instead of removing and posting a callback for every stylus sample.
        tiles.beginErasePreview();
        erasePreview = eraserMode;
        if (eraserMode == EraserMode.STROKE) {
            needsUpload = true;
            downX = lastContactX;
            downY = lastContactY;
            path.rewind();
            path.moveTo(downX,downY);
        }
        postDelayed(dismissTrail,timeout);
    }

    private void endEraseTrail() {
        if (erasePreview == null) return;
        removeCallbacks(dismissTrail);
        erasePreview = null;
        path.rewind();
        tiles.endErasePreview();
        queueFrame();
    }

    private void unscheduleDot() {
        if (dotScheduled) removeCallbacks(showDot);
        dotScheduled = false;
    }

    private void stopDot() {
        unscheduleDot();
        dotCandidate = false;
    }

    private void releasePointer() {
        stopDot();
        pointer = -1;
        rubbing = false;
        if (selectionQueued) {
            removeCallbacks(updateSelection);
            selectionQueued = false;
        }
        penContact = false;
        drawingPath = false;
        tracingGuide = false;
        if (suspended) {
            suspended = false;
            updatePreview();
        }
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
    }

    private void failed() {
        endEraseTrail();
        releasePointer();
        flushOverlay();
        refresh();
        if (onFull != null) onFull.run();
    }

    private void cancel() {
        if (pointer != -1) page.cancel();
        endEraseTrail();
        if (pointer == -1) return;
        releasePointer();
        flushOverlay();
        refresh();
    }

    private void changed() {
        refresh();
        if (onChange != null) onChange.run();
    }

    /** Rebuild the display from committed ink, dropping temporary feedback.
     * Cancels any unfinished gesture. Does not change history or fire onChange. */
    public void redraw() {
        cancel();
        flushOverlay();
        if (page != null) tiles = new InkTiles(page,preview instanceof MantaPreview);
        needsUpload = false;
        stateChanged();
        invalidate();
    }

    public void undo() { cancel(); if (page != null && page.undo()) { flushOverlay(); changed(); } }
    public void redo() { cancel(); if (page != null && page.redo()) { flushOverlay(); changed(); } }
    public void clear() {
        cancel();
        if (page == null) return;
        if (!page.clear()) { failed(); return; }
        flushOverlay();
        changed();
    }
    public void reset() {
        cancel();
        if (page != null) { page.reset(); tiles.reset(); flushOverlay(); changed(); }
    }

    /** Cropped opaque bitmap, or null if there is no visible ink. */
    public Bitmap snapshot(int margin) {
        if (margin < 0 || margin > 16384) throw new IllegalArgumentException("Invalid margin");
        if (page == null) return null;
        cancel();
        return tiles.snapshot(margin);
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused) { cancel(); eraserInRange = false; stopOverlay(); }
        else updatePreview();
    }

    @Override public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        aggregated = visible;
        if (!visible) { cancel(); eraserInRange = false; stopOverlay(); }
        else updatePreview();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnPreDrawListener(placement);
    }

    @Override protected void onDetachedFromWindow() {
        getViewTreeObserver().removeOnPreDrawListener(placement);
        aggregated = false;
        eraserInRange = false;
        cancel();
        stopOverlay();
        super.onDetachedFromWindow();
    }
}
