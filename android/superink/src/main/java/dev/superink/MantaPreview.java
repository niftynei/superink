package dev.superink;

import android.graphics.Rect;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.view.View;
import java.lang.reflect.Method;

/** Experimental and opt-in. No linkage to firmware classes at load time. */
final class MantaPreview implements LiveInk {
    interface ServiceLookup { IBinder find() throws ReflectiveOperationException; }
    private final ServiceLookup services;
    private DrawPathSession session;
    private boolean hadContact;

    MantaPreview() { this(MantaPreview::findService); }
    MantaPreview(ServiceLookup services) { this.services = services; }

    @Override public boolean active() { return session != null && session.active(); }
    // The firmware's technical pen uses a single diameter for the entire stroke.
    @Override public boolean fixedWidth() { return true; }

    @Override public boolean start(View host, Rect screenBounds, float diameter) {
        return startPen(host,screenBounds,diameter,true);
    }

    @Override public boolean startPen(View host, Rect screenBounds, float diameter, boolean fixed) {
        return configure(host,screenBounds,diameter,
                fixed ? DrawPathSession.Tool.TECHNICAL : DrawPathSession.Tool.INK);
    }

    @Override public boolean startPen(View host, Rect bounds, float diameter, SuperInkView.PenMode mode) {
        if (mode == SuperInkView.PenMode.CALLIGRAPHY)
            return configure(host,bounds,diameter,DrawPathSession.Tool.CALLIGRAPHY);
        return LiveInk.super.startPen(host,bounds,diameter,mode);
    }

    @Override public boolean startMarker(View host, Rect bounds, float diameter,
            SuperInkView.MarkerShade shade) {
        // The firmware's gray marker can't blend with our dots. Use a
        // narrow technical pen only to track the nib ahead of the band.
        // Keep this in physical pixels, even in a scaled reply viewport.
        if (diameter < 6 || !PenTools.preferences(host.getContext())
                .getBoolean(PenTools.MARKER_GUIDE,true)) return false;
        return configure(host,bounds,guideWidth(diameter),DrawPathSession.Tool.TECHNICAL);
    }

    static float guideWidth(float diameter) { return Math.min(3f,diameter/4f); }

    @Override public boolean startEraser(View host, Rect screenBounds, float diameter,
            SuperInkView.EraserMode mode) {
        // Both editors sweep a round tip. Firmware type 3 is a rectangular
        // selection, not a way to delete the strokes in SuperInk's history.
        return configure(host,screenBounds,diameter,DrawPathSession.Tool.FREEHAND_ERASER);
    }

    private boolean configure(View host, Rect screenBounds, float diameter, DrawPathSession.Tool tool) {
        try {
            if (!active()) {
                IBinder service = services.find();
                if (service == null) return false;
                session = new DrawPathSession(new Channel(service, host.getContext().getPackageName()));
                hadContact = false;
            }
            return session.start(screenBounds.left,screenBounds.top,screenBounds.width(),
                    screenBounds.height(),tool,diameter);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            stop();
            return false;
        }
    }

    private static IBinder findService() throws ReflectiveOperationException {
        Method lookup = Class.forName("android.os.ServiceManager").getMethod("getService", String.class);
        for (String name : new String[]{"service_myservice","service.myservice"}) {
            Object handle = lookup.invoke(null,name);
            if (handle instanceof IBinder && ((IBinder)handle).isBinderAlive()) return (IBinder)handle;
        }
        return null;
    }

    void contact() { hadContact = true; }

    // The picker just reopened a clean area. Relinquish it synchronously
    // before erasing, but don't ask for an empty full overlay refresh.
    void releaseForEraser() { stop(hadContact); }

    @Override public void flush() { if (session != null) session.flush(); }
    @Override public void stop() { stop(true); }
    private void stop(boolean refresh) {
        if (session != null) session.stop(refresh);
        session = null;
    }

    private static final class Channel implements DrawPathSession.Transport {
        private final IBinder service;
        private final String owner;

        Channel(IBinder service, String owner) {
            this.service = service;
            this.owner = owner;
        }

        @Override public boolean alive() { return service.isBinderAlive(); }

        @Override public boolean send(int action, int... payload) {
            Parcel message = Parcel.obtain(), response = Parcel.obtain();
            try {
                message.writeInterfaceToken("android.demo.IMyService");
                message.writeString(owner);
                for (int field : payload) message.writeInt(field);
                // Native Binder, not an AIDL exception envelope. A negative reply
                // or failed transaction cannot establish a working preview.
                if (!service.transact(action,message,response,0)) return false;
                return response.dataAvail() == 0 ||
                        (response.dataAvail() >= 4 && response.readInt() >= 0);
            } catch (RemoteException | RuntimeException unavailable) {
                return false;
            } finally {
                response.recycle();
                message.recycle();
            }
        }
    }
}
