package dev.superink;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Binder;
import android.os.Parcel;

/** Emulator-only endpoint for the production Manta adapter. No firmware lookup. */
public final class TestInkService extends Binder {
    public final LiveInk adapter = new MantaPreview(() -> this);
    public int type, width, color, tools, clears, releases;
    public boolean rejectEraser, rejectInk, rejectTechnical;
    private final String owner;

    public TestInkService(String owner) { this.owner = owner; }

    /** Keep emulator checks independent of a previous run or a user's
     * preference. Run on the instrumentation thread before finish(). */
    public static final class DefaultGuide implements AutoCloseable {
        private final SharedPreferences preferences;
        private final Boolean original;

        public DefaultGuide(Context context) {
            preferences = PenTools.preferences(context);
            original = (Boolean)preferences.getAll().get(PenTools.MARKER_GUIDE);
            if (!preferences.edit().remove(PenTools.MARKER_GUIDE).commit())
                throw new AssertionError("Could not reset test guide setting");
        }

        @Override public void close() {
            SharedPreferences.Editor edit = preferences.edit();
            if (original == null) edit.remove(PenTools.MARKER_GUIDE);
            else edit.putBoolean(PenTools.MARKER_GUIDE,original);
            if (!edit.commit()) throw new AssertionError("Could not restore guide setting");
        }
    }

    @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
        data.enforceInterface("android.demo.IMyService");
        if (!owner.equals(data.readString()))
            throw new AssertionError("Unexpected preview owner");
        int result = 19;
        if (code == 2) {
            ++tools;
            type = data.readInt();
            width = data.readInt();
            color = data.readInt();
            if (rejectEraser && type == 1) result = -1;
            if (rejectInk && type == 16) result = -1;
            if (rejectTechnical && type == 10) result = -1;
            if (type == 11) throw new AssertionError("Duplicate firmware marker preview");
        } else if (code == 6) {
            if (data.readInt()!=255 || data.readInt()!=0) throw new AssertionError("Clear payload");
            ++clears;
        } else if (code == 1) {
            if (data.readInt()!=1) throw new AssertionError("Area count");
            data.readInt(); // left
            data.readInt(); // top
            int w = data.readInt(), h = data.readInt(), flag = data.readInt();
            if (w==19999 && h==19999 && flag==0) ++releases;
            else if (flag!=1 && !(w==18888 && h==18888 && flag==0))
                throw new AssertionError("Preview bounds");
        } else throw new AssertionError("Unexpected firmware command "+code);
        if (data.dataAvail()!=0 || flags!=0) throw new AssertionError("Malformed transaction");
        reply.writeInt(result);
        return true;
    }
}
