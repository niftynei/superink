package dev.superink;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.zip.Adler32;

public final class TestStore {
    private static void invalid(byte[] file, int offset, int value) throws Exception {
        byte[] bad = file.clone();
        ByteBuffer b = ByteBuffer.wrap(bad).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(offset,value);
        Adler32 sum = new Adler32();
        sum.update(bad,0,bad.length-4);
        b.putInt(bad.length-4,(int)sum.getValue());
        try {
            InkDocument.read(new ByteArrayInputStream(bad),100,12,65536);
            throw new AssertionError("Invalid field accepted at "+offset);
        } catch (IOException expected) {}
    }

    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("superink-test");
        InkStore store = new InkStore(dir.toFile());
        InkDocument doc = new InkDocument(480,128,100,12);
        String id = "Draft 1";
        assert store.load(id)==null && store.names().isEmpty();
        assert !InkStore.validName("../a") && !InkStore.validName("a/b");
        assert doc.begin(false,11,45,64,.1f) && doc.append(300,64,.9f,36) && doc.commit();
        InkDocument.Snapshot first = doc.snapshot();
        assert doc.begin(InkDocument.Stroke.Tool.STROKE_ERASER,12,150,64,1) && doc.commit();
        assert doc.undo();
        byte[] file = doc.snapshot().toByteArray();
        InkDocument restored = InkDocument.read(new ByteArrayInputStream(file));
        assert restored.count()==1 && restored.canRedo() && restored.width==480;
        assert Arrays.equals(restored.snapshot().toByteArray(),file);
        assert restored.redo() && !restored.bounds(new int[4]);
        assert restored.undo() && restored.bounds(new int[4]);
        invalid(file,8,5);                  // unknown version
        invalid(file,32,5);                 // v1 cannot contain a marker
        invalid(file,32,6);                 // v1 cannot contain calligraphy
        invalid(file,12,Integer.MAX_VALUE); // oversized dimensions
        invalid(file,24,3);                 // cursor past end
        invalid(file,32,12);                // unknown tool
        invalid(file,36,0x7fc00000);        // NaN width
        invalid(file,40,-1);                // sample count
        invalid(file,44,1);                 // self-deletion
        invalid(file,44,0);                 // orphan stroke eraser
        invalid(file,64,0x7f800000);        // infinite x
        invalid(file,72,0x40000000);        // pressure > 1
        InkDocument shades = new InkDocument(120,100,100,12);
        assert shades.begin(InkDocument.Stroke.Tool.MARKER,28,40,40,1) && shades.commit();
        invalid(shades.snapshot().toByteArray(),32,7); // v2 cannot contain a light marker
        invalid(shades.snapshot().toByteArray(),32,8); // v2 cannot contain a dark marker
        assert shades.begin(InkDocument.Stroke.Tool.LIGHT_MARKER,28,20,30,1) && shades.commit();
        assert shades.begin(InkDocument.Stroke.Tool.DARK_MARKER,28,20,80,1) && shades.commit();
        assert shades.undo() && shades.undo();
        byte[] history = shades.snapshot().toByteArray();
        assert history[8]==3;
        invalid(history,8,2);
        invalid(history,32,9);              // v3 cannot contain directional calligraphy
        assert shades.begin(InkDocument.Stroke.Tool.DIRECTIONAL_CALLIGRAPHY,24,30,30,.4f);
        assert shades.append(40,70,.7f,25) && shades.commit();
        byte[] nib = shades.snapshot().toByteArray();
        assert nib[8]==4;
        invalid(nib,8,3);
        invalid(nib,32,10);
        InkDocument replay = InkDocument.read(new ByteArrayInputStream(history),100,12,65536);
        assert replay.redo() && replay.strokeStyle(1).tool==InkDocument.Stroke.Tool.LIGHT_MARKER;
        assert replay.redo() && replay.strokeStyle(2).tool==InkDocument.Stroke.Tool.DARK_MARKER;
        assert replay.strokeStyle(0).tool.isMarker() && replay.strokeStyle(2).tool.isMarker();

        store.save(id,first);
        store.save(id,doc.snapshot());
        Path primary = dir.resolve(id+".superink"), backup = dir.resolve(id+".superink.bak");
        assert Arrays.equals(Files.readAllBytes(primary),file);
        assert Arrays.equals(Files.readAllBytes(backup),first.toByteArray());
        Files.write(primary,new byte[23]);
        store = new InkStore(dir.toFile());
        InkStore.Loaded recovered = store.load(id);
        assert recovered.recovered && !recovered.document.canRedo();
        store.save(id,doc.snapshot());
        assert Arrays.equals(Files.readAllBytes(backup),first.toByteArray());
        // Simulate process death after rotation and before publishing the new file.
        Files.delete(primary);
        Files.write(dir.resolve(id+".superink.tmp"),new byte[16]);
        store = new InkStore(dir.toFile());
        assert store.names().size()==1 && store.load(id).recovered;
        store.save(id,doc.snapshot());
        doc.reset();
        store.save("別紙",doc.snapshot());
        assert store.names().size()==2 && store.load("別紙").document.count()==0;
        assert store.load(id).document.canRedo();
        store.delete("別紙");
        Files.write(primary,new byte[40]);
        Files.write(backup,new byte[20]);
        try {
            store.load(id);
            throw new AssertionError("Two invalid generations opened");
        } catch (IOException expected) {}
        store.delete(id);
        assert store.names().isEmpty() && store.load(id)==null;
        Files.delete(dir);
        System.out.println("SuperInk file and recovery tests passed");
    }
}
