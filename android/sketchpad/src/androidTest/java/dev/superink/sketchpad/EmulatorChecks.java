package dev.superink.sketchpad;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import dev.superink.InkDocument;
import dev.superink.InkStore;
import dev.superink.LiveInk;
import dev.superink.SuperInkView;
import dev.superink.SuperInkView.EraserMode;
import dev.superink.SuperInkView.PenMode;
import dev.superink.TestInkService;

/** No third-party test dependencies. Execute with tools/test-emulator.sh. */
public final class EmulatorChecks extends Instrumentation {
    private static final int PEN = MotionEvent.TOOL_TYPE_STYLUS;
    private static final int FINGER = MotionEvent.TOOL_TYPE_FINGER;
    private SuperInkView sheet;
    private View root;
    private Throwable failure;
    private final TestInkService startup = new TestInkService("dev.superink.sketchpad");
    private final String checksDirectory = "checks-"+System.currentTimeMillis();

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        start();
    }

    private static void check(boolean result, String message) {
        if (!result) throw new AssertionError(message);
    }

    @Override public void callActivityOnCreate(Activity activity, Bundle state) {
        // Keep instrumentation edits out of the user's local sheets.
        if (activity instanceof SketchpadActivity)
            ((SketchpadActivity)activity).storageName = checksDirectory;
        super.callActivityOnCreate(activity,state);
        if (!(activity instanceof SketchpadActivity) || startup.tools != 0) return;
        // Exercise both startup choices before the first layout and focus grant.
        View decor = activity.getWindow().getDecorView();
        SuperInkView view = (SuperInkView)find(decor,null);
        check(find(decor,"C renderer")!=null && find(decor,"Pen").isSelected() &&
                !find(decor,"Pencil").isSelected() &&
                !view.isFixedWidthPen(),"Non-Supernote startup changed");
        ((SketchpadActivity)activity).selectInitialPreview("Supernote","Supernote");
        check(find(decor,"Manta preview").isSelected() && find(decor,"Pencil").isSelected() &&
                !find(decor,"Pen").isSelected() &&
                view.isFixedWidthPen() && !view.overlayActive(),"Manta not selected before layout");
        // Only the service endpoint is simulated for the first focus event.
        view.setLiveInk(startup.adapter);
        check(startup.tools==0,"Firmware contacted before focus");
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            check(Build.HARDWARE.startsWith("ranchu") || Build.HARDWARE.startsWith("goldfish"),
                    "Run the checks only on an Android emulator");
            Intent launch = new Intent(getTargetContext(), SketchpadActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            Activity activity = startActivitySync(launch);
            waitForIdleSync();
            // The main looper can go idle ahead of WindowManager's first
            // focus grant. A preview must never start in a background window.
            long deadline = SystemClock.uptimeMillis()+5000;
            while (root == null && SystemClock.uptimeMillis() < deadline) {
                runOnMainSync(() -> {
                    View decor = activity.getWindow().getDecorView();
                    if (activity.hasWindowFocus() && find(decor,null).isEnabled()) root = decor;
                });
                if (root == null) SystemClock.sleep(30);
            }
            check(root != null,"Emulator activity did not receive window focus");
            ui(() -> {
                sheet = (SuperInkView)find(root,null);
                check(sheet != null && sheet.document() != null && sheet.getWidth() > 520,
                        "Use a tablet emulator with a laid-out sheet");
                check(sheet.overlayActive() && startup.type==10 && startup.width==600 &&
                        startup.tools==1,"Manta did not start once at first focus");
                View style = find(root,"Pencil");
                tap("Pen");
                check(find(root,"Pen").isSelected() && !style.isSelected() &&
                        startup.type==16 && startup.width==600,"Pressure pen selection");
                tap("Calligraphy");
                check(startup.type==15 && startup.width==1100,"Calligraphy selection");
                tap("Fine");
                tap("Pen");
                check(startup.type==16 && startup.width==600,"Nib size leaked into Pen");
                tap("Calligraphy");
                check(startup.width==600 && find(root,"Fine").isSelected(),"Forgot calligraphy width");
                tap("Pencil");
                check(find(root,"Pencil")==style && style.isSelected() &&
                        startup.type==10 && startup.width==600,"Pencil did not return");
                tap("Erase stroke");
                check(!sheet.overlayActive() && !style.isSelected(),"Pen still selected while erasing");
                tap("Pencil");
                check(sheet.overlayActive() && style.isSelected() && startup.type==10,
                        "Manta did not resume after erase");
                sheet.setPenMode(PenMode.AUTO);
                // A failed Supernote startup must leave the app usable in software.
                ((SketchpadActivity)activity).selectInitialPreview("other","SUPERNote");
                check(!sheet.overlayActive() && find(root,"C renderer")!=null &&
                        find(root,"Pencil").isSelected(),"Missing service left a stale footer or pen");
                tap("Pen");
                sheet.setMantaPreview(false);
                sheet.setPenMode(PenMode.AUTO);
                liftChecks();
                inputChecks();
                pixelChecks();
                comparePreviews();
                overlayChecks();
                widthChecks();
                pressureChecks();
            });
            try (TestInkService.DefaultGuide guide = new TestInkService.DefaultGuide(getTargetContext())) {
                ui(this::specialtyPens);
            }
            ui(this::buttons);
            dotChecks();
            idleOverlayChecks();
            eraserCleanupChecks();
            ui(this::pixelEraseCleanup);
            pixelErasePause();
            strokeErasePause();
            nativeEraserChecks();
            trailChecks();
            persistenceChecks(launch);
            waitForIdleSync();
            result.putString("stream","SuperInk emulator checks passed\n");
            finish(Activity.RESULT_OK,result);
        } catch (Throwable error) {
            result.putString("stream",android.util.Log.getStackTraceString(error));
            finish(Activity.RESULT_CANCELED,result);
        }
    }

    private void persistenceChecks(Intent launch) throws Throwable {
        byte[][] expected = new byte[1][];
        ui(() -> {
            sheet.reset();
            if (sheet.isErasing()) tap("Pen");
            check(!sheet.isFixedWidthPen() && !sheet.isErasing(),"Expected pressure pen");
            tap("Fine");
            pressureEvent(MotionEvent.ACTION_DOWN,100,100,.1f);
            pressureEvent(MotionEvent.ACTION_MOVE,300,100,.8f);
            pressureEvent(MotionEvent.ACTION_UP,300,100,0);
            tap("Pencil");
            check(sheet.isFixedWidthPen(),"Expected fixed pen");
            tap("Broad");
            sendAt(MotionEvent.ACTION_DOWN,200,200);
            sendAt(MotionEvent.ACTION_UP,200,200);
            tap("Undo");
            expected[0] = sheet.document().snapshot().toByteArray();
            tap("Marker");
            tap("Medium");
            tap("Light");
            tap("Test sheet");
            sheet.clear();
        });
        File directory = new File(getTargetContext().getNoBackupFilesDir(),checksDirectory);
        InkStore disk = new InkStore(directory);
        // A test-sheet edit must never overwrite the real sheet, even if a
        // scheduled write runs after the view has switched documents.
        waitForFrameAfter(650);
        InkStore.Loaded saved = disk.load("My sheet");
        check(saved!=null && !saved.recovered &&
                Arrays.equals(saved.document.snapshot().toByteArray(),expected[0]),
                "Test sheet leaked into autosave");
        Activity restarted = startActivitySync(launch);
        long deadline = SystemClock.uptimeMillis()+5000;
        root = null;
        while (root==null && SystemClock.uptimeMillis()<deadline) {
            runOnMainSync(() -> {
                View decor = restarted.getWindow().getDecorView();
                if (restarted.hasWindowFocus() && find(decor,null).isEnabled()) root = decor;
            });
            if (root==null) SystemClock.sleep(30);
        }
        check(root!=null,"Restored activity did not gain focus");
        ui(() -> {
            sheet = (SuperInkView)find(root,null);
            check(sheet.penWidth()==3 && find(root,"Pen").isSelected(),"Forgot pressure width on launch");
            tap("Pencil");
            check(sheet.penWidth()==11 && find(root,"Broad").isSelected(),"Forgot Pencil width");
            tap("Marker");
            check(sheet.penWidth()==28 && find(root,"Light").isSelected(),"Forgot marker settings");
            check(Arrays.equals(sheet.document().snapshot().toByteArray(),expected[0]),
                    "Reopened history differs");
            tap("Redo");
            check(sheet.document().count()==2,"Reopened redo");
            tap("Clear");
            tap("Undo");
        });
        waitForFrameAfter(650);
        check(disk.load("My sheet").document.count()==2,"Autosave after reopen");
        disk.delete("My sheet");
        getTargetContext().deleteSharedPreferences(checksDirectory);
        getTargetContext().deleteSharedPreferences(checksDirectory+".pens");
        check(directory.delete(),"Test directory not empty");
    }

    private void ui(Runnable work) throws Throwable {
        runOnMainSync(() -> {
            try { work.run(); }
            catch (Throwable error) { failure = error; }
        });
        if (failure != null) throw failure;
    }

    private void waitForFrameAfter(int millis) throws InterruptedException {
        CountDownLatch drawn = new CountDownLatch(1);
        sheet.postOnAnimationDelayed(() -> sheet.postOnAnimation(drawn::countDown),millis);
        check(drawn.await(5,TimeUnit.SECONDS),"Android did not deliver a frame");
    }

    // The fake hardware overlay paints nothing. Only a real tile upload can
    // make the dot visible before the simulated pen is lifted.
    private void dotChecks() throws Throwable {
        Bitmap frame = Bitmap.createBitmap(400,220,Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(frame);
        Preview driver = new Preview();
        driver.fixed = true;
        InkStats stats = new InkStats(sheet,() -> { throw new AssertionError("Lost preview"); });
        ui(() -> {
            tap("My sheet");
            sheet.reset();
            sheet.setObserver(stats);
            sheet.setLiveInk(driver);
            sheet.draw(canvas);
            send(event(MotionEvent.ACTION_DOWN,0,PEN));
        });
        waitForFrameAfter(64);
        ui(() -> {
            sheet.draw(canvas);
            check(frame.getPixel(245,124)==Color.BLACK && sheet.document().count()==0,
                    "Stationary dot should be visible but uncommitted");
            send(event(MotionEvent.ACTION_CANCEL,0,PEN));
            sheet.draw(canvas);
            check(frame.getPixel(245,124)==Color.WHITE && sheet.snapshot(0)==null,"Ghost after cancel");
            send(event(MotionEvent.ACTION_DOWN,0,PEN));
            MotionEvent jitter = event(MotionEvent.ACTION_MOVE,0,PEN);
            jitter.setLocation(246,125);
            send(jitter);
        });
        waitForFrameAfter(64);
        ui(() -> {
            send(event(MotionEvent.ACTION_UP,0,PEN));
            check(stats.report("Manta",1,1).contains("ms from contact"),"Missing early frame stats");
            check(sheet.document().count()==1 && sheet.document().stroke(0).samples.length==8,
                    "Dot added duplicate marks or samples");
            sheet.undo();
            sheet.draw(canvas);
            send(event(MotionEvent.ACTION_DOWN,0,PEN));
            MotionEvent move = event(MotionEvent.ACTION_MOVE,0,PEN);
            move.addBatch(move.getEventTime()+1,345,124,1,1,0);
            move.addBatch(move.getEventTime()+1,245,124,1,1,0);
            send(move);
        });
        waitForFrameAfter(64);
        ui(() -> {
            sheet.draw(canvas);
            check(frame.getPixel(245,124)==Color.WHITE,"Moving pen triggered dot redraw");
            send(event(MotionEvent.ACTION_UP,0,PEN));
            sheet.draw(canvas);
            check(frame.getPixel(325,124)==Color.BLACK,"Moving stroke never reached the page");
            sheet.reset();
            sheet.draw(canvas);
            sheet.setEarlyDotPreview(false);
            send(event(MotionEvent.ACTION_DOWN,0,PEN));
        });
        waitForFrameAfter(64);
        ui(() -> {
            sheet.draw(canvas);
            check(frame.getPixel(245,124)==Color.WHITE,"Opt-out ignored");
            send(event(MotionEvent.ACTION_UP,0,PEN));
            check(stats.report("Manta",1,1).contains("Pending"),"Unexpected early frame");
            sheet.draw(canvas);
            check(frame.getPixel(245,124)==Color.BLACK,"Dot missing after pen-up");
            check(stats.report("Manta",1,1).contains("after lift"),"No post-lift timing");
            sheet.setEarlyDotPreview(true);
            sheet.reset();
            sheet.draw(canvas);
            // One quick tap, immediately followed by a letter, before the next frame.
            send(event(MotionEvent.ACTION_DOWN,0,PEN));
            send(event(MotionEvent.ACTION_UP,0,PEN));
            MotionEvent next = event(MotionEvent.ACTION_DOWN,0,PEN);
            next.setLocation(330,185);
            send(next);
            sheet.draw(canvas);
            check(frame.getPixel(245,124)==Color.BLACK,"Quick tap lost under following letter");
            send(event(MotionEvent.ACTION_CANCEL,0,PEN));
            check(sheet.document().count()==1 && sheet.snapshot(0).getWidth()==6,"Dot history or width");
            sheet.setLiveInk(null);
        });
        frame.recycle();
    }

    private View find(View v, String label) {
        if (label == null && v instanceof SuperInkView) return v;
        if (label != null && v instanceof Button && (label.contentEquals(((Button)v).getText()) ||
                label.equals(v.getContentDescription()))) return v;
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)v;
            for (int i=0;i<group.getChildCount();i++) {
                View match = find(group.getChildAt(i),label);
                if (match != null) return match;
            }
        }
        return null;
    }

    private void tap(String label) {
        View button = find(root,label);
        check(button != null && button.isEnabled() && button.performClick(),"Missing button "+label);
    }

    private MotionEvent event(int action,int flags,int... types) {
        return eventAtPressure(action,flags,.95f,types);
    }

    private MotionEvent eventAtPressure(int action,int flags,float pressure,int... types) {
        MotionEvent.PointerProperties[] properties = new MotionEvent.PointerProperties[types.length];
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[types.length];
        for (int i=0;i<types.length;i++) {
            properties[i] = new MotionEvent.PointerProperties();
            properties[i].id = i+3;
            properties[i].toolType = types[i];
            coords[i] = new MotionEvent.PointerCoords();
            coords[i].x = 245;
            coords[i].y = 124;
            coords[i].pressure = pressure;
        }
        long now = SystemClock.uptimeMillis();
        return MotionEvent.obtain(now-6,now-3,action,types.length,properties,coords,0,0,1,1,0,0,
                InputDevice.SOURCE_STYLUS,flags);
    }

    private void send(MotionEvent e) {
        try { check(sheet.dispatchTouchEvent(e),"Sheet did not accept gesture"); }
        finally { e.recycle(); }
    }

    private void sendAt(int action, float x, float y) {
        MotionEvent sample = event(action,0,PEN);
        sample.setLocation(x,y);
        send(sample);
    }

    // Sample a full repeat at the center of the mark. A gray band can look
    // solid on a monochrome refresh, so require actual white gaps and black ink.
    private boolean hatched(Bitmap frame,int x,int y,int pitch) {
        int black = 0;
        for (int i=0; i<pitch; ++i) {
            int pixel = frame.getPixel(x+i,y);
            if (pixel == Color.BLACK) ++black;
            else if (pixel != Color.WHITE) return false;
        }
        return black == (pitch==10 ? 4 : 3);
    }

    private void trailChecks() throws Throwable {
        Bitmap frame = Bitmap.createBitmap(480,270,Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(frame);
        ui(() -> {
            sheet.reset();
            InkDocument doc = sheet.document();
            for (int y=100; y<=200; y+=50) {
                check(doc.begin(false,6,100,y,1) && doc.append(400,y,1,15) && doc.commit(),
                        "Cannot prepare erase test");
            }
            // Start before the next display frame, crossing two tiles per line.
            sheet.refresh();
            tap("Erase stroke");
            sendAt(MotionEvent.ACTION_DOWN,200,60);
            sendAt(MotionEvent.ACTION_MOVE,200,120);
            sheet.draw(canvas);
            check(hatched(frame,300,100,8) && frame.getPixel(300,150)==Color.BLACK,"First hit");
            check(hatched(frame,194,90,10) && frame.getPixel(188,90)==Color.WHITE,
                    "Expected transparent gaps within the eraser diameter");
            int[] first = new int[24];
            frame.getPixels(first,0,24,188,90,24,1);
            sendAt(MotionEvent.ACTION_MOVE,200,60);
            sheet.draw(canvas);
            for (int x=0; x<24; ++x)
                check(frame.getPixel(188+x,90)==first[x],"Retracing filled the hatch");
            sendAt(MotionEvent.ACTION_MOVE,200,165);
            sheet.draw(canvas);
            check(hatched(frame,194,163,10) && frame.getPixel(300,150)==Color.BLACK,
                    "Trail should move ahead of the next whole-stroke refresh");
        });
        waitForFrameAfter(120);
        ui(() -> {
            sheet.draw(canvas);
            check(hatched(frame,300,150,8),"Stationary nib lost the pending selection");
            sendAt(MotionEvent.ACTION_UP,200,165);
            sheet.draw(canvas);
            check(hatched(frame,120,100,8) && hatched(frame,252,150,8) &&
                    frame.getPixel(300,200)==Color.BLACK && hatched(frame,194,130,10),
                    "Lift should retain the path and hatch only hit lines across tiles");
            check(sheet.document().count()==4,"Delayed visual feedback must not delay the edit");
        });
        waitForFrameAfter(300);
        ui(() -> {
            sheet.draw(canvas);
            check(frame.getPixel(300,100)==Color.WHITE && frame.getPixel(120,150)==Color.WHITE &&
                    frame.getPixel(200,130)==Color.WHITE && frame.getPixel(300,200)==Color.BLACK,
                    "Trail or hatch left after timeout");
            tap("Undo");
            sheet.draw(canvas);
            check(frame.getPixel(300,100)==Color.BLACK && frame.getPixel(300,150)==Color.BLACK,
                    "One undo should restore both strokes");
            sendAt(MotionEvent.ACTION_DOWN,200,100);
            sendAt(MotionEvent.ACTION_UP,200,100);
            sheet.draw(canvas);
            check(hatched(frame,300,100,8) && hatched(frame,194,95,10),"Tap preview");
            sendAt(MotionEvent.ACTION_DOWN,200,150);
        });
        waitForFrameAfter(300);
        ui(() -> {
            sheet.draw(canvas);
            check(frame.getPixel(300,100)==Color.WHITE && hatched(frame,300,150,8),
                    "Old callback disturbed a second swipe");
            sendAt(MotionEvent.ACTION_CANCEL,200,150);
            sheet.draw(canvas);
            check(frame.getPixel(300,150)==Color.BLACK,"Canceled line not restored");
            sendAt(MotionEvent.ACTION_DOWN,200,150);
            sendAt(MotionEvent.ACTION_UP,200,150);
            sheet.draw(canvas);
            tap("Undo");
            sheet.draw(canvas);
            check(frame.getPixel(300,150)==Color.BLACK,"Undo during preview");
            sheet.setStrokeEraseHoldMillis(0);
            sendAt(MotionEvent.ACTION_DOWN,200,150);
            sendAt(MotionEvent.ACTION_UP,200,150);
            sheet.draw(canvas);
            check(frame.getPixel(300,150)==Color.WHITE,"Zero hold should be immediate");
        });
        frame.recycle();
    }

    private void hover(int action) {
        hover(action,PEN);
    }

    private void hover(int action,int tool) {
        MotionEvent e = event(action,0,tool);
        e.setLocation(245,200);
        try { sheet.dispatchGenericMotionEvent(e); }
        finally { e.recycle(); }
    }

    private void pressureEvent(int action, float x, float y, float pressure) {
        MotionEvent sample = eventAtPressure(action,0,pressure,PEN);
        sample.setLocation(x,y);
        send(sample);
    }

    private void liftChecks() {
        Preview driver = new Preview();
        driver.fixed = true;
        sheet.setLiveInk(driver);
        check(sheet.overlayActive(),"Missing simulated technical pen");
        sendAt(MotionEvent.ACTION_DOWN,245,124);
        sendAt(MotionEvent.ACTION_MOVE,300,124);
        sendAt(MotionEvent.ACTION_MOVE,345,124);
        sendAt(MotionEvent.ACTION_UP,353,135);
        int[] bounds = new int[4];
        check(sheet.document().bounds(bounds) && bounds[2]==348 && bounds[3]==127,
                "Release pulled a straight line into a hook: "+java.util.Arrays.toString(bounds));
        check(sheet.document().stroke(0).samples.length==12,"Unexpected release sample");
        Bitmap straight = sheet.snapshot(0);
        sheet.undo();
        sheet.redo();
        check(straight.sameAs(sheet.snapshot(0)),"Hook returned on replay");
        sheet.reset();
        // A tap remains one full-width dot where the nib landed.
        sendAt(MotionEvent.ACTION_DOWN,245,124);
        pressureEvent(MotionEvent.ACTION_UP,255,134,0);
        check(sheet.document().stroke(0).samples.length==4 && sheet.snapshot(0).getWidth()==6,
                "Tap moved or disappeared on release");
        sheet.reset();
        pressureEvent(MotionEvent.ACTION_DOWN,245,124,0);
        pressureEvent(MotionEvent.ACTION_MOVE,345,124,0);
        pressureEvent(MotionEvent.ACTION_UP,353,135,0);
        check(straight.sameAs(sheet.snapshot(0)),"Pen without pressure stopped drawing");
        sheet.reset();
        // Preserve a real light-pressure hook, even in batched input, while
        // rejecting the trailing zero-pressure samples and a displaced up.
        sendAt(MotionEvent.ACTION_DOWN,245,124);
        MotionEvent move = event(MotionEvent.ACTION_MOVE,0,PEN);
        move.addBatch(move.getEventTime()+1,290,124,.4f,1,0);
        move.addBatch(move.getEventTime()+1,295,130,.002f,1,0);
        move.addBatch(move.getEventTime()+1,298,144,0,1,0);
        move.addBatch(move.getEventTime()+1,303,150,0,1,0);
        send(move);
        sendAt(MotionEvent.ACTION_UP,308,155);
        float[] samples = sheet.document().stroke(0).samples;
        check(samples.length==16 && samples[12]==295 && samples[13]==130 && samples[14]==.002f,
                "Lost a light contact or accepted zero-pressure motion");
        sheet.reset();
        // A second pointer lifting must never pull the pen across the page.
        send(event(MotionEvent.ACTION_DOWN,0,FINGER));
        send(event(MotionEvent.ACTION_POINTER_DOWN | (1<<8),0,FINGER,PEN));
        MotionEvent penUp = event(MotionEvent.ACTION_POINTER_UP | (1<<8),0,FINGER,PEN);
        penUp.setLocation(265,159);
        send(penUp);
        send(event(MotionEvent.ACTION_UP,0,FINGER));
        check(sheet.document().count()==1 && sheet.snapshot(0).getWidth()==6,"Palm and pen-up");
        sheet.reset();
        sheet.setPenLiftFilter(false);
        sendAt(MotionEvent.ACTION_DOWN,245,124);
        sendAt(MotionEvent.ACTION_MOVE,345,124);
        sendAt(MotionEvent.ACTION_UP,353,135);
        check(sheet.document().bounds(bounds) && bounds[3]==138,"Lift filter opt-out");
        sheet.setPenLiftFilter(true);
        sheet.setLiveInk(null);
        sheet.reset();
    }

    private void inputChecks() {
        InkDocument doc = sheet.document();
        send(event(MotionEvent.ACTION_DOWN,0,FINGER));
        send(event(MotionEvent.ACTION_POINTER_DOWN | (1 << 8),0,FINGER,PEN));
        send(event(MotionEvent.ACTION_POINTER_UP | (1 << 8),0x20,FINGER,PEN));
        send(event(MotionEvent.ACTION_UP,0,FINGER));
        check(doc.count() == 0 && sheet.snapshot(0) == null,"Canceled stylus + palm");
        send(event(MotionEvent.ACTION_DOWN,0,PEN));
        send(event(MotionEvent.ACTION_CANCEL,0,PEN));
        check(doc.count() == 0 && sheet.snapshot(0) == null,"Cancel should restore sheet");
        send(event(MotionEvent.ACTION_DOWN,0,PEN));
        send(event(MotionEvent.ACTION_DOWN,0,PEN));
        check(doc.count() == 1, "New pen-down after missing pen-up");
        MotionEvent hover = event(MotionEvent.ACTION_HOVER_ENTER,0,PEN);
        try { sheet.dispatchGenericMotionEvent(hover); }
        finally { hover.recycle(); }
        check(doc.count() == 2, "Hover after missing pen-up");
        sheet.reset();
        send(event(MotionEvent.ACTION_DOWN,0,PEN));
        MotionEvent move = event(MotionEvent.ACTION_MOVE,0,PEN);
        move.addBatch(move.getEventTime()+1,256,124,.65f,1,0);
        move.addBatch(move.getEventTime()+1,346,124,.4f,1,0);
        send(move);
        send(event(MotionEvent.ACTION_UP,0,PEN));
        check(doc.count() == 1 && doc.stroke(0).samples.length == 20,"Lost batched pen samples");
        check(Math.abs(doc.stroke(0).samples[10]-.65f)<.01f,"Lost pressure");
        check(!sheet.setMantaPreview(true),"Emulator must fall back to software");
        check(sheet.isFixedWidthPen(),"Missing Manta service changed selected pen");
        sheet.setMantaPreview(false);
        check(!sheet.isFixedWidthPen(),"Software pressure pen could not be selected");
    }

    private void pixelChecks() {
        Bitmap frame = Bitmap.createBitmap(sheet.getWidth(),sheet.getHeight(),Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(frame);
        sheet.draw(canvas);
        for (int x=245; x<345; ++x)
            check(frame.getPixel(x,124) == Color.BLACK,"Tile gap at "+x);
        Bitmap cropped = sheet.snapshot(0);
        check(cropped.getWidth() < 120 && cropped.getHeight() < 12,"Bad crop");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        check(cropped.compress(Bitmap.CompressFormat.PNG,100,out),"PNG encoding");
        Bitmap decoded = BitmapFactory.decodeByteArray(out.toByteArray(),0,out.size());
        check(cropped.sameAs(decoded),"PNG round trip");
        send(event(MotionEvent.ACTION_DOWN,0,MotionEvent.TOOL_TYPE_ERASER));
        send(event(MotionEvent.ACTION_UP,0,MotionEvent.TOOL_TYPE_ERASER));
        check(sheet.snapshot(0) == null,"Physical eraser defaults to whole strokes");
        tap("Undo");
        tap("Erase stroke");
        sheet.draw(canvas);
        Bitmap beforeHover = frame.copy(Bitmap.Config.ARGB_8888,false);
        hover(MotionEvent.ACTION_HOVER_ENTER);
        hover(MotionEvent.ACTION_HOVER_MOVE);
        sheet.draw(canvas);
        check(frame.sameAs(beforeHover),"Hover drew a cursor");
        hover(MotionEvent.ACTION_HOVER_EXIT);
        sheet.draw(canvas);
        check(frame.sameAs(beforeHover),"Hover exit changed the sheet");
        beforeHover.recycle();
        send(event(MotionEvent.ACTION_DOWN,0,PEN));
        sheet.draw(canvas);
        check(hatched(frame,240,119,10) && hatched(frame,336,124,8) &&
                frame.getPixel(245,104)==Color.WHITE,"Hatched tap or selection missing");
        MotionEvent move = event(MotionEvent.ACTION_MOVE,0,PEN);
        move.setLocation(310,180);
        send(move);
        sheet.draw(canvas);
        check(hatched(frame,271,152,10) && hatched(frame,305,180,10) &&
                frame.getPixel(330,180)==Color.WHITE,"Trail missing or outside footprint");
        send(event(MotionEvent.ACTION_CANCEL,0,PEN));
        sheet.draw(canvas);
        check(frame.getPixel(277,152)==Color.WHITE && frame.getPixel(340,124)==Color.BLACK,
                "Canceled erase left a trail");
        check(cropped.sameAs(sheet.snapshot(0)) && sheet.document().canRedo(),"Canceled stroke erase");
        send(event(MotionEvent.ACTION_DOWN,0,PEN));
        send(event(MotionEvent.ACTION_UP,0,PEN));
        check(sheet.snapshot(24)==null,"Hatching or ink in blank export");
        tap("Undo");
        check(cropped.sameAs(sheet.snapshot(0)),"Undo whole stroke");
        tap("Erase pixels");
        send(event(MotionEvent.ACTION_DOWN,0,PEN));
        send(event(MotionEvent.ACTION_UP,0,PEN));
        sheet.draw(canvas);
        check(frame.getPixel(245,124) == Color.WHITE && frame.getPixel(340,124)==Color.BLACK,
                "Pixel eraser removed too much or too little");
        tap("Pen");
        sheet.setPenMode(PenMode.AUTO);
        tap("Undo");
        check(cropped.sameAs(sheet.snapshot(0)),"Undo eraser");
        tap("Redo");
        tap("Clear");
        check(sheet.snapshot(0) == null,"Clear");
        tap("Undo");
        tap("Undo");
        check(cropped.sameAs(sheet.snapshot(0)),"Restore after clear");
        frame.recycle();
    }

    private static final class Preview implements LiveInk {
        boolean live, fixed, unavailable;
        int clears;
        float diameter;
        Rect requested;
        public boolean active() { return live; }
        public boolean fixedWidth() { return fixed; }
        public void stop() { live = false; }
        public void flush() { ++clears; }
        public boolean start(View v, Rect r, float diameter) {
            if (unavailable) return false;
            this.diameter = diameter;
            requested = new Rect(r);
            live = true;
            return true;
        }
    }

    private void idleOverlayChecks() throws Throwable {
        Bitmap frame = Bitmap.createBitmap(400,220,Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(frame);
        Preview driver = new Preview();
        driver.fixed = true;
        ui(() -> {
            sheet.reset();
            sheet.setLiveInk(driver);
            sendAt(MotionEvent.ACTION_DOWN,150,100);
            sendAt(MotionEvent.ACTION_UP,150,100);
            sheet.draw(canvas);
        });
        waitForFrameAfter(120);
        ui(() -> {
            check(driver.clears==0,"Idle clearing should be opt-in");
            sheet.setOverlayIdleClearMillis(60);
            sendAt(MotionEvent.ACTION_DOWN,200,100);
            sendAt(MotionEvent.ACTION_UP,200,100);
            sheet.draw(canvas);
            sendAt(MotionEvent.ACTION_DOWN,250,100);
        });
        waitForFrameAfter(120);
        ui(() -> {
            check(driver.clears==0,"Preview cleared during the next stroke");
            sendAt(MotionEvent.ACTION_UP,250,100);
            sheet.draw(canvas);
            check(driver.clears==0,"Preview cleared before the pause");
        });
        waitForFrameAfter(120);
        ui(() -> {
            check(driver.clears==1 && driver.active(),"Expected one clear after a pause");
            check(sheet.document().count()==3 && sheet.snapshot(0).getWidth()==106,
                    "Clearing preview damaged saved ink");
            sendAt(MotionEvent.ACTION_DOWN,300,100);
            sendAt(MotionEvent.ACTION_UP,300,100);
            sheet.draw(canvas);
            sheet.onWindowFocusChanged(false);
            sheet.onWindowFocusChanged(true);
        });
        waitForFrameAfter(120);
        ui(() -> {
            check(driver.clears==1,"Pending clear escaped into a later preview session");
            sheet.setOverlayIdleClearMillis(0);
            sheet.setLiveInk(null);
        });
        frame.recycle();
    }

    private void eraserCleanupChecks() throws Throwable {
        TestInkService panel = new TestInkService("dev.superink.sketchpad");
        Bitmap frame = Bitmap.createBitmap(480,270,Bitmap.Config.ARGB_8888);
        Bitmap blank = Bitmap.createBitmap(480,270,Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(frame);
        ui(() -> {
            sheet.reset();
            sheet.setLiveInk(panel.adapter);
            sheet.draw(new Canvas(blank));
            sendAt(MotionEvent.ACTION_DOWN,100,124);
            sendAt(MotionEvent.ACTION_MOVE,400,124);
            sendAt(MotionEvent.ACTION_UP,400,124);
            hover(MotionEvent.ACTION_HOVER_ENTER,MotionEvent.TOOL_TYPE_ERASER);
            check(!sheet.overlayActive() && panel.releases==1,"Default eraser left firmware armed");
            send(event(MotionEvent.ACTION_DOWN,0,MotionEvent.TOOL_TYPE_ERASER));
            send(event(MotionEvent.ACTION_UP,0,MotionEvent.TOOL_TYPE_ERASER));
            hover(MotionEvent.ACTION_HOVER_ENTER,MotionEvent.TOOL_TYPE_ERASER);
            sheet.draw(canvas);
            check(hatched(frame,240,119,10) && hatched(frame,300,124,8),
                    "Physical eraser did not show a hatched tap and selected line");
        });
        waitForFrameAfter(300);
        ui(() -> {
            // The eraser is still in hover range. No exit event is required.
            hover(MotionEvent.ACTION_HOVER_MOVE,MotionEvent.TOOL_TYPE_ERASER);
            sheet.draw(canvas);
            check(frame.sameAs(blank),"Physical eraser left ink or an icon after lift");
            hover(MotionEvent.ACTION_HOVER_ENTER);
            check(sheet.overlayActive() && panel.type==10,"Pen unavailable after hatched erase");
            tap("Undo");
            check(sheet.snapshot(0).getWidth()==306,"Physical erase undo lost original");
            sheet.setLiveInk(null);
        });
        blank.recycle();
        frame.recycle();
    }

    private void pixelEraseCleanup() {
        sheet.reset();
        InkDocument page = sheet.document();
        for (int y=80; y<=280; y+=100) {
            check(page.begin(false,12,50,y,1) && page.append(440,y,1,1) && page.commit(),
                    "Prepare pixel eraser test");
        }
        sheet.refresh();
        Bitmap frame = Bitmap.createBitmap(480,340,Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(frame);
        sheet.draw(canvas);
        Bitmap original = frame.copy(Bitmap.Config.ARGB_8888,false);
        tap("Erase pixels");
        // Cross two tile boundaries, retrace and finish beyond the last draw.
        sendAt(MotionEvent.ACTION_DOWN,256,30);
        sendAt(MotionEvent.ACTION_MOVE,256,310);
        sheet.draw(canvas);
        sendAt(MotionEvent.ACTION_MOVE,256,180);
        sheet.draw(canvas);
        for (int y=20; y<320; ++y) {
            for (int x=238; x<274; ++x) {
                if (Color.red(frame.getPixel(x,y)) < Color.red(original.getPixel(x,y)))
                    throw new AssertionError("Pixel eraser added dark pixels at "+x+","+y);
            }
        }
        check(hatched(frame,252,80,8) && hatched(frame,252,280,8),"Missing hatch on cut ink");
        sendAt(MotionEvent.ACTION_UP,330,180);
        sheet.draw(canvas);
        // Compare the entire frame, including blank paper, against the saved cut.
        int[] box = new int[4];
        check(page.bounds(box),"Erased too much");
        Bitmap saved = sheet.snapshot(0);
        Bitmap expected = Bitmap.createBitmap(480,340,Bitmap.Config.ARGB_8888);
        expected.eraseColor(Color.WHITE);
        new Canvas(expected).drawBitmap(saved,box[0],box[1],null);
        check(frame.sameAs(expected) && frame.getPixel(320,180)==Color.WHITE,
                "Lift left temporary ink or lost the last cut");
        tap("Undo");
        sheet.draw(canvas);
        check(frame.sameAs(original),"Pixel swipe undo");
        sendAt(MotionEvent.ACTION_DOWN,256,80);
        sheet.draw(canvas);
        sendAt(MotionEvent.ACTION_CANCEL,256,80);
        sheet.draw(canvas);
        check(frame.sameAs(original),"Canceled pixel swipe left hatching");
        sendAt(MotionEvent.ACTION_DOWN,256,30);
        sendAt(MotionEvent.ACTION_MOVE,256,310);
        sheet.draw(canvas);
        sendAt(MotionEvent.ACTION_MOVE,256,180);
        sendAt(MotionEvent.ACTION_MOVE,330,180);
        hover(MotionEvent.ACTION_HOVER_ENTER);
        sheet.draw(canvas);
        check(frame.sameAs(expected),"Missing pen-up left pixel hatching after hover");
        tap("Pen");
        sheet.setPenMode(PenMode.AUTO);
        original.recycle();
        expected.recycle();
        saved.recycle();
        frame.recycle();
    }

    private void pixelErasePause() throws Throwable {
        Bitmap frame = Bitmap.createBitmap(480,270,Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(frame);
        ui(() -> {
            sheet.reset();
            InkDocument doc = sheet.document();
            check(doc.begin(false,12,100,124,1) && doc.append(400,124,1,1) && doc.commit(),
                    "Prepare pause test");
            sheet.refresh();
            tap("Erase pixels");
            sendAt(MotionEvent.ACTION_DOWN,150,124);
            sendAt(MotionEvent.ACTION_MOVE,200,124);
            sheet.draw(canvas);
            check(hatched(frame,170,124,8),"Missing pixel preview before pause");
            // Deliberately omit both UP and hover.
        });
        waitForFrameAfter(300);
        ui(() -> {
            sheet.draw(canvas);
            for (int x=150; x<=200; ++x)
                check(frame.getPixel(x,124)==Color.WHITE,"Stuck preview while paused");
            check(sheet.document().count()==1,"Pause committed the gesture");
            sendAt(MotionEvent.ACTION_MOVE,350,124);
            sheet.draw(canvas);
            check(hatched(frame,264,124,8) && frame.getPixel(170,124)==Color.WHITE,
                    "Resumed movement revived an old hatch or lost the new one");
            sendAt(MotionEvent.ACTION_UP,350,124);
            sheet.draw(canvas);
            check(sheet.document().count()==2 && frame.getPixel(264,124)==Color.WHITE,
                    "Resumed swipe did not settle into one edit");
            tap("Undo");
            sheet.draw(canvas);
            for (int x=100; x<=400; ++x)
                check(frame.getPixel(x,124)==Color.BLACK,"One undo did not restore the full swipe");
            tap("Pen");
            sheet.setPenMode(PenMode.AUTO);
        });
        frame.recycle();
    }

    private void strokeErasePause() throws Throwable {
        Bitmap frame = Bitmap.createBitmap(480,270,Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(frame);
        ui(() -> {
            sheet.reset();
            for (int y : new int[]{80,180}) {
                sendAt(MotionEvent.ACTION_DOWN,100,y);
                sendAt(MotionEvent.ACTION_MOVE,400,y);
                sendAt(MotionEvent.ACTION_UP,400,y);
            }
            tap("Erase stroke");
            sendAt(MotionEvent.ACTION_DOWN,200,80);
            sendAt(MotionEvent.ACTION_MOVE,200,110);
            sheet.draw(canvas);
            check(hatched(frame,300,80,8),"No whole-stroke hatch");
        });
        waitForFrameAfter(800);
        ui(() -> {
            sheet.draw(canvas);
            for (int y=50; y<135; y++) for (int x=0; x<480; x++)
                check(frame.getPixel(x,y)==Color.WHITE,"Stranded path after missing UP");
            check(sheet.document().count()==2,"Pause should preserve pending erase");
            sendAt(MotionEvent.ACTION_MOVE,200,185);
            sheet.draw(canvas);
            check(hatched(frame,300,180,8) && frame.getPixel(300,80)==Color.WHITE,
                    "Resumed selection left stale hatching");
            sendAt(MotionEvent.ACTION_UP,200,185);
            sheet.redraw();
            sheet.draw(canvas);
            check(sheet.document().count()==3 && sheet.snapshot(0)==null &&
                    frame.getPixel(200,150)==Color.WHITE,"Redraw left an erase preview");
            tap("Undo");
            sheet.draw(canvas);
            check(frame.getPixel(300,80)==Color.BLACK && frame.getPixel(300,180)==Color.BLACK,
                    "One undo should restore both strokes");
            tap("Pen");
            sheet.setPenMode(PenMode.AUTO);
        });
        frame.recycle();
    }

    private void nativeEraserChecks() throws Throwable {
        TestInkService panel = new TestInkService("dev.superink.sketchpad");
        Bitmap frame = Bitmap.createBitmap(480,270,Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(frame);
        ui(() -> {
            sheet.reset();
            sheet.setLiveInk(panel.adapter);
            check(panel.type==10 && panel.width==600 && panel.color==0,"Initial Manta pen");
            sheet.setNativeEraserPreview(true);
            sendAt(MotionEvent.ACTION_DOWN,100,100);
            sendAt(MotionEvent.ACTION_MOVE,400,100);
            sendAt(MotionEvent.ACTION_UP,400,100);
            tap("Erase stroke");
            check(panel.type==1 && panel.color==255 && panel.width==2200 &&
                    sheet.eraserOverlay()==EraserMode.STROKE,"Native stroke eraser");
            sendAt(MotionEvent.ACTION_DOWN,200,40);
            sendAt(MotionEvent.ACTION_MOVE,200,130);
            sheet.draw(canvas);
            check(hatched(frame,300,100,8),"Native eraser lost stroke selection");
            check(hatched(frame,194,70,10),"Native mode suppressed moving hatching");
            sendAt(MotionEvent.ACTION_UP,200,130);
            sheet.draw(canvas);
            check(hatched(frame,194,70,10),"Missing post-lift hatch");
            check(panel.tools==2 && panel.clears==0 && panel.releases==0,
                    "Unnecessary reconfiguration or early clear");
            check(sheet.document().stroke(1).tool==InkDocument.Stroke.Tool.STROKE_ERASER,
                    "Wrong stroke erasure in history");
        });
        waitForFrameAfter(300);
        final int[] clears = {0};
        ui(() -> {
            check(panel.clears==1 && sheet.snapshot(0)==null,"Stale native eraser trail or edit");
            tap("Undo");
            Bitmap original = sheet.snapshot(0);
            check(original!=null && original.getWidth()==306,"Whole stroke undo");
            tap("Erase pixels");
            check(panel.type==1 && panel.width==3000 && panel.color==255 &&
                    sheet.eraserOverlay()==EraserMode.PIXEL,"Live eraser switch");
            sendAt(MotionEvent.ACTION_DOWN,250,100);
            sheet.draw(canvas);
            check(hatched(frame,245,100,8) && frame.getPixel(320,100)==Color.BLACK,
                    "Pixel cut should hatch only the removed ink");
            sendAt(MotionEvent.ACTION_UP,250,100);
            sheet.draw(canvas);
            for (int x=240; x<260; ++x)
                check(frame.getPixel(x,100)==Color.WHITE,"Pixel cut left hatching after lift");
            check(sheet.document().stroke(1).tool==InkDocument.Stroke.Tool.ERASER,
                    "Wrong pixel erasure in history");
            int before = panel.clears;
            tap("Pencil");
            check(panel.type==10 && panel.width==600 && panel.color==0 && panel.clears==before+1,
                    "Returning to the pen did not settle the eraser");
            tap("Undo");
            check(original.sameAs(sheet.snapshot(0)),"Pixel undo under firmware preview");
            original.recycle();
            hover(MotionEvent.ACTION_HOVER_ENTER,MotionEvent.TOOL_TYPE_ERASER);
            check(panel.type==1 && panel.width==3000,"Physical eraser did not use last mode");
            hover(MotionEvent.ACTION_HOVER_EXIT,MotionEvent.TOOL_TYPE_ERASER);
            check(panel.type==1,"Hover exit switched back to pen");
            send(event(MotionEvent.ACTION_DOWN,0,MotionEvent.TOOL_TYPE_ERASER));
            send(event(MotionEvent.ACTION_CANCEL,0,MotionEvent.TOOL_TYPE_ERASER));
            sendAt(MotionEvent.ACTION_DOWN,130,220);
            check(panel.type==10 && sheet.overlayActive(),"Writing tip without hover");
            clears[0] = panel.clears;
        });
        waitForFrameAfter(280);
        ui(() -> {
            check(panel.clears==clears[0],"Eraser callback cleared a new pen stroke");
            sendAt(MotionEvent.ACTION_UP,130,220);
            tap("Erase stroke");
            sheet.onWindowFocusChanged(false);
            check(!sheet.overlayActive() && panel.releases==1,"Lost focus without release");
            sheet.onWindowFocusChanged(true);
            check(sheet.eraserOverlay()==EraserMode.STROKE && panel.width==2200,
                    "Wrong tool after focus returned");
            sheet.setNativeEraserPreview(false);
            check(!sheet.overlayActive(),"Ignoring software eraser preference");
            sheet.setNativeEraserPreview(true);
            check(sheet.eraserOverlay()==EraserMode.STROKE,"Native eraser did not return");
            tap("Pencil");
            panel.rejectEraser = true;
            int releases = panel.releases;
            tap("Erase stroke");
            check(!sheet.overlayActive() && sheet.eraserOverlay()==null &&
                    panel.releases==releases+1,"Rejected eraser left firmware armed");
            sendAt(MotionEvent.ACTION_DOWN,200,40);
            sendAt(MotionEvent.ACTION_MOVE,200,130);
            sheet.draw(canvas);
            check(hatched(frame,194,70,10),"No software trail on eraser rejection");
            sendAt(MotionEvent.ACTION_CANCEL,200,130);
            tap("Pencil");
            check(sheet.overlayActive() && sheet.isFixedWidthPen() && panel.type==10,
                    "Eraser rejection disabled native pen");
            panel.rejectEraser = false;
            InkDocument saved = sheet.document();
            sheet.setDocument(new InkDocument(sheet.getWidth()*2,sheet.getHeight()*2,128,16));
            check(panel.width==300,"Unscaled pen on a half-scale sheet");
            send(event(MotionEvent.ACTION_DOWN,0,MotionEvent.TOOL_TYPE_ERASER));
            check(panel.type==1 && panel.width==1100,"Scaled eraser contact without hover");
            send(event(MotionEvent.ACTION_UP,0,MotionEvent.TOOL_TYPE_ERASER));
            sendAt(MotionEvent.ACTION_DOWN,150,180);
            sendAt(MotionEvent.ACTION_UP,150,180);
            check(panel.type==10 && panel.width==300 && sheet.document().count()==1,
                    "Eraser miss disturbed history or pen size");
            sheet.setDocument(saved);
            tap("Erase stroke");
            sheet.setStylusOnly(false);
            send(event(MotionEvent.ACTION_DOWN,0,FINGER));
            check(!sheet.overlayActive(),"Finger gesture left firmware eraser active");
            send(event(MotionEvent.ACTION_CANCEL,0,FINGER));
            check(sheet.eraserOverlay()==EraserMode.STROKE && panel.width==2200,
                    "Missing native eraser after finger gesture");
            sheet.setStylusOnly(true);
            tap("Pencil");
            sheet.setNativeEraserPreview(false);
            sheet.setLiveInk(null);
            sheet.setPenMode(PenMode.AUTO);
        });
        frame.recycle();
    }

    private void comparePreviews() {
        InkDocument original = sheet.document();
        Bitmap reference = null;
        for (int mode = 0; mode < 4; mode++) {
            sheet.setDocument(new InkDocument(sheet.getWidth(),sheet.getHeight(),256,32));
            if (mode == 1) sheet.setAndroidPreview(true);
            if (mode >= 2) {
                Preview preview = new Preview();
                preview.fixed = mode == 3;
                sheet.setLiveInk(preview);
                check(sheet.overlayActive(),"Test overlay unavailable");
            }
            send(event(MotionEvent.ACTION_DOWN,0,PEN));
            MotionEvent move = event(MotionEvent.ACTION_MOVE,0,PEN);
            move.addBatch(move.getEventTime()+1,510,190,.25f,1,0);
            send(move);
            send(event(MotionEvent.ACTION_UP,0,PEN));
            Bitmap pixels = sheet.snapshot(0);
            check(pixels != null && pixels.getWidth() > 260,"Missing stroke in mode "+mode);
            if (mode == 3) {
                InkDocument.Stroke op = sheet.document().stroke(0);
                check(op.tool == InkDocument.Stroke.Tool.FIXED_PEN && op.samples[10]==.25f,
                        "Fixed preview must preserve raw samples");
                check(!reference.sameAs(pixels),"Fixed preview still tapered");
                sheet.undo();
                sheet.redo();
                check(pixels.sameAs(sheet.snapshot(0)),"Fixed pen replay");
            } else if (reference == null) reference = pixels;
            else check(reference.sameAs(pixels),"Changed output in mode "+mode);
        }
        sheet.setLiveInk(null);
        sheet.setDocument(original);
    }

    private void overlayChecks() {
        Preview driver = new Preview();
        sheet.setLiveInk(driver);
        check(sheet.overlayActive() && driver.requested.width() == sheet.getWidth(),
                "Preview region");
        sheet.setEraser(true);
        check(!driver.active(),"Overlay remained during erase");
        sheet.setEraser(false);
        check(driver.active(),"Overlay failed to resume");
        hover(MotionEvent.ACTION_HOVER_ENTER,MotionEvent.TOOL_TYPE_ERASER);
        check(!driver.active(),"Black overlay still active during eraser hover");
        hover(MotionEvent.ACTION_HOVER_EXIT,MotionEvent.TOOL_TYPE_ERASER);
        check(!driver.active(),"Hover exit rearmed the pen before eraser contact");
        send(event(MotionEvent.ACTION_DOWN,0,MotionEvent.TOOL_TYPE_ERASER));
        check(!driver.active(),"Black overlay still active on eraser down");
        send(event(MotionEvent.ACTION_CANCEL,0,MotionEvent.TOOL_TYPE_ERASER));
        hover(MotionEvent.ACTION_HOVER_ENTER);
        check(driver.active(),"Writing tip did not restore preview");
        send(event(MotionEvent.ACTION_DOWN,0,MotionEvent.TOOL_TYPE_ERASER));
        check(!driver.active(),"Eraser contact without hover left preview active");
        send(event(MotionEvent.ACTION_CANCEL,0,MotionEvent.TOOL_TYPE_ERASER));
        send(event(MotionEvent.ACTION_DOWN,0,PEN));
        check(driver.active(),"Writing tip without hover did not restore preview");
        sheet.setEnabled(false);
        check(!driver.active() && sheet.document().count()==1,"Disable during pen contact");
        sheet.setEnabled(true);
        check(driver.active(),"Overlay failed to resume after enabling the view");
        sheet.onWindowFocusChanged(false);
        check(!driver.active(),"Overlay remained after focus loss");
        sheet.setLiveInk(null);
        sheet.onWindowFocusChanged(true);
    }

    private void widthChecks() {
        InkDocument original = sheet.document();
        InkDocument page = new InkDocument(sheet.getWidth(),sheet.getHeight(),256,64);
        sheet.setDocument(page);
        Preview driver = new Preview();
        driver.fixed = true;
        sheet.setLiveInk(driver);
        tap("Broad");
        check(driver.diameter == 11,"Broad preview diameter");
        Bitmap frame = Bitmap.createBitmap(480,600,Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(frame);
        for (int i=0; i<32; ++i) {
            if (i == 6) {
                sheet.setEraser(true);
                sheet.setEraser(false);
            }
            if (i == 10) {
                sheet.onWindowFocusChanged(false);
                sheet.onWindowFocusChanged(true);
                check(driver.active() && driver.diameter == 11,"Lost Broad on resume");
            }
            if (i == 16) {
                driver.live = false;
                driver.unavailable = true;
            }
            float y = 16.5f + 16*i, pressure = i%2 == 0 ? .08f : 1;
            pressureEvent(MotionEvent.ACTION_DOWN,100,y,pressure);
            pressureEvent(MotionEvent.ACTION_MOVE,380,y,pressure);
            pressureEvent(MotionEvent.ACTION_UP,380,y,0);
            InkDocument.Stroke stroke = page.stroke(i);
            check(stroke.diameter == 11 && stroke.tool == InkDocument.Stroke.Tool.FIXED_PEN,
                    "Broad changed at stroke "+i+" to "+stroke.tool+" / "+stroke.diameter);
            check(stroke.samples[2] == pressure,"Lost pressure data");
            if (i%5 == 0) sheet.draw(canvas);
        }
        check(!sheet.overlayActive(),"Expected software fallback");
        sheet.draw(canvas);
        Bitmap saved = sheet.snapshot(0);
        check(saved != null && saved.getHeight() == 16*31+11,"Broad bounds");
        for (int i=0; i<32; ++i) {
            for (int dy=-7; dy<=7; ++dy) {
                int expected = Math.abs(dy)<=5 ? Color.BLACK : Color.WHITE;
                check(frame.getPixel(256,16+16*i+dy)==expected,"Broad tile width at "+i);
                int row = 5+16*i+dy;
                if (row>=0 && row<saved.getHeight())
                    check(saved.getPixel(150,row)==expected,"Broad export width at "+i);
            }
        }
        String report = InkStats.penHistory(page);
        check(report.contains("Broad fixed (11 px)   32") && report.contains("Pressure-sensitive   0"),
                "Unexpected recorded widths: "+report);
        sheet.clear();
        check(!InkStats.penHistory(page).contains("Broad"),"History crossed a clear operation");
        sheet.undo();
        check(report.equals(InkStats.penHistory(page)),"Width report lost earlier ink on undo");
        check(saved.sameAs(sheet.snapshot(0)),"Broad changed on full replay");
        sheet.setPenMode(PenMode.AUTO);
        sheet.setLiveInk(null);
        pressureEvent(MotionEvent.ACTION_DOWN,200,550,.1f);
        pressureEvent(MotionEvent.ACTION_UP,200,550,0);
        check(page.stroke(32).tool == InkDocument.Stroke.Tool.PEN,
                "Explicit software selection should restore pressure");
        check(InkStats.penHistory(page).contains("Pressure-sensitive   1"),"Mixed width report");
        tap("Medium");
        sheet.setPenMode(PenMode.AUTO);
        sheet.setDocument(original);
        saved.recycle();
        frame.recycle();
    }

    private void pressureChecks() {
        InkDocument original = sheet.document();
        InkDocument page = new InkDocument(sheet.getWidth(),sheet.getHeight(),256,32);
        TestInkService panel = new TestInkService("dev.superink.sketchpad");
        InkStats stats = new InkStats(sheet,() -> {});
        sheet.setObserver(stats);
        sheet.setDocument(page);
        sheet.setLiveInk(panel.adapter);
        tap("Broad");
        check(panel.type==10 && panel.width==1100,"Missing fixed Broad");
        pressureEvent(MotionEvent.ACTION_DOWN,100,170.5f,.05f);
        pressureEvent(MotionEvent.ACTION_MOVE,410,170.5f,.05f);
        pressureEvent(MotionEvent.ACTION_UP,410,170.5f,0);
        tap("Pen");
        check(sheet.penWidth()==6 && panel.type==16,"Pressure inherited Pencil width");
        tap("Broad");
        check(!sheet.isFixedWidthPen() && panel.type==16 && panel.width==1100 &&
                panel.color==0 && panel.releases==0,"Ink pen switch at identical diameter");
        int calls = panel.tools;
        pressureEvent(MotionEvent.ACTION_DOWN,100,100.5f,.1f);
        MotionEvent ramp = eventAtPressure(MotionEvent.ACTION_MOVE,0,.1f,PEN);
        ramp.setLocation(180,100.5f);
        ramp.addBatch(ramp.getEventTime()+1,260,100.5f,1,1,0);
        ramp.addBatch(ramp.getEventTime()+1,350,100.5f,1,1,0);
        ramp.addBatch(ramp.getEventTime()+1,410,100.5f,.4f,1,0);
        send(ramp);
        pressureEvent(MotionEvent.ACTION_UP,460,140,0);
        InkDocument.Stroke op = page.stroke(1);
        check(op.tool==InkDocument.Stroke.Tool.PEN && op.diameter==11 &&
                op.samples.length==20 && op.samples[10]==1 && op.samples[16]==410,
                "Pressure history or lift filtering lost");
        check(panel.tools==calls && stats.report("Manta",1,1).contains("0.100 – 1.000") &&
                stats.report("Manta",1,1).contains("4.1 – 11.0 px"),
                "Batched pressure missing or pen reconfigured during stroke");
        Bitmap frame = Bitmap.createBitmap(480,240,Bitmap.Config.ARGB_8888);
        sheet.draw(new Canvas(frame));
        check(frame.getPixel(140,100)==Color.BLACK && frame.getPixel(140,104)==Color.WHITE &&
                frame.getPixel(300,104)==Color.BLACK && frame.getPixel(140,175)==Color.BLACK &&
                frame.getPixel(440,124)==Color.WHITE,"Expected light, heavy, fixed and no hook");
        Bitmap saved = sheet.snapshot(0);
        tap("Erase stroke");
        sendAt(MotionEvent.ACTION_DOWN,300,100);
        sendAt(MotionEvent.ACTION_UP,300,100);
        check(sheet.snapshot(0).getHeight()==11,"Pressure erase affected earlier fixed pen");
        tap("Undo");
        tap("Pen");
        check(panel.type==16 && saved.sameAs(sheet.snapshot(0)),"Pressure erasure or undo");
        sheet.onWindowFocusChanged(false);
        sheet.onWindowFocusChanged(true);
        check(panel.type==16 && panel.width==1100,"Lost pressure on resume");
        hover(MotionEvent.ACTION_HOVER_ENTER,MotionEvent.TOOL_TYPE_ERASER);
        hover(MotionEvent.ACTION_HOVER_ENTER);
        check(panel.type==16,"Pressure after physical eraser");
        tap("Pencil");
        sheet.clear();
        sheet.undo();
        check(panel.type==10 && saved.sameAs(sheet.snapshot(0)),"Pen switch changed old ink");
        panel.rejectInk = true;
        tap("Pen");
        check(!sheet.overlayActive() && !sheet.isFixedWidthPen() &&
                find(root,"Pen").isSelected(),"Pressure fallback");
        pressureEvent(MotionEvent.ACTION_DOWN,110,210,.15f);
        pressureEvent(MotionEvent.ACTION_UP,123,220,0);
        check(page.stroke(2).tool==InkDocument.Stroke.Tool.PEN &&
                page.stroke(2).samples.length==4,"Lost pressure or lift protection in fallback");
        tap("Medium");
        sheet.setLiveInk(null);
        sheet.setPenMode(PenMode.AUTO);
        sheet.setDocument(original);
        saved.recycle();
        frame.recycle();
    }

    private void calligraphyLoop(TestInkService panel) {
        sheet.setPenMode(PenMode.CALLIGRAPHY);
        sheet.setPenWidth(24);
        int requests = panel.tools;
        // Same pressure on both sides of a clockwise loop. The live path
        // stays with the firmware and the document preserves the heavier pull.
        for (int j=0; j<=48; j++) {
            double theta = 2*Math.PI*j/48;
            pressureEvent(j==0 ? MotionEvent.ACTION_DOWN : MotionEvent.ACTION_MOVE,
                    260+70*(float)Math.sin(theta),220-130*(float)Math.cos(theta),.4f);
        }
        pressureEvent(MotionEvent.ACTION_UP,320,85,0);
        check(sheet.overlayActive() && panel.type==15 && panel.width==2400 &&
                panel.tools==requests,"Calligraphy reconfigured during the loop");
        Bitmap loop = sheet.snapshot(0);
        int left = 0, right = 0;
        for (int x=0; x<loop.getWidth(); x++) {
            if (Color.red(loop.getPixel(x,loop.getHeight()/2))<128) {
                if (x<loop.getWidth()/2) ++left;
                else ++right;
            }
        }
        check(left>=10 && right>=left+3,"Loop lost its contrast "+left+" / "+right);
        sheet.redraw();
        check(loop.sameAs(sheet.snapshot(0)),"Redraw changed calligraphy");
        sheet.undo();
        check(sheet.snapshot(0)==null,"Calligraphy loop undo");
        sheet.redo();
        check(loop.sameAs(sheet.snapshot(0)),"Calligraphy loop redo");
        loop.recycle();
        sheet.reset();
    }

    private void specialtyPens() {
        InkDocument original = sheet.document();
        InkDocument page = new InkDocument(sheet.getWidth(),sheet.getHeight(),64,16);
        TestInkService panel = new TestInkService("dev.superink.sketchpad");
        sheet.setDocument(page);
        sheet.setLiveInk(panel.adapter);
        calligraphyLoop(panel);
        sheet.setPenMode(PenMode.MARKER);
        sheet.setPenWidth(38);
        check(sheet.overlayActive() && panel.type==10 && panel.width==300 && panel.color==0,
                "Marker guide must be a narrow technical pen");
        pressureEvent(MotionEvent.ACTION_DOWN,150,150,.1f);
        pressureEvent(MotionEvent.ACTION_MOVE,500,150,1);
        pressureEvent(MotionEvent.ACTION_UP,530,150,0);
        Bitmap stripe = sheet.snapshot(0);
        check(page.stroke(0).tool==InkDocument.Stroke.Tool.MARKER && stripe.getHeight()==38 &&
                stripe.getPixel(110,16)==0xff808080,"Marker shade, pressure or width");
        int clears = panel.clears;
        sheet.setPenMode(PenMode.CALLIGRAPHY);
        sheet.setPenWidth(24);
        check(panel.type==15 && panel.width==2400 && panel.color==0 && panel.clears==clears+1,
                "Immediate nib switch left a pending guide");
        pressureEvent(MotionEvent.ACTION_DOWN,250,100,.1f);
        pressureEvent(MotionEvent.ACTION_MOVE,250,225,1);
        pressureEvent(MotionEvent.ACTION_UP,300,260,0);
        Bitmap both = sheet.snapshot(0);
        check(page.stroke(1).tool==InkDocument.Stroke.Tool.DIRECTIONAL_CALLIGRAPHY &&
                page.stroke(1).samples.length==8 && both.getPixel(119,52)==Color.BLACK,
                "Lost nib, lift filter or contrast over marker");
        sheet.setEraserMode(EraserMode.STROKE);
        sheet.setEraser(true);
        sendAt(MotionEvent.ACTION_DOWN,250,215);
        sendAt(MotionEvent.ACTION_UP,250,215);
        check(stripe.sameAs(sheet.snapshot(0)),"Erase calligraphy above a marker");
        sheet.undo();
        sheet.setEraser(false);
        check(panel.type==15 && both.sameAs(sheet.snapshot(0)),"Undo after nib erase");
        int commands = panel.tools;
        sheet.setMarkerShade(SuperInkView.MarkerShade.LIGHT);
        check(panel.tools==commands && panel.type==15,"Shade change reconfigured the calligraphy pen");
        sheet.setPenMode(PenMode.MARKER);
        check(sheet.overlayActive() && panel.type==10 && panel.width==300 && panel.tools==commands+1,
                "Missing Light guide");
        commands = panel.tools;
        sendAt(MotionEvent.ACTION_DOWN,300,300);
        sendAt(MotionEvent.ACTION_UP,300,300);
        sheet.setMarkerShade(SuperInkView.MarkerShade.DARK);
        check(sheet.overlayActive() && panel.tools==commands,"Shade-only switch");
        sendAt(MotionEvent.ACTION_DOWN,350,300);
        sendAt(MotionEvent.ACTION_UP,350,300);
        Bitmap shades = sheet.snapshot(0);
        check(page.strokeStyle(2).tool==InkDocument.Stroke.Tool.LIGHT_MARKER &&
                page.strokeStyle(3).tool==InkDocument.Stroke.Tool.DARK_MARKER &&
                shades.getPixel(169,shades.getHeight()-12)==0xffc0c0c0 &&
                shades.getPixel(219,shades.getHeight()-12)==0xff606060,
                "Marker colors in export");
        sheet.redraw();
        check(shades.sameAs(sheet.snapshot(0)),"Redraw changed marker shades");
        sheet.setEraser(true);
        sheet.setEraser(false);
        check(sheet.overlayActive() && panel.type==10 && panel.width==300 &&
                sheet.markerShade()==SuperInkView.MarkerShade.DARK,"Eraser lost dark marker");
        sheet.undo();
        sheet.undo();
        check(both.sameAs(sheet.snapshot(0)),"Shade edit damaged earlier ink");
        shades.recycle();
        sheet.setPenWidth(3);
        check(!sheet.overlayActive(),"Guide obscured narrow marker");
        panel.rejectTechnical = true;
        sheet.setMarkerShade(SuperInkView.MarkerShade.GRAY);
        sheet.setPenWidth(24);
        check(!sheet.overlayActive(),"Rejected guide left firmware armed");
        sendAt(MotionEvent.ACTION_DOWN,300,300);
        sendAt(MotionEvent.ACTION_UP,300,300);
        check(page.stroke(2).tool==InkDocument.Stroke.Tool.MARKER,"Lost software marker");
        panel.rejectTechnical = false;
        sheet.setPenMode(PenMode.FIXED);
        check(sheet.overlayActive() && panel.type==10 && panel.width==2400,"Marker disabled other pens");
        sheet.setPenWidth(6);
        sheet.setLiveInk(null);
        sheet.setPenMode(PenMode.AUTO);
        sheet.setDocument(original);
        both.recycle();
        stripe.recycle();
    }

    private void buttons() {
        InkDocument saved = sheet.document();
        tap("Test sheet");
        check(sheet.document() != saved && sheet.document().count() == 43,"Test sheet");
        tap("My sheet");
        check(sheet.document() == saved && saved.count()==1 && saved.canRedo(),"Original history");
        tap("Stylus only");
        send(event(MotionEvent.ACTION_DOWN,0,FINGER));
        send(event(MotionEvent.ACTION_UP,0,FINGER));
        check(saved.count()==2 && !saved.canRedo(),"Touch branch");
        tap("Test sheet");
        tap("Pen + touch");
    }
}
