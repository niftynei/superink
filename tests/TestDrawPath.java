package dev.superink;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static dev.superink.DrawPathSession.Tool.FREEHAND_ERASER;
import static dev.superink.DrawPathSession.Tool.INK;
import static dev.superink.DrawPathSession.Tool.MARKER;
import static dev.superink.DrawPathSession.Tool.LIGHT_MARKER;
import static dev.superink.DrawPathSession.Tool.DARK_MARKER;
import static dev.superink.DrawPathSession.Tool.CALLIGRAPHY;
import static dev.superink.DrawPathSession.Tool.TECHNICAL;

public final class TestDrawPath {
    private static final class FakePanel implements DrawPathSession.Transport {
        final List<String> trace = new ArrayList<>();
        int failAt = -1;
        boolean connected = true;

        public boolean alive() { return connected; }
        public boolean send(int code, int... args) {
            trace.add(code + Arrays.toString(args));
            return trace.size() != failAt;
        }
    }

    private static void checkRelease(FakePanel panel) {
        int n = panel.trace.size();
        assert panel.trace.get(n-2).equals("6[255, 0]");
        assert panel.trace.get(n-1).equals("1[1, 0, 0, 19999, 19999, 0]");
    }

    private static void eraserCommands() {
        FakePanel panel = new FakePanel();
        DrawPathSession overlay = new DrawPathSession(panel);
        assert overlay.start(0,120,1920,2210,TECHNICAL,22);
        // A matching width must never suppress a pen/eraser change.
        assert overlay.start(0,120,1920,2210,INK,22);
        assert overlay.start(0,120,1920,2210,INK,22);
        assert overlay.start(0,120,1920,2210,FREEHAND_ERASER,22);
        assert overlay.start(0,120,1920,2210,FREEHAND_ERASER,22);
        assert overlay.start(0,120,1920,2210,FREEHAND_ERASER,30);
        overlay.flush();
        assert overlay.start(0,120,1920,2210,TECHNICAL,30);
        assert panel.trace.equals(Arrays.asList("1[1, 0, 0, 18888, 18888, 0]",
                "2[10, 2200, 0]", "1[1, 0, 120, 1920, 2210, 1]",
                "2[16, 2200, 0]", "2[1, 2200, 255]", "2[1, 3000, 255]",
                "6[255, 0]", "2[10, 3000, 0]"));
        panel.failAt = panel.trace.size()+1;
        assert !overlay.start(0,120,1920,2210,FREEHAND_ERASER,22);
        assert !overlay.active();
        checkRelease(panel);
        panel.trace.clear();
        panel.failAt = -1;
        assert overlay.start(18,70,900,1100,FREEHAND_ERASER,16.5f);
        assert panel.trace.equals(Arrays.asList("1[1, 0, 0, 18888, 18888, 0]",
                "2[1, 1650, 255]", "1[1, 18, 70, 900, 1100, 1]"));
        assert !overlay.start(18,70,900,1100,FREEHAND_ERASER,Float.NaN);
        checkRelease(panel);
    }

    public static void main(String[] args) {
        eraserCommands();
        FakePanel panel = new FakePanel();
        DrawPathSession overlay = new DrawPathSession(panel);
        assert !overlay.active();
        assert overlay.start(0,120,1920,2210,TECHNICAL,4.5f);
        assert panel.trace.equals(Arrays.asList("1[1, 0, 0, 18888, 18888, 0]",
                "2[10, 450, 0]", "1[1, 0, 120, 1920, 2210, 1]"));
        assert overlay.start(0,120,1920,2210,TECHNICAL,4.5f) && panel.trace.size() == 3;
        assert overlay.start(0,120,1920,2210,TECHNICAL,2) && panel.trace.size() == 4;
        assert panel.trace.get(3).equals("2[10, 200, 0]");
        assert overlay.start(40,240,1820,2010,TECHNICAL,2) && panel.trace.size() == 9;
        assert panel.trace.get(8).equals("1[1, 40, 240, 1820, 2010, 1]");
        assert overlay.start(40,240,1820,2010,MARKER,38);
        assert panel.trace.get(9).equals("2[11, 3800, -102]");
        assert overlay.start(40,240,1820,2010,LIGHT_MARKER,38);
        assert overlay.start(40,240,1820,2010,LIGHT_MARKER,38);
        assert panel.trace.get(10).equals("2[11, 3800, 254]");
        assert overlay.start(40,240,1820,2010,DARK_MARKER,38);
        assert panel.trace.get(11).equals("2[11, 3800, -101]");
        assert overlay.start(40,240,1820,2010,CALLIGRAPHY,11);
        assert panel.trace.get(12).equals("2[15, 1100, 0]");
        overlay.stop();
        overlay.stop();
        assert panel.trace.size() == 15 && !overlay.active();
        checkRelease(panel);
        for (int fault = 1; fault <= 4; ++fault) {
            panel = new FakePanel();
            panel.failAt = fault;
            overlay = new DrawPathSession(panel);
            boolean opened = overlay.start(0,120,1920,2210,TECHNICAL,4.5f);
            assert opened == (fault == 4);
            if (opened) overlay.flush();
            assert !overlay.active();
            checkRelease(panel);
        }
        assert overlay.start(0,120,1920,2210,TECHNICAL,4.5f);
        panel.connected = false;
        assert !overlay.active();
        overlay.stop();
        System.out.println("SuperInk overlay protocol tests passed");
    }
}
