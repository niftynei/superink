package dev.superink.sketchpad;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.io.OutputStream;

import dev.superink.InkDocument;
import dev.superink.InkEditor;
import dev.superink.PenTools;
import dev.superink.SuperInkView;
import dev.superink.SuperInkView.EraserMode;
import dev.superink.SuperInkView.PenMode;

/** Exercises the public AAR interface. No network or storage permissions. */
public final class SketchpadActivity extends Activity {
    private static final int SAVE = 1;
    static final int[] WIDTHS = {3, 6, 11};
    static final String[] NAMES = {"Fine", "Medium", "Broad"};
    private SuperInkView ink;
    private Button preview, input;
    private PenTools pens;
    private boolean stylusOnly = true;
    private boolean earlyDots = true;
    private boolean filterPenLift = true;
    private boolean nativeErasers;
    private boolean clearAfterPause;
    private Bitmap pendingExport;
    private InkStats stats;
    private InkDocument original;
    private Button sheetButton, files;
    private Sheets sheets;
    String storageName = "sheets";

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        InkEditor editor = new InkEditor(this);
        ink = editor.ink();
        ink.setContentDescription("Drawing area");
        stats = new InkStats(ink,this::previewUnavailable);
        ink.setObserver(stats);
        pens = new PenTools(ink);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);
        root.setFitsSystemWindows(true);

        LinearLayout header = row();
        TextView title = new TextView(this);
        title.setText(R.string.app_name);
        if (wide()) {
            Drawable mark = getDrawable(R.drawable.ic_ink);
            mark.setBounds(0,0,dp(34),dp(34));
            title.setCompoundDrawables(mark,null,null,null);
            title.setCompoundDrawablePadding(dp(10));
        }
        title.setTextSize(23);
        title.setSingleLine();
        title.setAutoSizeTextTypeUniformWithConfiguration(14,23,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        title.setTypeface(Typeface.SERIF, Typeface.BOLD);
        title.setTextColor(Color.BLACK);
        title.setGravity(Gravity.CENTER_VERTICAL);
        TextView status = new TextView(this);
        status.setTextColor(Color.BLACK);
        status.setTextSize(13);
        status.setSingleLine();
        status.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        status.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout identity = new LinearLayout(this);
        identity.setOrientation(LinearLayout.VERTICAL);
        identity.addView(title,new LinearLayout.LayoutParams(-1,dp(29)));
        identity.addView(status,new LinearLayout.LayoutParams(-1,dp(19)));
        header.addView(identity,cell(1));
        sheets = new Sheets(this,ink,status,storageName,stats::reset);
        files = button("Sheets",v -> sheets.browse());
        header.addView(files,cell(.52f));
        sheetButton = button(getString(R.string.test_sheet), v -> switchSheets());
        select(sheetButton,false);
        header.addView(sheetButton,cell(0.55f));
        Button save = button("Export PNG", v -> export());
        select(save, true);
        header.addView(save,cell(0.65f));
        root.addView(header);
        divider(root);

        root.addView(editor,new LinearLayout.LayoutParams(-1,0,1));
        divider(root);
        LinearLayout footer = row();
        input = button("Stylus only", v -> {
            stylusOnly = !stylusOnly;
            ink.setStylusOnly(stylusOnly);
            input.setText(stylusOnly ? "Stylus only" : "Pen + touch");
        });
        preview = button(getString(R.string.c_renderer), v -> choosePreview());
        select(preview,false);
        footer.addView(input,cell(1));
        footer.addView(preview,cell(1.25f));
        footer.addView(button("Stats",v -> showStats()),cell(.7f));
        footer.addView(button("New sheet",v -> newSheet()),cell(1));
        root.addView(footer);

        ink.setOnCapacityReached(() -> message("Sheet full. Start a new sheet to keep writing."));
        ink.setOnChange(() -> {
            if (original == null) sheets.changed();
        });
        selectInitialPreview(Build.MANUFACTURER, Build.BRAND);
        editor.setPenPreferences(getSharedPreferences(storageName+".pens",MODE_PRIVATE));
        setContentView(root);
        sheets.restore();
    }

    @Override protected void onPause() {
        sheets.flush();
        super.onPause();
    }

    void selectInitialPreview(String manufacturer, String brand) {
        // The Manta can report "Supernote Nomad" as its model. Let the
        // firmware request determine availability on Supernote hardware.
        if ("Supernote".equalsIgnoreCase(manufacturer) || "Supernote".equalsIgnoreCase(brand))
            useMantaPreview();
        else ink.setEraser(false);
    }

    private void useMantaPreview() {
        ink.setEraser(false);
        stats.reset();
        // Select before first layout. The view waits for visibility, focus
        // and valid bounds. A rejected request resets the footer via the observer.
        preview.setText(R.string.manta_preview);
        select(preview,true);
        ink.setMantaPreview(true);
    }

    private void switchSheets() {
        if (ink.document() == null) return;
        if (original == null) {
            sheets.practice(true);
            files.setEnabled(false);
            tint(files,Color.GRAY);
            original = ink.document();
            ink.setDocument(Calibration.sheet(original.width, original.height));
            ink.setBackground(new PracticePaper(original.width,original.height));
            sheetButton.setText(R.string.my_sheet);
        } else {
            ink.setDocument(original);
            original = null;
            files.setEnabled(true);
            tint(files,Color.BLACK);
            sheets.practice(false);
            ink.setBackgroundColor(Color.WHITE);
            sheetButton.setText(R.string.test_sheet);
            select(sheetButton,false);
        }
        stats.reset();
    }

    private void showStats() {
        if (ink.document() == null) return;
        EraserMode current = ink.eraserOverlay();
        String mode = current == EraserMode.STROKE ? "Manta stroke eraser requested" :
                current == EraserMode.PIXEL ? "Manta pixel eraser requested" :
                ink.overlayActive() && ink.penMode() == PenMode.MARKER ? "Manta marker guide requested" :
                ink.overlayActive() ? "Manta " + pens.penLabel() + " requested" :
                ink.isErasing() && ink.eraserMode()==EraserMode.STROKE ? "Software stroke eraser" :
                ink.isErasing() ? "Software pixel eraser" :
                ink.penMode() == PenMode.MARKER || ink.penMode() == PenMode.CALLIGRAPHY ?
                        "C renderer" : preview.getText().toString();
        String report = "Selected pen   " + pens.penLabel() + " · " + ink.penWidth()
                + (ink.isFixedWidthPen() ? " px fixed" : " px max") + "\n\n"
                + InkStats.penHistory(ink.document())
                + (original == null ? "" : "\nThe test sheet starts with 42 pressure strokes.") + "\n\n"
                + stats.report(mode,ink.document().width,ink.document().height);
        new AlertDialog.Builder(this).setTitle("Drawing stats").setMessage(report)
            .setNegativeButton("Reset stats",(d,w) -> stats.reset())
            .setNeutralButton("Refresh ink",(d,w) -> ink.redraw())
            .setPositiveButton("Done",null).show();
    }

    private void previewUnavailable() {
        preview.setText(R.string.c_renderer);
        select(preview,false);
        stats.reset();
        message(ink.isFixedWidthPen() ? "Manta preview unavailable. Keeping fixed width in software."
                : "Live preview unavailable. Using the C renderer.");
    }

    private void tint(Button button, int color) {
        button.setTextColor(color);
        button.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(color));
    }

    private void choosePreview() {
        String[] modes = {getString(R.string.c_renderer), "Android canvas", getString(R.string.manta_preview)};
        new AlertDialog.Builder(this).setTitle("Live pen preview")
            .setItems(modes,(dialog,which) -> {
                if (which == 2) {
                    CheckBox dots = new CheckBox(this);
                    dots.setText(R.string.early_dots);
                    dots.setChecked(earlyDots);
                    CheckBox filter = new CheckBox(this);
                    filter.setText(R.string.filter_pen_lift);
                    filter.setChecked(filterPenLift);
                    CheckBox idle = new CheckBox(this);
                    idle.setText(R.string.clear_preview);
                    idle.setChecked(clearAfterPause);
                    CheckBox erasers = new CheckBox(this);
                    erasers.setText(R.string.native_erasers);
                    erasers.setChecked(nativeErasers);
                    LinearLayout options = row();
                    options.setOrientation(LinearLayout.VERTICAL);
                    options.addView(dots,new LinearLayout.LayoutParams(-1,dp(48)));
                    options.addView(filter,new LinearLayout.LayoutParams(-1,dp(48)));
                    options.addView(idle,new LinearLayout.LayoutParams(-1,dp(48)));
                    options.addView(erasers,new LinearLayout.LayoutParams(-1,dp(48)));
                    new AlertDialog.Builder(this).setTitle(R.string.manta_preview)
                        .setMessage("Pencil has a fixed width. Pen responds to pressure. Tap a tool twice to fine-tune its width. Hold a tool for favorites and the Marker guide. The crossed stroke erases whole strokes. The block eraser cuts only where it touches.")
                        .setView(options)
                        .setNegativeButton("Cancel",null)
                        .setPositiveButton("Apply",(d,i) -> {
                            earlyDots = dots.isChecked();
                            ink.setEarlyDotPreview(earlyDots);
                            filterPenLift = filter.isChecked();
                            ink.setPenLiftFilter(filterPenLift);
                            clearAfterPause = idle.isChecked();
                            ink.setOverlayIdleClearMillis(clearAfterPause ? 700 : 0);
                            nativeErasers = erasers.isChecked();
                            ink.setNativeEraserPreview(nativeErasers);
                            useMantaPreview();
                        }).show();
                } else {
                    stats.reset();
                    ink.setMantaPreview(false);
                    ink.setAndroidPreview(which == 1);
                    preview.setText(modes[which]);
                    select(preview,false);
                }
            }).show();
    }

    private void newSheet() {
        if (original != null) switchSheets();
        sheets.create(null);
    }

    private void export() {
        pendingExport = ink.snapshot(24);
        if (pendingExport == null) { message("Write something first."); return; }
        Intent save = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("image/png")
                .putExtra(Intent.EXTRA_TITLE, "SuperInk.png");
        try {
            startActivityForResult(save,SAVE);
        } catch (ActivityNotFoundException missing) {
            pendingExport = null;
            message("This device has no document picker.");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request,result,data);
        if (sheets.result(request,result,data)) return;
        if (request != SAVE) return;
        Bitmap snapshot = pendingExport;
        pendingExport = null;
        Uri uri = data == null ? null : data.getData();
        if (result != RESULT_OK || uri == null || snapshot == null) return;
        new Thread(() -> {
            try (OutputStream out = getContentResolver().openOutputStream(uri,"wt")) {
                if (out == null || !snapshot.compress(Bitmap.CompressFormat.PNG,100,out))
                    throw new IOException();
            } catch (IOException | RuntimeException error) {
                runOnUiThread(() -> message("Could not save PNG."));
                return;
            }
            runOnUiThread(() -> message("PNG saved."));
        },"SuperInk export").start();
    }

    private void message(String text) { Toast.makeText(this,text,Toast.LENGTH_LONG).show(); }
    private boolean wide() { return getResources().getConfiguration().screenWidthDp >= 680; }
    private int dp(int value) { return Math.round(value*getResources().getDisplayMetrics().density); }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(wide()?20:8),dp(8),dp(wide()?20:8),dp(8));
        return row;
    }

    private void divider(LinearLayout root) {
        View rule = new View(this);
        rule.setBackgroundColor(Color.BLACK);
        root.addView(rule,new LinearLayout.LayoutParams(-1,dp(1)));
    }

    private LinearLayout.LayoutParams cell(float weight) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0,dp(48),weight);
        params.setMargins(dp(2),0,dp(2),0);
        return params;
    }

    private void setIcon(Button b, int icon) {
        b.setCompoundDrawablesWithIntrinsicBounds(icon,0,0,0);
        b.setCompoundDrawablePadding(dp(4));
        b.setPadding(dp(14),0,dp(14),0);
    }

    private Button button(String label, View.OnClickListener action) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(15);
        b.setAllCaps(false);
        b.setSingleLine();
        b.setAutoSizeTextTypeUniformWithConfiguration(10,16,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        b.setPadding(dp(2),0,dp(2),0);
        if (wide()) {
            int icon = 0;
            switch (label) {
                case "Export PNG": icon = R.drawable.export; break;
                case "Sheets": icon = R.drawable.sheets; break;
                case "Stats": icon = R.drawable.stats; break;
                case "New sheet": icon = R.drawable.sheet; break;
            }
            if (icon != 0) setIcon(b,icon);
        }
        b.setOnClickListener(v -> { if (!sheets.busy()) action.onClick(v); });
        b.setStateListAnimator(null);
        select(b,false);
        return b;
    }

    private void select(Button b, boolean selected) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(5));
        if (b == sheetButton || b == preview)
            bg.setStroke(dp(1),Color.BLACK);
        bg.setColor(selected ? Color.BLACK : Color.WHITE);
        b.setBackground(bg);
        b.setSelected(selected);
        b.setTextColor(selected ? Color.WHITE : Color.BLACK);
        b.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(b.getCurrentTextColor()));
    }
}
