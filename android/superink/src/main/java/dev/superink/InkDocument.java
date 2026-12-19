package dev.superink;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** A single-threaded sheet of ink. Callers choose the memory budget up front. */
public final class InkDocument {
    static { System.loadLibrary("superink"); }

    public final int width, height;
    public static final int DEFAULT_POINTS = 262144, DEFAULT_OPERATIONS = 8192;
    private static final int DEFAULT_PIXELS = 16*1024*1024;
    private static final long FILE_MAGIC = 0x4b4e495245505553L; // SUPERINK, little-endian
    final ByteBuffer storage;
    private static final Stroke.Tool[] TOOLS = Stroke.Tool.values();
    private final float[] metadata = new float[2];

    public InkDocument(int width, int height, int maxPoints, int maxStrokes) {
        int size = bytes(width, height, maxPoints, maxStrokes);
        if (size <= 0) throw new IllegalArgumentException("Invalid ink dimensions or capacity");
        this.width = width;
        this.height = height;
        storage = ByteBuffer.allocateDirect(size);
        if (!init(storage, width, height, maxPoints, maxStrokes))
            throw new IllegalStateException("Failed to initialize ink storage");
    }

    /** A detached, editable file. Capture on the owner thread, then write on
     * a worker. Includes undo and redo, never the active stroke or overlay. */
    public static final class Snapshot {
        private final byte[] file;
        private Snapshot(byte[] file) { this.file = file; }
        public int size() { return file.length; }
        public byte[] toByteArray() { return file.clone(); }
        public void writeTo(OutputStream out) throws IOException { out.write(file); }
        boolean fitsStore() {
            ByteBuffer b = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
            return (long)b.getInt(12)*b.getInt(16) <= DEFAULT_PIXELS &&
                    b.getInt(20) <= DEFAULT_OPERATIONS && b.getInt(28) <= DEFAULT_POINTS;
        }
    }

    public Snapshot snapshot() {
        byte[] file = encodeFile(storage);
        if (file == null) throw new IllegalStateException("Cannot encode sheet");
        return new Snapshot(file);
    }

    /** Decode one complete file on a worker, then hand the result to the UI.
     * Bound allocations before trusting the file. The caller owns the stream. */
    public static InkDocument read(InputStream in) throws IOException {
        return read(in,DEFAULT_POINTS,DEFAULT_OPERATIONS,DEFAULT_PIXELS);
    }

    public static InkDocument read(InputStream in, int maxPoints, int maxOperations,
            int maxPixels) throws IOException {
        DataInputStream input = new DataInputStream(in);
        byte[] header = new byte[32];
        input.readFully(header);
        ByteBuffer fields = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
        long magic = fields.getLong();
        int version = fields.getInt();
        if (magic != FILE_MAGIC || version < 1 || version > 4)
            throw new IOException("Unrecognized SuperInk file or version");
        int w = fields.getInt(), h = fields.getInt(), ops = fields.getInt();
        int cursor = fields.getInt(), points = fields.getInt();
        long length = 36L + 16L * ((long)ops+points);
        if (w <= 0 || h <= 0 || w > 16384 || h > 16384 || (long)w*h > maxPixels ||
                ops < 0 || ops > maxOperations || cursor < 0 || cursor > ops ||
                points < 0 || points > maxPoints || length > Integer.MAX_VALUE)
            throw new IOException("Invalid or oversized SuperInk sheet");
        byte[] file = new byte[(int)length];
        System.arraycopy(header,0,file,0,header.length);
        input.readFully(file,header.length,file.length-header.length);
        if (input.read() != -1) throw new IOException("Unexpected data after sheet");
        InkDocument sheet = new InkDocument(w,h,maxPoints,maxOperations);
        if (!decodeFile(sheet.storage,file)) throw new IOException("Damaged SuperInk sheet");
        return sheet;
    }

    public boolean begin(boolean erase, float diameter, float x, float y, float pressure) {
        return begin(erase ? Stroke.Tool.ERASER : Stroke.Tool.PEN,diameter,x,y,pressure);
    }

    /** A STROKE_ERASER gesture removes all directly touched strokes as one edit.
     * A miss leaves the undo/redo history unchanged. Use clear() for CLEAR. */
    public boolean begin(Stroke.Tool tool, float diameter, float x, float y, float pressure) {
        return start(storage,tool.ordinal(),diameter,x,y,pressure);
    }

    /** Use elapsed milliseconds since pen down. Failure cancels the stroke. */
    public boolean append(float x, float y, float pressure, int elapsedMs) {
        return add(storage, x, y, pressure, elapsedMs);
    }

    boolean resume(float x, float y, float pressure, int elapsedMs) {
        return resume(storage,x,y,pressure,elapsedMs);
    }

    public boolean commit() { return finish(storage); }
    public void cancel() { cancel(storage); }
    public boolean undo() { return undo(storage); }
    public boolean redo() { return redo(storage); }
    public boolean clear() { return clear(storage); }
    public void reset() { reset(storage); }
    public boolean canRedo() { return canRedo(storage); }
    public int count() { return count(storage); }

    /** Tool and nominal diameter of a committed operation, in sheet pixels. */
    public static class StrokeStyle {
        public final Stroke.Tool tool;
        public final float diameter;

        private StrokeStyle(Stroke.Tool tool, float diameter) {
            this.tool = tool;
            this.diameter = diameter;
        }

        /** Maximum tip diameter in sheet pixels at this pressure. For
         * directional calligraphy the actual width also depends on travel. */
        public float diameterAtPressure(float pressure) {
            if (!Float.isFinite(pressure)) throw new IllegalArgumentException("Invalid pressure");
            float p = Math.max(0,Math.min(1,pressure));
            if (tool == Stroke.Tool.DIRECTIONAL_CALLIGRAPHY)
                return diameter * Math.max(Math.min(1,.23f+1.77f*p),Math.min(.66f,.32f+.77f*p));
            if (tool == Stroke.Tool.CALLIGRAPHY) return diameter * (0.55f + 0.45f*p);
            if (tool == Stroke.Tool.PEN) return diameter * (0.30f + 0.70f*p);
            return diameter;
        }
    }

    /** A copy of one operation in replay order, including eraser and clear operations. */
    public static final class Stroke extends StrokeStyle {
        // Ordinals match ink_tool in superink.h.
        public enum Tool {
            PEN, ERASER, CLEAR, STROKE_ERASER, FIXED_PEN, MARKER, CALLIGRAPHY,
            LIGHT_MARKER, DARK_MARKER, DIRECTIONAL_CALLIGRAPHY;

            public boolean isMarker() {
                return this == MARKER || this == LIGHT_MARKER || this == DARK_MARKER;
            }

            public boolean isCalligraphy() {
                return this == CALLIGRAPHY || this == DIRECTIONAL_CALLIGRAPHY;
            }
        }
        /** x, y, pressure, elapsed milliseconds for each point. */
        public final float[] samples;

        private Stroke(Tool tool, float diameter, float[] samples) {
            super(tool,diameter);
            this.samples = samples;
        }
    }

    /** Query history without copying any coordinates or pressure samples. */
    public StrokeStyle strokeStyle(int index) {
        if (readStroke(storage,index,metadata,false) == null)
            throw new IndexOutOfBoundsException("Unknown stroke " + index);
        return new StrokeStyle(TOOLS[(int)metadata[0]],metadata[1]);
    }

    public Stroke stroke(int index) {
        float[] points = readStroke(storage,index,metadata,true);
        if (points == null) throw new IndexOutOfBoundsException("Unknown stroke " + index);
        return new Stroke(TOOLS[(int)metadata[0]],metadata[1],points);
    }

    /** Writes left, top, exclusive right, exclusive bottom. Returns false if empty. */
    public boolean bounds(int[] out) { return rect(storage, false, out); }
    boolean takeDirty(int[] out) { return rect(storage, true, out); }
    boolean markerFrame() { return markerFrame(storage); }
    void prepareMarkerScreen() { prepareMarkerScreen(storage); }

    void readPixels(int x, int y, int w, int h, int[] pixels) {
        if (x < 0 || y < 0 || w <= 0 || h <= 0 || x > width - w || y > height - h ||
                pixels.length < w * h) throw new IllegalArgumentException("Invalid pixel region");
        read(storage, width, x, y, w, h, pixels);
    }

    private static native int bytes(int w, int h, int points, int strokes);
    private static native boolean markerFrame(ByteBuffer b);
    private static native void prepareMarkerScreen(ByteBuffer b);
    private static native byte[] encodeFile(ByteBuffer b);
    private static native boolean decodeFile(ByteBuffer b, byte[] file);
    private static native boolean init(ByteBuffer b, int w, int h, int points, int strokes);
    private static native boolean start(ByteBuffer b, int tool, float d, float x, float y, float p);
    private static native boolean add(ByteBuffer b, float x, float y, float p, int ms);
    private static native boolean resume(ByteBuffer b, float x, float y, float p, int ms);
    private static native boolean finish(ByteBuffer b);
    private static native void cancel(ByteBuffer b);
    private static native boolean undo(ByteBuffer b);
    private static native boolean redo(ByteBuffer b);
    private static native boolean clear(ByteBuffer b);
    private static native void reset(ByteBuffer b);
    private static native boolean canRedo(ByteBuffer b);
    private static native int count(ByteBuffer b);
    private static native float[] readStroke(ByteBuffer b, int index, float[] metadata, boolean copySamples);
    private static native boolean rect(ByteBuffer b, boolean dirty, int[] out);
    private static native void read(ByteBuffer b, int stride, int x, int y, int w, int h, int[] pixels);
}
