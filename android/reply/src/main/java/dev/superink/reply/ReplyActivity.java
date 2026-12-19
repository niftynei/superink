package dev.superink.reply;

import android.app.Activity;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.Toast;
import dev.superink.InkDocument;
import dev.superink.InkEditor;
import dev.superink.SuperInkView;

import static dev.superink.InkEditor.Action.*;

/** A second host for the AAR. One in-memory draft, no accounts or transport. */
public final class ReplyActivity extends Activity {
    private InkEditor editor;
    private View thread;
    private ImageView attachment;
    private Button tools, expand, input;
    private boolean allTools;
    String penSettings = "reply.pens";

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.reply);
        editor = findViewById(R.id.editor);
        thread = findViewById(R.id.thread);
        attachment = findViewById(R.id.attachment);
        tools = findViewById(R.id.tools);
        expand = findViewById(R.id.expand);
        input = findViewById(R.id.input);
        sizeThread(getResources().getConfiguration());

        SuperInkView ink = editor.ink();
        ink.setBackground(new ColorDrawable(Color.WHITE) {
            @Override public void draw(Canvas canvas) {
                canvas.drawColor(0xffe6e6e6);
                int saved = canvas.save();
                canvas.clipRect(ink.pageBounds());
                super.draw(canvas);
                canvas.restoreToCount(saved);
            }
        });
        ink.setScaleMode(SuperInkView.ScaleMode.FIT_WIDTH);
        ink.setDocument(new InkDocument(1800,2400,InkDocument.DEFAULT_POINTS,InkDocument.DEFAULT_OPERATIONS));
        ink.setPenMode(SuperInkView.PenMode.FIXED);
        // Keep Broad full at ordinary writing pressure without changing the saved pressure curve.
        ink.setPressureWidthOverride(11,15);
        boolean supernote = "Supernote".equalsIgnoreCase(Build.MANUFACTURER)
                || "Supernote".equalsIgnoreCase(Build.BRAND);
        if (supernote) ink.setMantaPreview(true);
        setStylusOnly(supernote);
        ink.setOnChange(() -> {
            // A thumbnail must never look current after another edit.
            attachment.setVisibility(View.GONE);
            attachment.setImageDrawable(null);
        });
        ink.setOnCapacityReached(() -> Toast.makeText(this,R.string.full,Toast.LENGTH_LONG).show());
        editor.setPenPreferences(getSharedPreferences(penSettings,MODE_PRIVATE));
        showTools(false);
        tools.setOnClickListener(v -> showTools(!allTools));
        expand.setOnClickListener(v -> expand(thread.getVisibility() == View.VISIBLE));
        input.setOnClickListener(v -> setStylusOnly(!ink.isStylusOnly()));
        Button fit = findViewById(R.id.fit);
        fit.setOnClickListener(v -> {
            boolean fullPage = ink.scaleMode() == SuperInkView.ScaleMode.FIT_WIDTH;
            ink.setScaleMode(fullPage ? SuperInkView.ScaleMode.FIT : SuperInkView.ScaleMode.FIT_WIDTH);
            ink.getBackground().invalidateSelf();
            fit.setText(fullPage ? R.string.fit_width : R.string.fit_page);
        });
        findViewById(R.id.preview).setOnClickListener(v -> {
            Bitmap image = ink.snapshot(20);
            if (image == null) {
                Toast.makeText(this,R.string.empty,Toast.LENGTH_SHORT).show();
                return;
            }
            attachment.setImageBitmap(image);
            attachment.setVisibility(View.VISIBLE);
            expand(false);
        });
    }

    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        sizeThread(configuration);
    }

    private void sizeThread(Configuration configuration) {
        // Keep room for the attachment when a host window is short.
        int visibility = configuration.screenHeightDp < 820 ? View.GONE : View.VISIBLE;
        findViewById(R.id.heading).setVisibility(visibility);
        findViewById(R.id.rule).setVisibility(visibility);
        findViewById(R.id.sender).setVisibility(visibility);
    }

    private void expand(boolean full) {
        thread.setVisibility(full ? View.GONE : View.VISIBLE);
        expand.setText(full ? R.string.collapse : R.string.expand);
    }

    private void setStylusOnly(boolean stylusOnly) {
        editor.ink().setStylusOnly(stylusOnly);
        input.setText(stylusOnly ? R.string.stylus : R.string.touch);
    }

    private void showTools(boolean all) {
        allTools = all;
        if (all) editor.setTools(PEN_BAR,ERASE_STROKE,ERASE_PIXELS,UNDO,REDO,CLEAR,REDRAW);
        else editor.setTools(PEN_BAR,ERASE_STROKE,ERASE_PIXELS,UNDO,REDO);
        tools.setText(all ? R.string.fewer : R.string.more);
    }
}
