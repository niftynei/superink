package dev.superink;

/** Non-Android portion of the Supernote overlay protocol. See docs/manta.md. */
final class DrawPathSession {
    interface Transport {
        boolean alive();
        boolean send(int code, int... fields);
    }

    private static final int AREAS = 1, SET_TOOL = 2, REFRESH = 6;
    private static final int RESET = 18888, RELEASE = 19999;
    enum Tool {
        TECHNICAL(10,0),
        INK(16,0),
        MARKER(11,-102),
        LIGHT_MARKER(11,254),
        DARK_MARKER(11,-101),
        CALLIGRAPHY(15,0),
        FREEHAND_ERASER(1,255);

        final int type, color;
        Tool(int type, int color) { this.type = type; this.color = color; }
    }

    private final Transport transport;
    private boolean claimed;
    private int left, top, right, bottom, size;
    private Tool tool;

    DrawPathSession(Transport transport) { this.transport = transport; }
    boolean active() { return claimed && transport.alive(); }

    boolean start(int x, int y, int w, int h, Tool requested, float diameterPixels) {
        int hundredths = Math.round(diameterPixels * 100);
        if (w <= 0 || h <= 0 || requested == null || !Float.isFinite(diameterPixels) ||
                hundredths <= 0 || !transport.alive()) {
            stop();
            return false;
        }
        boolean relocate = !active() || left != x || top != y || right != x+w || bottom != y+h;
        if (!relocate && tool == requested && size == hundredths) return true;
        if (relocate && claimed) stop();
        // Mark ownership before the reset. Even a partial setup must release.
        claimed = true;
        if ((relocate && !area(RESET)) ||
                !transport.send(SET_TOOL,requested.type,hundredths,requested.color) ||
                (relocate && !transport.send(AREAS,1,x,y,w,h,1))) {
            stop();
            return false;
        }
        left = x;
        top = y;
        right = x+w;
        bottom = y+h;
        tool = requested;
        size = hundredths;
        return true;
    }

    private boolean area(int edge) { return transport.send(AREAS,1,0,0,edge,edge,0); }

    void flush() {
        if (claimed && (!transport.alive() || !transport.send(REFRESH,255,0))) stop();
    }

    void stop() { stop(true); }

    void stop(boolean refresh) {
        if (!claimed) return;
        claimed = false;
        if (transport.alive()) {
            if (refresh) transport.send(REFRESH,255,0);
            area(RELEASE);
        }
    }
}
