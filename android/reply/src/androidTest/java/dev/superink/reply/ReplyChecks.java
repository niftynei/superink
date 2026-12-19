package dev.superink.reply;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import dev.superink.InkDocument;
import dev.superink.InkEditor;
import dev.superink.LiveInk;
import dev.superink.SuperInkView;
import dev.superink.TestInkService;

import static dev.superink.InkEditor.Action.*;
import static android.view.MotionEvent.*;

/** Runs against the same AAR as Sketchpad, without linking any Sketchpad code. */
public final class ReplyChecks extends Instrumentation {
    private Activity activity;
    private InkEditor editor;
    private SuperInkView ink;
    private ImageView image;
    private Throwable error;
    private int compactHeight, edits;
    private byte[] original;
    private Bitmap preview;
    private final Panel panel = new Panel();

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        start();
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private void ui(Runnable work) throws Throwable {
        runOnMainSync(() -> {
            try { work.run(); }
            catch (Throwable t) { error = t; }
        });
        if (error != null) throw error;
    }

    private void frame() throws InterruptedException {
        CountDownLatch draw = new CountDownLatch(1);
        editor.postOnAnimation(() -> editor.postOnAnimation(draw::countDown));
        check(draw.await(5,TimeUnit.SECONDS),"No layout frame");
        waitForIdleSync();
    }

    @Override public void callActivityOnCreate(Activity target, Bundle state) {
        if (target instanceof ReplyActivity) {
            ((ReplyActivity)target).penSettings = "reply.checks.pens";
            target.getSharedPreferences("reply.checks.pens",Activity.MODE_PRIVATE).edit().clear().apply();
        }
        super.callActivityOnCreate(target,state);
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            check(Build.HARDWARE.startsWith("ranchu") || Build.HARDWARE.startsWith("goldfish"),
                    "Requires an Android emulator");
            activity = startActivitySync(new Intent(getTargetContext(),ReplyActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            ui(() -> {
                editor = activity.findViewById(R.id.editor);
                ink = editor.ink();
                image = activity.findViewById(R.id.attachment);
            });
            long deadline = SystemClock.uptimeMillis()+5000;
            do { frame(); } while (!activity.hasWindowFocus() && SystemClock.uptimeMillis()<deadline);
            try (TestInkService.DefaultGuide guide = new TestInkService.DefaultGuide(getTargetContext())) {
                markerChecks();
                guideCleanup();
            }
            ui(this::edgeReturns);
            ui(this::edgeErasing);
            ui(this::broadPressure);
            try (TestInkService.DefaultGuide guide = new TestInkService.DefaultGuide(getTargetContext())) {
                penBarChecks();
            }
            ui(this::compose);
            frame();
            ui(this::expanded);
            frame();
            ui(this::collapsed);
            frame();
            ui(this::placement);
            frame();
            ui(this::translated);
            frame();
            ui(this::hidden);
            frame();
            ui(this::fit);
            frame();
            ui(this::transformed);
            frame();
            ui(this::restored);
            if (Build.VERSION.SDK_INT >= 29) {
                pickerChecks();
                try (TestInkService.DefaultGuide guide = new TestInkService.DefaultGuide(getTargetContext())) {
                    guidePicker();
                }
            }
            result.putString("stream","Ink Reply embedding checks passed\n");
            finish(Activity.RESULT_OK,result);
        } catch (Throwable t) {
            result.putString("stream",android.util.Log.getStackTraceString(t));
            finish(Activity.RESULT_CANCELED,result);
        }
    }

    private Button find(View v, String text) {
        if (v instanceof Button && (text.contentEquals(((Button)v).getText()) ||
                text.equals(v.getContentDescription()))) return (Button)v;
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)v;
            for (int i=0; i<group.getChildCount(); ++i) {
                Button match = find(group.getChildAt(i),text);
                if (match != null) return match;
            }
        }
        return null;
    }

    private Button button(String text) {
        Button b = find(activity.getWindow().getDecorView(),text);
        check(b != null && b.isShown(),"Missing "+text);
        return b;
    }

    private void tap(String text) {
        Button b = button(text);
        check(b.isEnabled() && b.performClick(),"Disabled "+text);
    }

    private MotionEvent penEvent(int action,float x,float y) {
        PointerProperties props = new PointerProperties();
        props.id = 1;
        props.toolType = TOOL_TYPE_STYLUS;
        PointerCoords p = new PointerCoords();
        p.x=x; p.y=y; p.pressure=.6f;
        long now = SystemClock.uptimeMillis();
        return MotionEvent.obtain(now-1,now,action,1,new PointerProperties[]{props},
                new PointerCoords[]{p},0,0,1,1,0,0,InputDevice.SOURCE_STYLUS,0);
    }

    private void pen(int action,float x,float y) { send(penEvent(action,x,y)); }

    private void send(MotionEvent e) {
        try { check(ink.dispatchTouchEvent(e),"Input rejected"); }
        finally { e.recycle(); }
    }

    // A clear request alone can't prove that Android repainted the ink.
    // Wait for a real draw after the request, without another input event.
    private void liftMarker(TestInkService service, Bitmap frame, float x, float y) throws Throwable {
        CountDownLatch repainted = new CountDownLatch(1);
        Bitmap pending = frame.copy(Bitmap.Config.ARGB_8888,false);
        Canvas canvas = new Canvas(frame);
        ui(() -> {
            int clears = service.clears;
            ink.setObserver(new SuperInkView.Observer() {
                public void input(long delay, int samples, int history, float pressure) {}
                public void previewUnavailable() {}
                public void frame(long nanos) {
                    if (service.clears > clears) repainted.countDown();
                }
            });
            pen(ACTION_UP,x,y);
            ink.draw(canvas);
            check(service.clears==clears && !pending.sameAs(frame),
                    "No guide pixels to repaint when clearing the firmware line");
            // Both test paths are straight, with the last point at (x,y).
            // Only the thin centerline may darken, including at a crossing.
            int changes = 0;
            for (int j=0;j<frame.getHeight();j++) for (int i=0;i<frame.getWidth();i++) {
                int old = Color.red(pending.getPixel(i,j)), current = Color.red(frame.getPixel(i,j));
                if (old == current) continue;
                check(current < old && (y==150 ? Math.abs(j-y) : Math.abs(i-x))<=2,
                        "Guide changed pixels away from the nib");
                ++changes;
            }
            check(changes>40,"Guide missing along path");
        });
        check(repainted.await(3,TimeUnit.SECONDS),"No redraw after lift without another stroke");
        ui(() -> {
            ink.setObserver(null);
            ink.draw(canvas);
            check(pending.sameAs(frame),"Guide survived lift or changed the highlight");
        });
        pending.recycle();
    }

    // The test service paints nothing. Only the progressive display copy
    // can show the overlapping strokes before pen-up.
    private void markerChecks() throws Throwable {
        TestInkService service = new TestInkService("dev.superink.reply");
        Bitmap frame = Bitmap.createBitmap(640,260,Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(frame);
        ui(() -> startMarker(service,frame,canvas));
        liftMarker(service,frame,570,150);
        int requests = service.tools;
        Bitmap before = frame.copy(Bitmap.Config.ARGB_8888,false);
        for (SuperInkView.MarkerShade shade : SuperInkView.MarkerShade.values()) {
            ui(() -> {
                ink.setMarkerShade(shade);
                pen(ACTION_DOWN,272,95);
                pen(ACTION_MOVE,272,210);
                ink.draw(canvas);
                check(dots(frame,258,28)>0 && dots(frame,410)==dots(before,410),
                        "Marker overlap disturbed the band");
                for (int y=143;y<157;y++) for (int x=258;x<286;x++)
                    check(Color.red(frame.getPixel(x,y))<=Color.red(before.getPixel(x,y)),
                            "A second marker removed existing dots");
            });
            liftMarker(service,frame,272,210);
            ui(() -> {
                check(service.tools==requests && ink.overlayActive(),"Second marker reconfigured the guide");
                ink.undo();
                ink.draw(canvas);
                check(before.sameAs(frame),"Undo failed to restore original marker");
            });
        }
        ui(() -> crossMarker(service,frame,canvas,before));
    }

    private void startMarker(TestInkService service, Bitmap frame, Canvas canvas) {
        ink.setLiveInk(service.adapter);
        check(service.type==10 && ink.overlayActive(),"Missing fixed preview");
        tap("Erase stroke");
        check(!ink.overlayActive() && service.releases==1 && service.clears==0,
                "Unused pen needs only a release");
        tap("Pencil");
        ink.setMarkerShade(SuperInkView.MarkerShade.LIGHT);
        ink.setPenMode(SuperInkView.PenMode.MARKER);
        ink.setPenWidth(38);
        check(ink.overlayActive() && service.type==10 && service.width==300 &&
                service.color==0 && service.releases==1,"Missing marker guide at fit width");
        int requests = service.tools;
        ink.draw(canvas);
        pen(ACTION_DOWN,80,150);
        pen(ACTION_MOVE,320,150);
        ink.draw(canvas);
        check(dots(frame,120)>0 && dots(frame,410)==0,"Missing or premature Light stroke");
        pen(ACTION_MOVE,570,150);
        ink.draw(canvas);
        check(dots(frame,410)>0 && ink.document().count()==0 && service.tools==requests,
                "Pending Light marker did not advance");
    }

    private void crossMarker(TestInkService service, Bitmap frame, Canvas canvas, Bitmap before) {
        Bitmap gray = ink.snapshot(0);
        check(gray.getPixel(110,18)==0xffc0c0c0,"Display dots leaked into reply image");
        ink.setPenMode(SuperInkView.PenMode.FIXED);
        ink.setPenWidth(6);
        check(ink.overlayActive() && service.type==10,"Firmware did not resume for Fixed");
        int requests = service.tools;
        pen(ACTION_DOWN,270,90);
        ink.draw(canvas);
        check(before.sameAs(frame),"Ordinary pen contact should stay on firmware");
        pen(ACTION_MOVE,270,205);
        ink.draw(canvas);
        check(frame.getPixel(270,150)==Color.BLACK && dots(frame,410)==dots(before,410) &&
                ink.document().count()==1 && service.tools==requests && ink.overlayActive(),
                "Crossing missing before lift or firmware interrupted");
        Bitmap crossing = frame.copy(Bitmap.Config.ARGB_8888,false);
        pen(ACTION_UP,270,205);
        ink.draw(canvas);
        check(frame.sameAs(crossing),"Crossing shifted after lift");
        crossing.recycle();
        ink.undo();
        ink.draw(canvas);
        check(before.sameAs(frame),"Undo disturbed marker pattern");
        int clears = service.clears;
        tap("Erase stroke");
        check(service.releases==2 && service.clears==clears+1,"Used overlay was not cleared and released");
        tap("Pencil");
        ink.setEraserMode(SuperInkView.EraserMode.PIXEL);
        ink.setEraser(true);
        pen(ACTION_DOWN,268,90);
        pen(ACTION_MOVE,268,205);
        ink.draw(canvas);
        pen(ACTION_UP,268,205);
        ink.draw(canvas);
        check(dots(frame,253,30)==0,"Pixel erase left marker dots");
        ink.undo();
        ink.draw(canvas);
        check(before.sameAs(frame),"Eraser leaked a hatch or shifted the dots");
        ink.setEraser(false);
        ink.setEraserMode(SuperInkView.EraserMode.STROKE);
        ink.setLiveInk(null);
        ink.draw(canvas);
        check(frame.getPixel(170,150)==0xffc0c0c0 && gray.sameAs(ink.snapshot(0)),
                "Software display or exported shade changed");
        ink.setMarkerShade(SuperInkView.MarkerShade.GRAY);
        ink.reset();
        frame.recycle();
        before.recycle();
        gray.recycle();
    }

    // Let a stale delayed callback run if it escaped cancellation.
    private void waitForGuide() throws InterruptedException {
        CountDownLatch elapsed = new CountDownLatch(1);
        editor.postOnAnimationDelayed(elapsed::countDown,100);
        check(elapsed.await(3,TimeUnit.SECONDS),"No animation after guide");
        frame();
    }

    private void guideCleanup() throws Throwable {
        TestInkService service = new TestInkService("dev.superink.reply");
        Bitmap sample = Bitmap.createBitmap(640,260,Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(sample);
        ui(() -> {
            ink.setLiveInk(service.adapter);
            ink.setPenMode(SuperInkView.PenMode.MARKER);
            ink.setPenWidth(38);
            ink.setOverlayIdleClearMillis(700);
            pen(ACTION_DOWN,80,150);
            pen(ACTION_MOVE,500,150);
            ink.draw(canvas);
            check(dots(sample,290)>0 && service.clears==0,"Marker hidden behind guide");
            int band = dots(sample,290);
            pen(ACTION_UP,500,150);
            ink.draw(canvas);
            check(service.clears==0 && dots(sample,290)>band,"Guide missing before marker presentation");
            pen(ACTION_DOWN,265,90);
            pen(ACTION_MOVE,265,215);
            ink.draw(canvas);
            check(dots(sample,290)==band,"Previous guide still visible during new contact");
        });
        waitForGuide();
        ui(() -> {
            check(service.clears==0 && ink.document().count()==1,"Cleared guide during new contact");
            pen(ACTION_UP,265,215);
            ink.setOverlayIdleClearMillis(0);
        });
        waitForGuide();
        ui(() -> {
            check(service.clears==1 && ink.overlayActive() && ink.document().count()==2,
                    "Guide should clear once after the last committed band");
            Bitmap gray = ink.snapshot(0);
            int[] pixels = new int[gray.getWidth()*gray.getHeight()];
            gray.getPixels(pixels,0,gray.getWidth(),0,0,gray.getWidth(),gray.getHeight());
            int darkest = 255;
            for (int color : pixels) darkest = Math.min(darkest,Color.red(color));
            check(darkest==128,"Expected only Gray marker in reply, darkest value "+darkest);
            gray.recycle();
            pen(ACTION_DOWN,190,120);
            pen(ACTION_CANCEL,240,160);
            check(service.clears==2 && ink.document().count()==2,"Guide cancel left a mark");
            pen(ACTION_DOWN,100,100);
            pen(ACTION_UP,100,100);
            ink.draw(canvas);
            ink.setPenMode(SuperInkView.PenMode.FIXED);
            ink.setPenWidth(6);
            check(service.clears==3 && service.width>300,"Guide outlived switch to fixed");
            pen(ACTION_DOWN,240,100);
        });
        waitForGuide();
        ui(() -> {
            check(service.clears==3,"Late guide callback cleared fixed ink");
            pen(ACTION_UP,240,100);
            ink.setLiveInk(null);
            ink.reset();
        });
        sample.recycle();
    }

    @android.annotation.TargetApi(29)
    private void guidePicker() throws Throwable {
        TestInkService service = new TestInkService("dev.superink.reply");
        ui(() -> {
            editor.setTools(PEN_BAR,ERASE_STROKE,ERASE_PIXELS,UNDO,REDO);
            ink.setLiveInk(service.adapter);
            ink.setPenMode(SuperInkView.PenMode.MARKER);
            ink.setPenWidth(28);
        });
        for (int i=0; i<3; i++) {
            boolean cancel = i==0, enabled = i!=2;
            ui(() -> check(button("Marker").performLongClick(),"Marker did not open the picker"));
            frame();
            ui(() -> {
                for (View root : android.view.inspector.WindowInspector.getGlobalWindowViews()) {
                    Button option = find(root,"Show a thin guide line while highlighting");
                    if (!(option instanceof android.widget.CheckBox)) continue;
                    android.widget.CheckBox box = (android.widget.CheckBox)option;
                    check(box.isChecked()==enabled,"Guide preference lost");
                    check(box.performClick(),"Could not toggle marker guide");
                    check(find(root,cancel ? "Cancel" : "Use pen").performClick(),"Picker action");
                    return;
                }
                throw new AssertionError("Manta guide option missing");
            });
            long deadline = SystemClock.uptimeMillis()+3000;
            do { frame(); } while (!activity.hasWindowFocus() && SystemClock.uptimeMillis()<deadline);
            ui(() -> {
                check(ink.hasWindowFocus() && ink.overlayActive()==(cancel || !enabled),
                        "Guide state after "+(cancel ? "Cancel" : "Use pen")+
                        " previous="+enabled+" active="+ink.overlayActive()+" focus="+ink.hasWindowFocus()+
                        " pen="+ink.penMode()+" requests="+service.tools+" width="+service.width);
                if (!ink.overlayActive()) {
                    Bitmap band = Bitmap.createBitmap(640,260,Bitmap.Config.ARGB_8888);
                    Canvas canvas = new Canvas(band);
                    pen(ACTION_DOWN,80,150);
                    pen(ACTION_MOVE,500,150);
                    ink.draw(canvas);
                    Bitmap pending = band.copy(Bitmap.Config.ARGB_8888,false);
                    pen(ACTION_UP,500,150);
                    ink.draw(canvas);
                    check(pending.sameAs(band),"Guide appeared with preference off");
                    check(ink.snapshot(0)!=null,"Guide opt-out lost marker");
                    pending.recycle();
                    band.recycle();
                }
            });
        }
        ui(() -> ink.setLiveInk(null));
    }

    private int dots(Bitmap frame,int x) { return dots(frame,x,80); }

    private int dots(Bitmap frame,int x,int width) {
        int dark = 0;
        for (int y=146;y<154;y++) for (int i=x;i<x+width;i++)
            if (Color.red(frame.getPixel(i,y))<128) ++dark;
        return dark;
    }

    private void edgeReturns() {
        ink.setLiveInk(panel);
        // The panel paints nothing. Inspect the document layer after another
        // contact, when the firmware's version would have disappeared.
        pen(ACTION_DOWN,100,180);
        pen(ACTION_MOVE,100,45);
        pen(ACTION_MOVE,100,-45);
        pen(ACTION_MOVE,450,-45);
        pen(ACTION_MOVE,450,45);
        pen(ACTION_MOVE,450,180);
        pen(ACTION_UP,450,180);
        pen(ACTION_DOWN,310,230);
        pen(ACTION_UP,310,230);
        ink.redraw();
        Bitmap frame = Bitmap.createBitmap(550,250,Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(frame);
        ink.draw(canvas);
        check(frame.getPixel(100,120)==Color.BLACK && frame.getPixel(450,120)==Color.BLACK,
                "Returning ink disappeared after the next stroke");
        check(frame.getPixel(100,4)==Color.BLACK && frame.getPixel(450,4)==Color.BLACK,
                "Crossings stopped short of the writing boundary");
        for (int y=0;y<180;y++) check(frame.getPixel(270,y)==Color.WHITE,
                "Connected two separate passes across the margin");
        ink.undo();
        Bitmap both = ink.snapshot(0);
        check(both.getWidth()>340f*ink.document().width/ink.pageBounds().width(),
                "Cropped reply lost return");
        ink.undo();
        check(ink.snapshot(0)==null,"One pen contact must undo together");
        ink.redo();
        check(both.sameAs(ink.snapshot(0)),"Redo lost a section");
        tap("Preview reply");
        check(((BitmapDrawable)image.getDrawable()).getBitmap().sameAs(ink.snapshot(20)),
                "Reply preview lost a section");
        byte[] history = ink.document().snapshot().toByteArray();
        pen(ACTION_DOWN,170,160);
        pen(ACTION_MOVE,-30,130);
        pen(ACTION_MOVE,140,100);
        pen(ACTION_CANCEL,140,100);
        check(Arrays.equals(history,ink.document().snapshot().toByteArray()) &&
                both.sameAs(ink.snapshot(0)) && ink.document().canRedo(),
                "Canceled return overwrote redo or leaked ink");

        // A single batched event can contain several exits and re-entries.
        // The bottom edge is the viewport edge, above the hidden part of the sheet.
        ink.reset();
        int bottom = ink.pageBounds().bottom;
        pen(ACTION_DOWN,100,bottom-110);
        MotionEvent move = penEvent(ACTION_MOVE,100,bottom+90);
        move.addBatch(move.getEventTime()+1,300,bottom+90,.4f,1,0);
        move.addBatch(move.getEventTime()+1,300,bottom-110,.5f,1,0);
        move.addBatch(move.getEventTime()+1,300,bottom+80,.6f,1,0);
        move.addBatch(move.getEventTime()+1,450,bottom+80,.7f,1,0);
        move.addBatch(move.getEventTime()+1,450,bottom-110,.8f,1,0);
        send(move);
        pen(ACTION_UP,540,bottom-180);
        check(ink.document().count()==3,"Missing batched return");
        InkDocument.Stroke last = ink.document().stroke(2);
        float factor = (float)ink.document().width / ink.pageBounds().width();
        check(last.samples[last.samples.length-2]==.8f &&
                Math.abs(last.samples[last.samples.length-4]-450*factor)<1,
                "Return lost pressure or kept the lift hook");
        check(ink.snapshot(0).getHeight()<110*factor+10,"Drew into collapsed area");
        canvas.save();
        canvas.translate(0,200-bottom);
        ink.draw(canvas);
        canvas.restore();
        for (int x : new int[]{100,300,450})
            check(frame.getPixel(x,145)==Color.BLACK,"Lost a batched section");
        check(frame.getPixel(200,199)==Color.WHITE,"Drew along collapsed edge");
        ink.undo();
        check(ink.snapshot(0)==null,"Batched exit took more than one undo");
        ink.reset();
        ink.setLiveInk(null);
        // The Android path preview has its own geometry during contact.
        // Leave through the right edge, return through the top.
        ink.setAndroidPreview(true);
        int right = ink.pageBounds().right;
        pen(ACTION_DOWN,right-200,200);
        pen(ACTION_MOVE,right+60,200);
        pen(ACTION_MOVE,right-400,-60);
        pen(ACTION_MOVE,right-400,120);
        canvas.save();
        canvas.translate(550-right,0);
        ink.draw(canvas);
        check(frame.getPixel(150,50)==Color.BLACK && frame.getPixel(500,200)==Color.BLACK &&
                frame.getPixel(350,100)==Color.WHITE,"Path preview joined unrelated edges");
        pen(ACTION_UP,right-400,120);
        ink.draw(canvas);
        check(frame.getPixel(150,50)==Color.BLACK && frame.getPixel(500,200)==Color.BLACK &&
                frame.getPixel(350,100)==Color.WHITE,"Saved ink differs at the crossing");
        canvas.restore();
        ink.setAndroidPreview(false);
        ink.reset();
        frame.recycle();
    }

    private void edgeErasing() {
        Bitmap frame = Bitmap.createBitmap(550,250,Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(frame);
        // Three independent lines. The two outer ones should be affected.
        for (float x : new float[]{100,275,450}) {
            pen(ACTION_DOWN,x,1);
            pen(ACTION_MOVE,x,210);
            pen(ACTION_UP,x,210);
        }
        Bitmap before = ink.snapshot(0);
        ink.setEraser(true);
        for (SuperInkView.EraserMode mode : SuperInkView.EraserMode.values()) {
            ink.setEraserMode(mode);
            pen(ACTION_DOWN,100,120);
            pen(ACTION_MOVE,100,-45);
            pen(ACTION_MOVE,450,-45);
            pen(ACTION_MOVE,450,120);
            ink.draw(canvas);
            for (int y=0;y<100;++y) check(frame.getPixel(225,y)==Color.WHITE,
                    "Hatched path bridged the gap");
            pen(ACTION_UP,450,120);
            ink.redraw();
            ink.draw(canvas);
            check(frame.getPixel(100,65)==Color.WHITE && frame.getPixel(450,65)==Color.WHITE &&
                    frame.getPixel(275,5)==Color.BLACK,"Eraser lost the return or cut across the gap");
            ink.undo();
            check(before.sameAs(ink.snapshot(0)),"Split eraser drag failed to undo together");
        }
        ink.setEraser(false);
        ink.setEraserMode(SuperInkView.EraserMode.STROKE);
        ink.reset();
        frame.recycle();
    }

    private void broadPressure() {
        ink.setLiveInk(panel);
        float scale = (float)ink.pageBounds().width()/ink.document().width;
        tap("Broad");
        check(ink.penWidth()==11 && panel.fixed && Math.abs(panel.width-11*scale)<.01,
                "Fixed Broad changed");
        tap("Pen");
        check(ink.penWidth()==6,"Pencil leaked into first Pen selection");
        tap("Broad");
        check(ink.penWidth()==15 && !panel.fixed && Math.abs(panel.width-15*scale)<.01,
                "Pressure Broad overlay diameter");
        pen(ACTION_DOWN,150,180);
        pen(ACTION_MOVE,500,180);
        pen(ACTION_UP,500,180);
        InkDocument.Stroke mark = ink.document().stroke(0);
        check(mark.diameter==15 && mark.tool==InkDocument.Stroke.Tool.PEN && mark.samples[2]==.6f,
                "Broad pressure samples or style changed");
        Bitmap saved = ink.snapshot(0);
        float coverage = 0;
        for (int y=0;y<saved.getHeight();++y)
            coverage += (255-Color.red(saved.getPixel(saved.getWidth()/2,y)))/255f;
        check(Math.abs(coverage-10.8f)<.02f,"Pressure Broad rendered at "+coverage+" px");
        ink.setEraserMode(SuperInkView.EraserMode.PIXEL);
        ink.setEraser(true);
        pen(ACTION_DOWN,300,180);
        pen(ACTION_UP,300,180);
        check(ink.document().strokeStyle(1).diameter==33,"Pressure changed the eraser size");
        ink.undo();
        ink.setEraser(false);
        ink.setEraserMode(SuperInkView.EraserMode.STROKE);
        ink.setLiveInk(null);
        check(ink.penWidth()==15 && saved.sameAs(ink.snapshot(0)),"Lost ink on overlay switch");
        tap("Fine");
        check(ink.penWidth()==3,"Pressure Fine changed");
        tap("Medium");
        check(ink.penWidth()==6,"Pressure Medium changed");
        tap("Pencil");
        check(ink.penWidth()==11 && saved.sameAs(ink.snapshot(0)),"Tool changes altered history");
        ink.reset();
        saved.recycle();
    }

    private void penBarChecks() throws Throwable {
        TestInkService service = new TestInkService("dev.superink.reply");
        Rect bounds = new Rect();
        int[] erase = new int[2];
        ui(() -> {
            ink.setLiveInk(service.adapter);
            for (String name : new String[]{"Pencil","Pen","Calligraphy","Marker"}) {
                Button tool = button(name);
                check(tool.getCompoundDrawables()[1]!=null && tool.getWidth()>=
                        48*activity.getResources().getDisplayMetrics().density,"Small or missing icon "+name);
            }
            button("Erase stroke").getLocationOnScreen(erase);
            bounds.set(ink.pageBounds());
            tap("Pen");
            tap("Broad");
            tap("Adjust width");
            for (int i=0; i<4; ++i) tap("Decrease width");
            tap("Done");
            check(ink.penWidth()==11 && !button("Broad").isSelected() &&
                    service.type==16,"Pressure override swallowed exact width");
            tap("Pencil");
            tap("Fine");
            tap("Calligraphy");
            tap("Broad");
            tap("Calligraphy");
            tap("Increase width");
            check(ink.penWidth()==25 && service.type==15,"Tap selected tool to adjust");
            tap("Marker");
            tap("Medium");
            tap("Light");
        });
        frame();
        ui(() -> {
            int[] now = new int[2];
            button("Erase stroke").getLocationOnScreen(now);
            check(Arrays.equals(erase,now) && bounds.equals(ink.pageBounds()),
                    "Marker controls moved the eraser or writing area "+Arrays.toString(erase)+" to "+Arrays.toString(now));
            check(service.releases==0 && service.type==10 && service.width==300 &&
                    ink.penWidth()==28 && ink.markerShade()==SuperInkView.MarkerShade.LIGHT,
                    "Bar changed firmware area or failed to apply marker. Releases "+service.releases+
                    ", tool "+service.type+", guide "+service.width+", width "+ink.penWidth()+", "+ink.markerShade());
            checkPress("Erase stroke");
            tap("Dark");
            tap("Erase pixels");
            tap("Pen");
            check(!ink.isErasing() && ink.penWidth()==11 && !button("Broad").isSelected(),
                    "Lost exact pressure width after erasing");
            tap("Calligraphy");
            check(ink.penWidth()==25,"Forgot adjusted Calligraphy");
            tap("Marker");
            check(ink.penWidth()==28 && button("Dark").isSelected(),"Forgot marker width or shade");
            tap("Pencil");
            check(ink.penWidth()==3 && ink.document().count()==0,"Tool changes edited history");
            editor.setEnabled(false);
            check(!button("Pen").isEnabled() && !button("Fine").isEnabled(),"Disabled bar");
            editor.setEnabled(true);
            // A new editor must restore exact widths with the same host override.
            InkEditor restored = new InkEditor(activity);
            restored.ink().setPenMode(SuperInkView.PenMode.FIXED);
            restored.ink().setPressureWidthOverride(11,15);
            restored.setPenPreferences(activity.getSharedPreferences(
                    ((ReplyActivity)activity).penSettings,Activity.MODE_PRIVATE));
            check(restored.ink().penWidth()==3,"Missing Pencil preference");
            find(restored,"Pen").performClick();
            check(restored.ink().penWidth()==11 && !find(restored,"Broad").isSelected(),"Missing exact Pen preference");
            find(restored,"Calligraphy").performClick();
            check(restored.ink().penWidth()==25,"Missing Calligraphy preference");
            find(restored,"Marker").performClick();
            check(restored.ink().penWidth()==28 && find(restored,"Dark").isSelected(),"Missing marker preference");
            tap("Pen");
            tap("Medium");
            tap("Pencil");
            tap("Broad");
            ink.setLiveInk(null);
        });
    }

    private void compose() {
        check(activity.hasWindowFocus() && ink.document()!=null,"Activity not ready");
        Button mode = button("Pen");
        check(ink.isFixedWidthPen() && button("Pencil").isSelected() && !mode.isSelected() &&
                !button("Undo").isEnabled() && find(editor,"Clear")==null,"Compact preset");
        compactHeight = ink.getHeight();
        tap("Pen");
        check(button("Pen")==mode && mode.isSelected() && button("Medium").isSelected() &&
                ink.penWidth()==6 && !ink.isFixedWidthPen(),"Independent pressure width");
        tap("Broad");
        check(ink.penWidth()==15 && button("Broad").isSelected(),"Pressure Broad preset");
        tap("Erase stroke");
        check(!mode.isSelected() && ink.isErasing(),"Pen highlighted during erase");
        tap("Pen");
        check(!ink.isErasing() && !ink.isFixedWidthPen() && mode.isSelected(),
                "Returning from erasure changed pressure");
        pen(ACTION_DOWN,150,180);
        pen(ACTION_MOVE,500,180);
        pen(ACTION_UP,500,180);
        tap("All tools");
        check(button("Pen").isSelected() && !button("Pencil").isSelected() &&
                button("Clear").isEnabled(),"Toolbar rebuild");
        tap("Pencil");
        check(button("Pencil").isSelected() && ink.isFixedWidthPen() && ink.penWidth()==11,
                "Full toolbar lost Pencil width");
        tap("Pen");
        original = ink.document().snapshot().toByteArray();
        preview = ink.snapshot(20);
        tap("Expand");
    }

    private void expanded() {
        check(ink.getHeight()>compactHeight && Arrays.equals(original,ink.document().snapshot().toByteArray())
                && preview.sameAs(ink.snapshot(20)),"Expand resampled or dropped data");
        pen(ACTION_DOWN,150,compactHeight+30);
        pen(ACTION_UP,150,compactHeight+30);
        check(ink.document().count()==2,"New writing space is inactive");
        tap("Preview reply");
    }

    private void collapsed() {
        check(ink.getHeight()==compactHeight && image.isShown(),"Missing thumbnail");
        Bitmap attachment = ((BitmapDrawable)image.getDrawable()).getBitmap();
        check(attachment.sameAs(ink.snapshot(20)) && attachment.getHeight()>preview.getHeight(),
                "Preview omitted offscreen ink");
        tap("Fit page");
        check(ink.scaleMode()==SuperInkView.ScaleMode.FIT && ink.pageBounds().height()<=ink.getHeight()
                && image.isShown(),"Fit changed the preview");
        tap("Fit width");
        tap("Undo");
        check(!image.isShown() && preview.sameAs(ink.snapshot(20)) && button("Redo").isEnabled(),
                "Stale thumbnail or no undo");
        tap("Redo");
        tap("Refresh ink");
        check(attachment.sameAs(ink.snapshot(20)),"Unstable redraw");
        tap("Clear");
        check(ink.snapshot(0)==null,"Clear");
        tap("Undo");
        check(attachment.sameAs(ink.snapshot(20)),"Clear undo");

        ink.setOnChange(() -> ++edits);
        ink.setPenMode(SuperInkView.PenMode.FIXED);
        check(button("Pencil").isSelected() && !button("Pen").isSelected(),
                "Programmatic pen change did not update icons");
        ink.setEraserMode(SuperInkView.EraserMode.PIXEL);
        ink.setEraser(true);
        check(button("Erase pixels").isSelected(),"Programmatic tool changes");
        tap("Erase pixels");
        check(!ink.isErasing() && button("Pencil").isSelected(),"Return from eraser");
        editor.setTools(REDO,UNDO,FIXED,WIDTH);
        ink.setPenWidth(11);
        editor.setPenWidths(2,8);
        tap("Broad");
        check(ink.penWidth()==2,"Host width list");
        tap("2 px");
        check(ink.penWidth()==8,"Cycle custom widths");
        editor.setToolbarPosition(InkEditor.Position.BOTTOM);
        editor.setEnabled(false);
        check(!ink.isEnabled() && !button("Undo").isEnabled(),"Disabled editor");
        editor.setEnabled(true);
        tap("Undo");
        check(edits==1 && button("Redo").isEnabled(),"Application listener lost");
        original = ink.document().snapshot().toByteArray();
        ink.setPadding(20,25,30,35);
        ink.setLiveInk(panel);
    }

    private void placement() {
        Rect area = ink.pageBounds();
        check(area.left==20 && area.top==25 && area.right==ink.getWidth()-30 &&
                area.bottom==ink.getHeight()-35 && ink.getTop()==0,"Padding / bottom toolbar");
        check(button("Redo").getLeft()<button("Undo").getLeft(),"Action order");
        panel.checkArea(ink);
        check(Math.abs(panel.width-8f*area.width()/1800)<.01,"Overlay width");
        pen(ACTION_DOWN,10,40);
        pen(ACTION_UP,10,40);
        pen(ACTION_DOWN,70,80);
        pen(ACTION_MOVE,70,ink.getHeight()+20);
        pen(ACTION_CANCEL,70,80);
        check(edits==1 && ink.document().canRedo(),"Out-of-bounds touch committed early");
        panel.old.set(panel.bounds);
        pen(ACTION_DOWN,100,100);
        editor.setTranslationX(-80);
    }

    private void translated() {
        panel.checkArea(ink);
        check(!panel.old.equals(panel.bounds) && panel.bounds.left==0,"Stale translated area");
        check(edits==1 && Arrays.equals(original,ink.document().snapshot().toByteArray()),
                "Parent movement damaged history");
        editor.setTranslationX(0);
        editor.setToolbarPosition(InkEditor.Position.HIDDEN);
        pen(ACTION_DOWN,80,80);
    }

    private void hidden() {
        check(ink.getHeight()==editor.getHeight() && !find(editor,"Undo").isShown(),
                "Hiding the toolbar left space");
        check(Arrays.equals(original,ink.document().snapshot().toByteArray()),"Resize lost redo");
        panel.checkArea(ink);
        editor.setToolbarPosition(InkEditor.Position.TOP);
        editor.setTools();
        ink.setScaleMode(SuperInkView.ScaleMode.FIT);
    }

    private void fit() {
        panel.checkArea(ink);
        Rect area = ink.pageBounds();
        check(ink.getHeight()==editor.getHeight() && Math.abs(4*area.width()-3*area.height())<8,
                "Empty toolbar or FIT");
        pen(ACTION_DOWN,area.exactCenterX(),area.exactCenterY());
        pen(ACTION_UP,area.exactCenterX(),area.exactCenterY());
        float[] p = ink.document().stroke(1).samples;
        check(edits==2 && Math.abs(p[0]-900)<2 && Math.abs(p[1]-1200)<2,"Coordinate mapping");
        ink.undo();
        check(preview.sameAs(ink.snapshot(20)),"Logical export changed on resize");
        editor.setScaleX(.9f);
    }

    private void transformed() {
        check(!panel.active(),"Transformed view retained physical preview");
        pen(ACTION_DOWN,ink.pageBounds().centerX(),100);
        pen(ACTION_UP,ink.pageBounds().centerX(),100);
        check(edits==4,"Software fallback failed");
        editor.setScaleX(1);
    }

    private void restored() {
        panel.checkArea(ink);
        ink.setDocument(new InkDocument(350,300,30,10));
        editor.setTools(UNDO,REDO);
        check(!button("Undo").isEnabled() && !button("Redo").isEnabled() && edits==4,
                "Toolbar still reflects prior document");
        try {
            editor.setTools(UNDO,UNDO);
            throw new AssertionError("Duplicate button");
        } catch (IllegalArgumentException expected) { button("Undo"); }
        InkDocument sheet = ink.document();
        check(sheet.begin(false,5,50,50,1) && sheet.commit(),"Host edit");
        ink.refresh();
        check(button("Undo").isEnabled() && edits==4,"Host edit lost toolbar state");
        ink.setEraserMode(SuperInkView.EraserMode.STROKE);
        ink.setEraser(true);
        pen(ACTION_DOWN,ink.pageBounds().centerX(),ink.pageBounds().centerY());
        pen(ACTION_UP,ink.pageBounds().centerX(),ink.pageBounds().centerY());
        check(edits==4,"Empty eraser swipe changed draft");
        ink.setEraser(false);
        ink.setLiveInk(null);
        check(!panel.active(),"Panel leaked after removal");
    }

    private void checkPress(String label) {
        Button b = button(label);
        MotionEvent down = penEvent(ACTION_DOWN,b.getWidth()/2f,b.getHeight()/2f);
        MotionEvent cancel = MotionEvent.obtain(down);
        cancel.setAction(ACTION_CANCEL);
        try {
            check(b.dispatchTouchEvent(down) && b.isPressed() && !b.isSelected(),
                    "Delayed press after picker");
            checkIcon(label,false);
            b.dispatchTouchEvent(cancel);
            check(!b.isPressed() && !b.isSelected() && !ink.isErasing(),
                    "Cancelled press switched to erasing");
            checkIcon(label,false);
        } finally {
            down.recycle();
            cancel.recycle();
        }
    }

    private void checkIcon(String label, boolean selected) {
        Button b = button(label);
        check(b.getText().length()==0 && label.equals(b.getContentDescription()) &&
                label.equals(b.getTooltipText()) && b.isSelected()==selected,"Icon label "+label);
        Bitmap frame = Bitmap.createBitmap(b.getWidth(),b.getHeight(),Bitmap.Config.ARGB_8888);
        b.draw(new Canvas(frame));
        int contrast = 0;
        for (int y=0;y<frame.getHeight();y++) for (int x=0;x<frame.getWidth();x++)
            if (frame.getPixel(x,y)==(selected || b.isPressed() ? Color.WHITE : Color.BLACK)) ++contrast;
        check(contrast>30 && contrast<frame.getWidth()*frame.getHeight()/2,"Invisible icon "+label);
        frame.recycle();
    }

    @android.annotation.TargetApi(29)
    private void pick(String label, String... options) {
        for (View root : android.view.inspector.WindowInspector.getGlobalWindowViews()) {
            Button apply = find(root,"Use pen");
            if (apply == null || !apply.isShown()) continue;
            java.util.ArrayList<View> labels = new java.util.ArrayList<>();
            root.findViewsWithText(labels,label+",",View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
            check(!labels.isEmpty() && labels.get(0).performClick(),"No pen row "+label);
            for (String option : options) {
                Button b = find(root,option);
                check(b!=null && b.performClick(),"No picker option "+option);
            }
            apply.performClick();
            return;
        }
        throw new AssertionError("Missing pen picker");
    }

    @android.annotation.TargetApi(29)
    private void pickerChecks() throws Throwable {
        ui(() -> {
            editor.setTools(PEN_MODE,WIDTH,PENS,ERASE_STROKE,ERASE_PIXELS);
            ink.setPenMode(SuperInkView.PenMode.FIXED);
            ink.setPenWidth(6);
        });
        frame();
        ui(() -> {
            checkIcon("Erase stroke",false);
            tap("Erase pixels");
            checkIcon("Erase pixels",true);
            tap("Pens");
        });
        frame();
        ui(() -> pick("Calligraphy","Broad","Increase width"));
        frame();
        ui(() -> {
            check(ink.penMode()==SuperInkView.PenMode.CALLIGRAPHY && ink.penWidth()==25 &&
                    !ink.isErasing() && button("25 px").isShown(),"Custom nib");
            checkPress("Erase stroke");
            checkPress("Erase pixels");
            tap("Erase stroke");
            checkIcon("Erase stroke",true);
            tap("Calligraphy");
            check(!ink.isErasing() && ink.penWidth()==25,"Nib lost after erasure");
            tap("Calligraphy");
            check(ink.penWidth()==6 && button("Pencil").isSelected(),"Round pen restoration");
            tap("Pencil");
            check(ink.penWidth()==25 && button("Calligraphy").isSelected(),"Swap recent pens");
            check(button("Calligraphy").performLongClick(),"Long press picker");
        });
        frame();
        ui(() -> pick("Marker","Medium","Light"));
        frame();
        ui(() -> {
            check(ink.penMode()==SuperInkView.PenMode.MARKER && ink.penWidth()==28,"Marker preset");
            check(ink.markerShade()==SuperInkView.MarkerShade.LIGHT,"Light marker not applied");
            tap("Marker");
            tap("Calligraphy");
            check(ink.markerShade()==SuperInkView.MarkerShade.LIGHT && ink.penWidth()==28,
                    "Quick swap lost marker settings");
            tap("Pens");
        });
        frame();
        ui(() -> pick("Marker","Dark"));
        frame();
        ui(() -> {
            check(ink.markerShade()==SuperInkView.MarkerShade.DARK && ink.penWidth()==28,
                    "Dark marker lost original width");
            tap("Pens");
        });
        frame();
        ui(() -> pick("Pen","Broad","Decrease width","Decrease width","Decrease width","Decrease width"));
        frame();
        ui(() -> check(ink.penWidth()==11 && button("11 px").isShown(),
                "Explicit 11 px confused with overridden Broad"));
    }

    private static final class Panel implements LiveInk {
        final Rect bounds = new Rect(), old = new Rect();
        float width;
        boolean fixed;
        public boolean active() { return !bounds.isEmpty(); }
        public boolean fixedWidth() { return true; }
        public void stop() { bounds.setEmpty(); }
        public void flush() {}
        public boolean startPen(View host,Rect area,float diameter,boolean fixed) {
            this.fixed = fixed;
            return start(host,area,diameter);
        }
        public boolean start(View host,Rect area,float diameter) {
            bounds.set(area);
            width = diameter;
            return true;
        }
        void checkArea(SuperInkView view) {
            int[] xy = new int[2];
            view.getLocationOnScreen(xy);
            Rect r = view.pageBounds();
            r.offset(xy[0],xy[1]);
            Rect clip = new Rect();
            check(view.getGlobalVisibleRect(clip) && r.intersect(clip) && r.equals(bounds),
                    "Preview expected "+r+", got "+bounds);
        }
    }
}
