package dev.superink;

import android.os.Handler;
import android.os.Looper;
import java.io.IOException;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/**
 * One draft on the UI thread. Call changed after committed edits and flush
 * on pause. Use the same serial worker for all reads and writes to the store.
 * A snapshot is independent of the live document before it leaves the UI.
 */
public final class InkAutosave {
    public enum State { SAVED, SAVING, FAILED }
    private static final long INTERVAL_MS = 250;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final InkStore store;
    private final Executor worker;
    private final String key;
    private final Consumer<State> listener;
    private InkDocument document;
    private State state = State.SAVED;
    private long revision, submitted;
    private int writes;
    private boolean scheduled;
    private Consumer<Boolean> onFlushed;
    private final Runnable checkpoint = () -> {
        scheduled = false;
        if (writes > 0) schedule();
        else flush();
    };

    public InkAutosave(InkStore store, String key, Executor worker, Consumer<State> listener) {
        if (!InkStore.validName(key)) throw new IllegalArgumentException("Invalid draft key");
        this.store = store;
        this.key = key;
        this.worker = worker;
        this.listener = listener;
    }

    public State state() { return state; }

    /** Group nearby edits. Continuous writing does not postpone saving indefinitely. */
    public void changed(InkDocument document) {
        this.document = document;
        ++revision;
        report(State.SAVING);
        schedule();
    }

    private void schedule() {
        if (!scheduled) scheduled = ui.postDelayed(checkpoint,INTERVAL_MS);
    }

    private void report(State value) {
        if (state == value) return;
        state = value;
        listener.accept(value);
    }

    public void flush() {
        ui.removeCallbacks(checkpoint);
        scheduled = false;
        if (state == State.SAVED || (submitted == revision && writes > 0)) return;
        report(State.SAVING);
        long version = submitted = revision;
        InkDocument.Snapshot snapshot = document.snapshot();
        ++writes;
        worker.execute(() -> {
            try {
                store.save(key,snapshot);
                ui.post(() -> complete(version,true));
            } catch (IOException | RuntimeException error) {
                ui.post(() -> complete(version,false));
            }
        });
    }

    /** Stop sending edits before switching sheets. The callback runs on the UI
     * thread after the most recent revision finishes, including a failed write. */
    public void flush(Consumer<Boolean> callback) {
        if (onFlushed != null) throw new IllegalStateException("Flush already pending");
        if (state == State.SAVED) { callback.accept(true); return; }
        onFlushed = callback;
        flush();
    }

    private void complete(long version, boolean ok) {
        --writes;
        if (version != revision) return;
        if (ok) document = null;
        report(ok ? State.SAVED : State.FAILED);
        Consumer<Boolean> callback = onFlushed;
        onFlushed = null;
        if (callback != null) callback.accept(ok);
    }
}
