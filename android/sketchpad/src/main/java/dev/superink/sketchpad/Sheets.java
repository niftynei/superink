package dev.superink.sketchpad;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;
import dev.superink.InkAutosave;
import dev.superink.InkDocument;
import dev.superink.InkStore;
import dev.superink.SuperInkView;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Local draft navigation and user-initiated file transfers. */
final class Sheets {
    private static final int OPEN = 2, SAVE = 3;
    // Keep an old activity's last checkpoint ordered before a new activity's read.
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private final Activity host;
    private final SuperInkView ink;
    private final TextView label;
    private final InkStore store;
    private final SharedPreferences preferences;
    private final Runnable opened;
    private InkAutosave autosave;
    private String name;
    private boolean busy, practice, empty;
    private InkDocument.Snapshot pendingFile;
    private final Runnable settled = this::status;

    Sheets(Activity host, SuperInkView ink, TextView label, String storageName, Runnable opened) {
        this.host = host;
        this.ink = ink;
        this.label = label;
        this.opened = opened;
        store = new InkStore(new File(host.getNoBackupFilesDir(),storageName));
        preferences = host.getSharedPreferences(storageName,Activity.MODE_PRIVATE);
    }

    boolean busy() { return busy; }

    private void lock(boolean value) {
        busy = value;
        ink.setEnabled(!value);
    }

    private void message(String text) {
        Toast.makeText(host,text,Toast.LENGTH_LONG).show();
    }

    private void status() {
        if (practice) { label.setText(R.string.practice_status); return; }
        String suffix = empty ? "New" : "Saved";
        if (autosave.state() == InkAutosave.State.SAVING) suffix = "Saving…";
        if (autosave.state() == InkAutosave.State.FAILED) suffix = "Save failed";
        String text = host.getString(R.string.sheet_status,name,suffix);
        if (!text.contentEquals(label.getText())) label.setText(text);
    }

    void changed() {
        if (autosave == null || practice) return;
        empty = false;
        autosave.changed(ink.document());
    }

    void flush() {
        if (autosave != null) autosave.flush();
    }

    void practice(boolean enabled) {
        if (enabled) flush();
        practice = enabled;
        status();
    }

    private void bind(String key, InkDocument doc, boolean recovered) {
        name = key;
        empty = doc == null;
        if (doc != null) ink.setDocument(doc);
        autosave = new InkAutosave(store,name,IO,state -> {
            // Avoid toggling the e-paper header between every pair of strokes.
            label.removeCallbacks(settled);
            if (state == InkAutosave.State.SAVED) label.postDelayed(settled,500);
            else status();
            if (state == InkAutosave.State.FAILED)
                message("Could not save this sheet. Keep it open and check available space.");
        });
        preferences.edit().putString("current",name).apply();
        opened.run();
        status();
        if (recovered) {
            autosave.changed(doc);
            autosave.flush();
            message("Recovered the previous save of "+name+".");
        }
    }

    private void ui(Runnable action) {
        host.runOnUiThread(() -> {
            if (!host.isDestroyed() && !host.isFinishing()) action.run();
        });
    }

    private <T> void run(Callable<T> read, Consumer<T> success, Runnable failure) {
        IO.execute(() -> {
            try {
                T result = read.call();
                ui(() -> { success.accept(result); lock(false); });
            } catch (Exception error) {
                ui(() -> { lock(false); failure.run(); });
            }
        });
    }

    void restore() {
        lock(true);
        label.setText(R.string.opening);
        String current = preferences.getString("current","My sheet");
        run(() -> store.load(current),saved -> {
            if (saved == null) bind(current,null,false);
            else bind(current,saved.document,saved.recovered);
        },() -> {
            // Reserve a different key. Never autosave blank ink over unreadable files.
            bind("Sheet "+System.currentTimeMillis(),null,false);
            message("Could not open "+current+". Its files are untouched.");
        });
    }

    private <T> void afterSave(Callable<T> work, Consumer<T> success, String error) {
        lock(true);
        autosave.flush(ok -> {
            if (!ok) { lock(false); return; }
            run(work,success,() -> message(error));
        });
    }

    private void list(Consumer<List<String>> show) {
        afterSave(store::names,show,"Could not read the sheet list.");
    }

    void browse() {
        list(names -> {
            if (!names.contains(name)) names.add(0,name);
            String[] titles = names.toArray(new String[0]);
            for (int i=0; i<titles.length; ++i)
                if (titles[i].equals(name)) titles[i] += "   ·   Current";
            AlertDialog.Builder dialog = new AlertDialog.Builder(host).setTitle("Sheets")
                .setItems(titles,(d,i) -> open(names.get(i)))
                .setPositiveButton("Save a copy", (d,i) -> saveCopy())
                .setNeutralButton("Open file", (d,i) -> pick(null));
            if (names.size()>1) dialog.setNegativeButton("Delete…",(d,i) -> delete(names));
            dialog.show();
        });
    }

    private void open(String key) {
        if (key.equals(name)) return;
        afterSave(() -> store.load(key),saved -> {
            if (saved == null) message("Sheet no longer available.");
            else bind(key,saved.document,saved.recovered);
        },"Could not open "+key+". Your current sheet is unchanged.");
    }

    private void delete(List<String> names) {
        names.remove(name);
        new AlertDialog.Builder(host).setTitle("Delete a closed sheet")
            .setItems(names.toArray(new String[0]),(d,i) -> {
                String key = names.get(i);
                new AlertDialog.Builder(host).setTitle("Delete "+key+"?")
                    .setMessage("This removes the sheet, its undo history and the recovery copy.")
                    .setNegativeButton("Cancel",null)
                    .setPositiveButton("Delete",(confirm,which) -> afterSave(() -> {
                        store.delete(key);
                        return key;
                    },deleted -> message("Deleted "+deleted),"Could not delete the sheet.")).show();
            }).setNegativeButton("Cancel",null).show();
    }

    void create(Uri source) {
        list(names -> {
            if (!names.contains(name)) names.add(name);
            int next = names.size()+1;
            while (names.contains(host.getString(R.string.name_suggestion,next))) ++next;
            EditText field = new EditText(host);
            field.setSingleLine();
            field.setText(host.getString(R.string.name_suggestion,next));
            field.selectAll();
            int pad = Math.round(24*host.getResources().getDisplayMetrics().density);
            FrameLayout box = new FrameLayout(host);
            box.setPadding(pad,0,pad,0);
            box.addView(field);
            AlertDialog dialog = new AlertDialog.Builder(host)
                .setTitle(source == null ? "New sheet" : "Import editable sheet")
                .setView(box)
                .setNegativeButton("Cancel",null)
                .setPositiveButton(source == null ? "Create" : "Import",null).show();
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String key = field.getText().toString().trim();
                if (!InkStore.validName(key)) {
                    field.setError("Use 1–56 letters, numbers, spaces, dots, dashes or underscores.");
                    return;
                }
                for (String existing : names) {
                    if (existing.equalsIgnoreCase(key)) {
                        field.setError("Choose a different name.");
                        return;
                    }
                }
                dialog.dismiss();
                int w = ink.getWidth(), h = ink.getHeight();
                afterSave(() -> {
                    InkDocument doc;
                    if (source == null) {
                        doc = new InkDocument(w,h,InkDocument.DEFAULT_POINTS,InkDocument.DEFAULT_OPERATIONS);
                    } else {
                        try (InputStream in = host.getContentResolver().openInputStream(source)) {
                            if (in == null) throw new IOException("Missing data");
                            doc = InkDocument.read(in);
                        }
                    }
                    store.save(key,doc.snapshot());
                    return doc;
                },doc -> bind(key,doc,false),source == null ? "Could not create the sheet."
                        : "Could not import this file. Your current sheet is unchanged.");
            });
        });
    }

    private void saveCopy() {
        new AlertDialog.Builder(host).setTitle("Save an editable copy?")
            .setMessage("The .superink file includes erased ink, cleared pages and undo history. Use Export PNG to share only what is visible.")
            .setNegativeButton("Cancel",null)
            .setPositiveButton("Save a copy",(d,i) -> pick(ink.document().snapshot())).show();
    }

    private void pick(InkDocument.Snapshot file) {
        pendingFile = file;
        Intent picker = new Intent(file == null ? Intent.ACTION_OPEN_DOCUMENT : Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(file == null ? "*/*" : "application/octet-stream");
        if (file != null) picker.putExtra(Intent.EXTRA_TITLE,name+".superink");
        try {
            host.startActivityForResult(picker,file == null ? OPEN : SAVE);
        } catch (ActivityNotFoundException missing) {
            pendingFile = null;
            message("No file picker available. Local sheets still work.");
        }
    }

    boolean result(int request, int result, Intent data) {
        if (request != OPEN && request != SAVE) return false;
        InkDocument.Snapshot file = pendingFile;
        pendingFile = null;
        Uri uri = data == null ? null : data.getData();
        if (result != Activity.RESULT_OK || uri == null) return true;
        if (request == OPEN) create(uri);
        else if (file == null) message("Reopen the sheet and try saving the copy again.");
        else IO.execute(() -> {
            try (OutputStream out = host.getContentResolver().openOutputStream(uri,"wt")) {
                if (out == null) throw new IOException("No output");
                file.writeTo(out);
            } catch (IOException | RuntimeException error) {
                ui(() -> message("Could not save the copy."));
                return;
            }
            ui(() -> message("Editable copy saved."));
        });
        return true;
    }
}
