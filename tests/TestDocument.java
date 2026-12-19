package dev.superink;

public final class TestDocument {
    public static void main(String[] args) throws java.io.IOException {
        InkDocument page = new InkDocument(256, 32, 100, 40);
        int[] box = new int[4];
        assert page.takeDirty(box) && box[2] == 256 && box[3] == 32;
        assert page.begin(false, 8, 30, 20, 1);
        assert page.append(60, 20, 1, 231);
        assert page.commit();
        assert page.count() == 1 && page.bounds(box) && box[2] == 64;
        InkDocument.Stroke stroke = page.stroke(0);
        assert stroke.samples.length == 8 && stroke.samples[7] == 231;
        assert stroke.tool == InkDocument.Stroke.Tool.PEN && stroke.diameter == 8;
        assert stroke.diameterAtPressure(-1)==2.4f && stroke.diameterAtPressure(2)==8;
        assert Math.abs(stroke.diameterAtPressure(.5f)-5.2f)<.001f;
        int[] pixels = new int[16];
        page.readPixels(20, 20, 16, 1, pixels);
        assert pixels[0] == 0xffffffff && pixels[15] == 0xff000000;
        assert page.clear() && !page.bounds(box);
        assert page.stroke(1).tool == InkDocument.Stroke.Tool.CLEAR;
        assert page.undo() && page.canRedo() && page.bounds(box) && page.redo() && !page.canRedo();
        page.reset();
        assert !page.undo();
        assert page.begin(true, 4, 3, 2, 1);
        page.cancel();
        assert !page.commit();
        assert page.begin(InkDocument.Stroke.Tool.FIXED_PEN,8,30,16,.12f);
        assert page.append(150,16,.9f,32) && page.commit();
        assert page.stroke(0).tool == InkDocument.Stroke.Tool.FIXED_PEN;
        assert page.stroke(0).samples[2] == .12f;
        InkDocument.StrokeStyle fixed = page.strokeStyle(0);
        assert fixed.diameterAtPressure(.01f)==8 && fixed.diameterAtPressure(1)==8;
        assert page.begin(InkDocument.Stroke.Tool.STROKE_ERASER,12,80,4,1);
        assert page.append(80,30,1,16) && page.commit();
        assert page.stroke(1).tool == InkDocument.Stroke.Tool.STROKE_ERASER;
        assert page.strokeStyle(1).diameter == 12 && fixed.diameter == 8;
        assert fixed.tool == InkDocument.Stroke.Tool.FIXED_PEN;
        assert !page.bounds(box) && page.undo() && page.bounds(box);
        try {
            page.strokeStyle(1);
            throw new AssertionError("Undone style still accessible");
        } catch (IndexOutOfBoundsException expected) {}
        assert page.redo() && !page.bounds(box);
        assert page.snapshot().toByteArray()[8]==1;
        assert page.begin(InkDocument.Stroke.Tool.MARKER,22,32,16,.3f) && page.commit();
        assert page.begin(InkDocument.Stroke.Tool.CALLIGRAPHY,20,150,16,.6f) && page.commit();
        assert page.undo();
        byte[] v2 = page.snapshot().toByteArray();
        assert v2[8]==2;
        InkDocument copy = InkDocument.read(new java.io.ByteArrayInputStream(v2),100,40,8192);
        assert copy.strokeStyle(2).tool==InkDocument.Stroke.Tool.MARKER;
        assert copy.strokeStyle(2).diameterAtPressure(0)==22;
        assert copy.redo() && copy.strokeStyle(3).tool==InkDocument.Stroke.Tool.CALLIGRAPHY;
        assert copy.strokeStyle(3).diameterAtPressure(0)==11;
        assert copy.strokeStyle(3).diameterAtPressure(1)==20;
        assert copy.strokeStyle(3).tool.isCalligraphy();
        int[] oldInk = new int[256*32];
        copy.readPixels(0,0,256,32,oldInk);
        assert copy.begin(InkDocument.Stroke.Tool.DIRECTIONAL_CALLIGRAPHY,24,190,3,.1f);
        assert copy.append(208,28,.8f,12) && copy.commit();
        assert copy.strokeStyle(4).diameterAtPressure(.6f)==24;
        assert copy.undo();
        byte[] v4 = copy.snapshot().toByteArray();
        assert v4[8]==4;
        InkDocument mixed = InkDocument.read(new java.io.ByteArrayInputStream(v4),100,40,8192);
        int[] restored = new int[256*32];
        mixed.readPixels(0,0,256,32,restored);
        assert java.util.Arrays.equals(oldInk,restored);
        assert mixed.redo() && mixed.strokeStyle(4).tool.isCalligraphy();
        assert mixed.strokeStyle(4).tool==InkDocument.Stroke.Tool.DIRECTIONAL_CALLIGRAPHY;
        assert mixed.stroke(4).samples[2]==.1f && mixed.stroke(4).samples[6]==.8f;
        assert mixed.strokeStyle(3).tool==InkDocument.Stroke.Tool.CALLIGRAPHY;
        System.out.println("SuperInk JNI tests passed");
    }
}
