package dev.superink;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.Button;
import java.text.NumberFormat;
import java.util.EnumMap;
import dev.superink.SuperInkView.PenMode;

/** Shared picker and shortcuts for hosts that build their own toolbar.
 * Keep one controller per writing view. All methods run on the UI thread. */
public final class PenTools {
    static final String MARKER_GUIDE = "markerGuide";

    static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("dev.superink.pens",Context.MODE_PRIVATE);
    }

    private static final float[] ROUND = {3,6,11}, MARKER = {18,28,38}, NIB = {6,11,24};
    private final SuperInkView ink;
    private final Context context;
    private float[] cycle;
    private PenMode previous;
    private final EnumMap<PenMode,Float> widths = new EnumMap<>(PenMode.class);
    private SharedPreferences settings;

    public PenTools(SuperInkView ink) {
        this.ink = ink;
        context = ink.getContext();
    }

    void setCycle(float[] widths) { cycle = widths.clone(); }

    static float[] presets(PenMode mode) {
        if (mode == PenMode.MARKER) return MARKER;
        if (mode == PenMode.CALLIGRAPHY) return NIB;
        return ROUND;
    }

    static int label(PenMode mode) {
        switch (mode) {
            case MARKER: return R.string.superink_marker;
            case CALLIGRAPHY: return R.string.superink_calligraphy;
            case PRESSURE: return R.string.superink_pen;
            default: return R.string.superink_pencil;
        }
    }

    static int sizeLabel(int index) {
        return index == 0 ? R.string.superink_fine :
               index == 1 ? R.string.superink_medium : R.string.superink_broad;
    }

    static String pixels(Context context, float width) {
        return context.getString(R.string.superink_width,NumberFormat.getInstance().format(width));
    }

    public String penLabel() { return context.getString(label(ink.resolvedPen())); }

    // Store displayed diameters. In Ink Reply a custom 11 and the 15 px
    // pressure preset both have a nominal diameter of 11.
    float widthOf(PenMode mode) {
        if (mode == ink.resolvedPen()) return ink.penWidth();
        return widths.getOrDefault(mode,ink.widthFor(mode,presets(mode)[mode==PenMode.MARKER ? 2 : 1]));
    }

    void setPreferences(SharedPreferences preferences) {
        settings = preferences;
        if (preferences == null) return;
        widths.clear();
        for (PenMode mode : PenMode.values()) {
            if (mode == PenMode.AUTO) continue;
            float width = preferences.getFloat("diameter."+mode,0);
            if (width > 0 && width <= 256) widths.put(mode,width);
        }
        String shade = preferences.getString("markerShade","");
        for (SuperInkView.MarkerShade tone : SuperInkView.MarkerShade.values())
            if (tone.name().equals(shade)) ink.setMarkerShade(tone);
        Float width = widths.get(ink.resolvedPen());
        if (width != null) configure(ink.penMode(),width,ink.markerShade(),false);
    }

    void choose(PenMode mode) {
        choose(mode,widthOf(mode),ink.markerShade());
    }

    void choose(PenMode mode, float width, SuperInkView.MarkerShade shade) {
        PenMode current = ink.resolvedPen();
        if (current != mode) {
            previous = current;
            widths.put(current,ink.penWidth());
        }
        configure(mode,width,shade,true);
        if (settings != null) {
            SharedPreferences.Editor edit = settings.edit().putFloat("diameter."+mode,width);
            if (mode == PenMode.MARKER) edit.putString("markerShade",shade.name());
            edit.apply();
        }
    }

    private void configure(PenMode mode, float width, SuperInkView.MarkerShade shade, boolean resume) {
        PenMode resolved = mode == PenMode.AUTO ? ink.resolvedPen() : mode;
        float preset = width;
        for (float size : presets(resolved))
            if (ink.widthFor(resolved,size) == width) { preset = size; break; }
        ink.configurePen(mode,preset,ink.widthFor(resolved,preset) != width,resume,shade);
    }

    public String widthLabel() {
        float[] sizes = presets(ink.resolvedPen());
        for (int i=0; i<sizes.length; ++i)
            if (sizes[i] == ink.widthPreset() && !ink.exactWidth())
                return context.getString(sizeLabel(i));
        return pixels(context,ink.penWidth());
    }

    public void cycleWidth() {
        float[] sizes = cycle == null ? presets(ink.resolvedPen()) : cycle;
        int next = 0;
        if (!ink.exactWidth()) for (int i=0; i<sizes.length; ++i)
            if (sizes[i] == ink.widthPreset()) next = (i+1)%sizes.length;
        ink.setPenWidth(sizes[next]);
    }

    /** Resume writing or swap the two most recent pens. The two round pens
     * share their width control. Specialty pens restore their own size. */
    public void switchPen() {
        if (ink.isErasing()) { ink.setEraser(false); return; }
        PenMode current = ink.resolvedPen();
        PenMode next = previous;
        if (next == null || next == current)
            next = current == PenMode.FIXED ? PenMode.PRESSURE : PenMode.FIXED;
        if (presets(next) == ROUND && presets(current) == ROUND)
            choose(next,ink.exactWidth() ? ink.penWidth() : ink.widthFor(next,ink.widthPreset()),ink.markerShade());
        else choose(next);
    }

    /** Open the picker. The callback runs after the user applies a pen. */
    public void showPicker(Runnable onPick) {
        showPicker(ink.resolvedPen(),onPick);
    }

    void showPicker(PenMode initial, Runnable onPick) {
        if (!ink.isEnabled()) return;
        new PenPicker(ink,this,initial,(mode,width,shade) -> {
            choose(mode,width,shade);
            if (onPick != null) onPick.run();
        }).show();
    }

    /** A centered, high-contrast icon with an accessible label and long-press hint.
     * Hosts set selection and the click listener. */
    public static Button eraserButton(Context context, SuperInkView.EraserMode mode) {
        boolean stroke = mode == SuperInkView.EraserMode.STROKE;
        return icon(context,stroke ? R.drawable.superink_erase_stroke : R.drawable.superink_erase_pixels,
                stroke ? R.string.superink_erase_stroke : R.string.superink_erase_pixels);
    }

    static Button icon(Context context, int drawable, int label) {
        Button button = new Button(context);
        button.setForegroundGravity(Gravity.CENTER);
        button.setForeground(context.getDrawable(drawable));
        // Give feedback on contact while preserving click, scroll cancellation
        // and long press semantics. Selection stays inverted after release.
        int[][] states = {{-android.R.attr.state_enabled},{android.R.attr.state_selected},
                {android.R.attr.state_pressed},{}};
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(5*context.getResources().getDisplayMetrics().density);
        background.setColor(new ColorStateList(states,
                new int[]{Color.WHITE,Color.BLACK,Color.BLACK,Color.WHITE}));
        button.setBackground(background);
        button.setForegroundTintList(new ColorStateList(states,
                new int[]{Color.GRAY,Color.WHITE,Color.WHITE,Color.BLACK}));
        String hint = context.getString(label);
        button.setContentDescription(hint);
        button.setTooltipText(hint);
        button.setStateListAnimator(null);
        return button;
    }
}
