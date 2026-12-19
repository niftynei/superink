package dev.superink;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import dev.superink.SuperInkView.MarkerShade;
import dev.superink.SuperInkView.PenMode;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;

/** A single row. Adjustments never cover the drawing surface or take window focus. */
@android.annotation.SuppressLint("ViewConstructor") // Built only by InkEditor with its existing controller.
final class PenBar extends LinearLayout {
    private static final PenMode[] MODES = {PenMode.FIXED,PenMode.PRESSURE,PenMode.CALLIGRAPHY,PenMode.MARKER};
    private static final int[] ICONS = {R.drawable.superink_pencil,R.drawable.superink_pen,
            R.drawable.superink_calligraphy,R.drawable.superink_marker};
    private static final int[] SHADE_NAMES = {R.string.superink_light,R.string.superink_gray,R.string.superink_dark};
    private static final int[] GRAYS = {192,128,96};
    private static final int[][] STATES = {{-android.R.attr.state_enabled},{android.R.attr.state_pressed},
            {android.R.attr.state_selected},{}};
    private static final ColorStateList TEXT = new ColorStateList(STATES,
            new int[]{Color.GRAY,Color.WHITE,Color.WHITE,Color.BLACK});
    private static final ColorStateList PAPER = new ColorStateList(STATES,
            new int[]{Color.WHITE,Color.BLACK,Color.BLACK,Color.WHITE});

    private final SuperInkView ink;
    private final PenTools pens;
    private final Button[] tools = new Button[4], sizes = new Button[3], tones = new Button[3];
    private final Button adjust;
    private final View shadeRule;
    private boolean editing;
    private PenMode shown;
    private float diameter;
    private boolean wasEditing;

    PenBar(SuperInkView ink, PenTools pens) {
        super(ink.getContext());
        this.ink = ink;
        this.pens = pens;
        setGravity(Gravity.CENTER_VERTICAL);
        for (int i=0; i<MODES.length; i++) {
            PenMode mode = MODES[i];
            Button b = tools[i] = cell(mode==PenMode.CALLIGRAPHY ? 85 : 60,0);
            b.setText(PenTools.label(mode));
            graphic(b,getContext().getDrawable(ICONS[i]));
            b.setOnClickListener(v -> {
                if (!ink.isErasing() && ink.resolvedPen()==mode) toggleAdjustment();
                else {
                    editing = false;
                    pens.choose(mode);
                }
            });
            b.setOnLongClickListener(v -> {
                pens.showPicker(mode,() -> { editing = false; sync(); });
                return true;
            });
        }
        rule();
        for (int i=0; i<sizes.length; i++) {
            int index = i;
            sizes[i] = cell(i==1 ? 55 : 48,1);
            sizes[i].setOnClickListener(v -> size(index));
        }
        adjust = cell(52,0);
        adjust.setOnClickListener(v -> toggleAdjustment());
        shadeRule = rule();
        for (MarkerShade shade : MarkerShade.values()) {
            int i = shade.ordinal();
            Button b = tones[i] = cell(48,0);
            b.setText(SHADE_NAMES[i]);
            int gray = GRAYS[i];
            GradientDrawable swatch = shape(ColorStateList.valueOf(Color.rgb(gray,gray,gray)),2);
            swatch.setStroke(dp(1),TEXT);
            b.setCompoundDrawables(null,inset(swatch,23,20),null,null);
            b.setOnClickListener(v -> pens.choose(PenMode.MARKER,ink.penWidth(),shade));
        }
        // On a tablet reserve the same row width even with the shades hidden.
        // The three presets use the extra room so the erasers never slide.
        if (getResources().getConfiguration().screenWidthDp>=900) {
            int width = 0;
            for (int i=0; i<getChildCount(); ++i) {
                LayoutParams params = (LayoutParams)getChildAt(i).getLayoutParams();
                width += params.width + params.leftMargin + params.rightMargin;
            }
            setMinimumWidth(width);
        }
    }

    private void toggleAdjustment() {
        editing = !editing;
        sync();
    }

    private void size(int index) {
        PenMode mode = ink.resolvedPen();
        if (editing && index == 1) { toggleAdjustment(); return; }
        float width = editing ? Math.max(1,Math.min(256,ink.penWidth()+index-1))
                : ink.widthFor(mode,PenTools.presets(mode)[index]);
        pens.choose(mode,width,ink.markerShade());
    }

    void sync() {
        PenMode mode = ink.resolvedPen();
        boolean enabled = ink.isEnabled(), writing = !ink.isErasing();
        if (mode != shown || !writing || !enabled) editing = false;
        for (int i=0; i<tools.length; ++i) {
            tools[i].setEnabled(enabled);
            tools[i].setSelected(writing && mode==MODES[i]);
        }
        int visibility = mode==PenMode.MARKER ? VISIBLE : GONE;
        shadeRule.setVisibility(visibility);
        for (int i=0; i<tones.length; ++i) {
            tones[i].setVisibility(visibility);
            tones[i].setSelected(ink.markerShade().ordinal()==i);
            tones[i].setEnabled(enabled);
        }
        float width = ink.penWidth();
        boolean layoutChanged = shown!=mode || wasEditing!=editing;
        if (layoutChanged || diameter!=width) {
            shown = mode;
            wasEditing = editing;
            diameter = width;
            if (layoutChanged) updateSizes();
            // A width tap changes just the number and selected states.
            Button readout = editing ? sizes[1] : adjust;
            readout.setText(PenTools.pixels(getContext(),width));
        }
        adjust.setEnabled(enabled && writing);
        for (int i=0; i<sizes.length; ++i) {
            sizes[i].setSelected(!editing && !ink.exactWidth() &&
                    ink.widthPreset()==PenTools.presets(mode)[i]);
            sizes[i].setEnabled(enabled && (!editing || (i!=0 || width>1) && (i!=2 || width<256)));
        }
    }

    private void updateSizes() {
        Context c = getContext();
        for (int i=0; i<sizes.length; ++i) {
            Button b = sizes[i];
            if (editing) {
                graphic(b,null);
                b.setTextSize(i==1 ? 15 : 25);
                if (i!=1) b.setText(i==0 ? "−" : "+");
                b.setContentDescription(i==1 ? null : c.getString(i==0 ?
                        R.string.superink_thinner : R.string.superink_thicker));
            } else {
                b.setTextSize(12);
                b.setText(PenTools.sizeLabel(i));
                float actual = ink.widthFor(shown,PenTools.presets(shown)[i]);
                b.setContentDescription(b.getText()+", "+PenTools.pixels(c,actual));
                int thickness = shown==PenMode.MARKER ? 6+i*5 : i==0 ? 2 : i==1 ? 4 : 8;
                graphic(b,inset(shape(TEXT,thickness),32,thickness));
            }
        }
        adjust.setContentDescription(c.getString(editing ? R.string.superink_done : R.string.superink_adjust));
        if (editing) adjust.setText(R.string.superink_done);
        graphic(adjust,c.getDrawable(editing ? R.drawable.superink_done : R.drawable.superink_adjust));
    }

    private int dp(int value) { return Math.round(value*getResources().getDisplayMetrics().density); }

    private GradientDrawable shape(ColorStateList colors, int radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(colors);
        bg.setCornerRadius(dp(radius));
        return bg;
    }

    private Drawable inset(Drawable shape, int width, int height) {
        int pad = dp((28-height)/2);
        Drawable d = new InsetDrawable(shape,0,pad,0,pad);
        d.setBounds(0,0,dp(width),dp(28));
        return d;
    }

    private void graphic(Button b, Drawable d) {
        if (d != null && d.getBounds().isEmpty()) d.setBounds(0,0,dp(28),dp(28));
        b.setCompoundDrawables(null,d,null,null);
        b.setCompoundDrawableTintList(TEXT);
        b.setPadding(0,d==null ? 0 : dp(5),0,0);
    }

    private Button cell(int width, float weight) {
        Button b = new Button(getContext());
        b.setAllCaps(false);
        b.setSingleLine();
        b.setTextSize(12);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setGravity(Gravity.CENTER);
        b.setIncludeFontPadding(false);
        b.setStateListAnimator(null);
        b.setBackground(shape(PAPER,5));
        b.setTextColor(TEXT);
        b.setPadding(0,dp(5),0,0);
        b.setMinWidth(0);
        b.setMinHeight(0);
        b.setMinimumWidth(0);
        b.setCompoundDrawablePadding(dp(2));
        addView(b,new LayoutParams(dp(width),MATCH_PARENT,weight));
        return b;
    }

    private View rule() {
        View line = new View(getContext());
        line.setBackgroundColor(0xff999999);
        LayoutParams params = new LayoutParams(dp(1),dp(30));
        params.setMargins(dp(4),0,dp(4),0);
        addView(line,params);
        return line;
    }
}
