package dev.superink;

import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import dev.superink.SuperInkView.PenMode;
import dev.superink.SuperInkView.MarkerShade;
import java.util.ArrayList;
import java.util.EnumMap;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
import static dev.superink.SuperInkView.PenMode.*;

/** Isolate all preview drawing and pending selections from the user's document. */
final class PenPicker {
    interface Selection { void apply(PenMode mode, float width, MarkerShade shade); }
    private static final PenMode[] MODES = { FIXED, PRESSURE, MARKER, CALLIGRAPHY };
    private static final int[] HINTS = { R.string.superink_fixed_hint, R.string.superink_pressure_hint,
            R.string.superink_marker_hint, R.string.superink_calligraphy_hint };
    private static final int LIMIT = 3;

    private final Context context;
    private final SuperInkView ink;
    private final Dialog dialog;
    private final Selection selection;
    private final SharedPreferences preferences;
    private final ArrayList<Favorite> favorites = new ArrayList<>();
    private final EnumMap<PenMode,Float> widths = new EnumMap<>(PenMode.class);
    private final LinearLayout[] rows = new LinearLayout[4];
    private final ImageView[] samples = new ImageView[4];
    private final Button[] sizes = new Button[3];
    private final EnumMap<MarkerShade,Button> shades = new EnumMap<>(MarkerShade.class);
    private MarkerShade shade, sampledShade;
    private LinearLayout saved;
    private TextView value;
    private Button minus, plus, star;
    private CheckBox guide;
    private PenMode mode;

    private static final class Favorite {
        final PenMode pen;
        final float width;
        final MarkerShade shade;
        Favorite(PenMode pen, float width, MarkerShade shade) {
            this.pen = pen;
            this.width = width;
            this.shade = shade;
        }
    }

    PenPicker(SuperInkView ink, PenTools pens, PenMode initial, Selection selection) {
        this.ink = ink;
        this.selection = selection;
        context = ink.getContext();
        dialog = new Dialog(context);
        preferences = PenTools.preferences(context);
        for (int i=0; i<LIMIT; ++i) {
            String name = preferences.getString("pen"+i,"");
            float width = preferences.getFloat("width"+i,0);
            // Version 1.1 favorites have no shade and used the original gray.
            String savedShade = preferences.getString("shade"+i,"");
            MarkerShade tone = MarkerShade.GRAY;
            for (MarkerShade candidate : MarkerShade.values())
                if (candidate.name().equals(savedShade)) tone = candidate;
            for (PenMode pen : MODES)
                if (pen.name().equals(name) && width>0 && width<=256)
                    favorites.add(new Favorite(pen,width,tone));
        }
        mode = initial;
        shade = ink.markerShade();
        for (PenMode pen : MODES) widths.put(pen,pens.widthOf(pen));
    }

    void show() {
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setTitle(R.string.superink_pens);
        LinearLayout paper = column();
        paper.setBackground(frame(false,1));
        paper.setPadding(dp(20),dp(16),dp(20),dp(18));
        TextView title = text(R.string.superink_pens,25,true);
        title.setTypeface(Typeface.SERIF,Typeface.BOLD);
        paper.addView(title,block(44));
        for (int i=0; i<MODES.length; ++i) {
            PenMode pen = MODES[i];
            LinearLayout row = row();
            row.setPadding(dp(12),0,dp(8),0);
            LinearLayout labels = column();
            labels.addView(text(PenTools.label(pen),17,true));
            labels.addView(text(HINTS[i],13,false));
            row.addView(labels,new LinearLayout.LayoutParams(dp(124),WRAP_CONTENT));
            samples[i] = new ImageView(context);
            row.addView(samples[i],cell(56));
            row.setOnClickListener(v -> choose(pen,widths.get(pen)));
            row.setContentDescription(context.getString(PenTools.label(pen))+", "+context.getString(HINTS[i]));
            row.setFocusable(true);
            if (pen == MARKER) {
                LinearLayout group = column();
                group.addView(row,block(68));
                group.addView(shadeControls(),block(48));
                if (ink.usesManta()) {
                    guide = new CheckBox(context);
                    guide.setText(R.string.superink_marker_guide);
                    guide.setTextSize(15);
                    guide.setTextColor(Color.BLACK);
                    guide.setButtonTintList(android.content.res.ColorStateList.valueOf(Color.BLACK));
                    guide.setChecked(preferences.getBoolean(PenTools.MARKER_GUIDE,true));
                    guide.setOnClickListener(v -> choose(MARKER,widths.get(MARKER)));
                    LinearLayout.LayoutParams params = block(48);
                    params.setMargins(dp(10),dp(4),dp(8),0);
                    group.addView(guide,params);
                }
                group.setPadding(0,0,0,dp(10));
                paper.addView(group);
                rows[i] = group;
            } else {
                paper.addView(row,block(68));
                rows[i] = row;
            }
        }
        LinearLayout controls = row();
        controls.addView(text(R.string.superink_thickness,17,true),cell(56));
        minus = button("−",v -> choose(mode,Math.max(1,widths.get(mode)-1)));
        minus.setContentDescription(context.getString(R.string.superink_thinner));
        controls.addView(minus,new LinearLayout.LayoutParams(dp(48),dp(48)));
        value = text(0,17,true);
        value.setGravity(Gravity.CENTER);
        value.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        controls.addView(value,new LinearLayout.LayoutParams(dp(92),dp(48)));
        plus = button("+",v -> choose(mode,Math.min(256,widths.get(mode)+1)));
        plus.setContentDescription(context.getString(R.string.superink_thicker));
        controls.addView(plus,new LinearLayout.LayoutParams(dp(48),dp(48)));
        paper.addView(controls,block(70));
        LinearLayout presets = row();
        for (int i=0; i<sizes.length; ++i) {
            int index = i;
            sizes[i] = button(context.getString(PenTools.sizeLabel(i)),
                    v -> choose(mode,ink.widthFor(mode,PenTools.presets(mode)[index])));
            presets.addView(sizes[i],cell(48));
        }
        paper.addView(presets,block(48));
        LinearLayout heading = row();
        heading.addView(text(R.string.superink_favorites,17,true),cell(48));
        star = button("",v -> toggleFavorite());
        heading.addView(star,new LinearLayout.LayoutParams(WRAP_CONTENT,dp(48)));
        paper.addView(heading,block(62));
        saved = row();
        paper.addView(saved,block(54));
        LinearLayout footer = row();
        footer.addView(button(context.getString(android.R.string.cancel),v -> dialog.dismiss()),cell(50));
        Button use = button(context.getString(R.string.superink_apply_pen),v -> {
            if (guide != null && guide.isChecked()!=preferences.getBoolean(PenTools.MARKER_GUIDE,true))
                preferences.edit().putBoolean(PenTools.MARKER_GUIDE,guide.isChecked()).apply();
            selection.apply(mode,widths.get(mode),shade);
            dialog.dismiss();
        });
        highlight(use,true);
        footer.addView(use,cell(50));
        LinearLayout.LayoutParams bottom = block(50);
        bottom.topMargin = dp(18);
        paper.addView(footer,bottom);
        ScrollView scroll = new ScrollView(context);
        scroll.addView(paper);
        dialog.setContentView(scroll);
        update();
        Window window = dialog.getWindow();
        // Fading the entire sheet out and in competes with the next toolbar
        // tap on e-paper. Only the picker needs to change.
        window.setWindowAnimations(0);
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.WHITE));
        int available = context.getResources().getConfiguration().screenWidthDp;
        window.setLayout(dp(Math.min(500,Math.max(280,available-28))),WRAP_CONTENT);
        dialog.show();
    }

    private String shadeLabel(MarkerShade tone) {
        return context.getString(tone == MarkerShade.LIGHT ? R.string.superink_light :
                tone == MarkerShade.DARK ? R.string.superink_dark : R.string.superink_gray);
    }

    // Keep controls visible and stationary when changing pens on e-paper.
    private LinearLayout shadeControls() {
        LinearLayout group = row();
        group.setPadding(dp(12),0,dp(8),0);
        boolean wide = context.getResources().getConfiguration().screenWidthDp >= 500;
        if (wide) group.addView(text(R.string.superink_shade,15,true),
                new LinearLayout.LayoutParams(dp(124),MATCH_PARENT));
        for (MarkerShade tone : MarkerShade.values()) {
            Button b = button(shadeLabel(tone),v -> {
                shade = tone;
                choose(MARKER,widths.get(MARKER));
            });
            b.setAutoSizeTextTypeUniformWithConfiguration(10,15,1,android.util.TypedValue.COMPLEX_UNIT_SP);
            b.setMaxLines(1);
            GradientDrawable swatch = new GradientDrawable();
            int gray = tone == MarkerShade.LIGHT ? 192 : tone == MarkerShade.DARK ? 96 : 128;
            swatch.setColor(Color.rgb(gray,gray,gray));
            swatch.setCornerRadius(dp(2));
            swatch.setBounds(0,0,dp(18),dp(18));
            b.setCompoundDrawablesRelative(swatch,null,null,null);
            b.setCompoundDrawablePadding(dp(4));
            shades.put(tone,b);
            group.addView(b,cell(48));
        }
        return group;
    }

    private void choose(PenMode pen, float width) {
        mode = pen;
        widths.put(mode,width);
        update();
    }

    private int favoriteIndex() {
        for (int i=0; i<favorites.size(); ++i) {
            Favorite f = favorites.get(i);
            if (mode == f.pen && widths.get(mode) == f.width &&
                    (mode != MARKER || shade == f.shade)) return i;
        }
        return -1;
    }

    private void toggleFavorite() {
        int position = favoriteIndex();
        if (position >= 0) favorites.remove(position);
        else if (favorites.size() < LIMIT) favorites.add(new Favorite(mode,widths.get(mode),shade));
        else {
            Toast.makeText(context,R.string.superink_favorite_full,Toast.LENGTH_SHORT).show();
            return;
        }
        SharedPreferences.Editor edit = preferences.edit();
        for (int i=0; i<LIMIT; ++i) {
            edit.remove("shade"+i);
            if (i < favorites.size()) {
                Favorite f = favorites.get(i);
                edit.putString("pen"+i,f.pen.name()).putFloat("width"+i,f.width);
                if (f.pen == MARKER) edit.putString("shade"+i,f.shade.name());
            } else edit.remove("pen"+i).remove("width"+i);
        }
        edit.apply();
        update();
    }

    private void update() {
        float width = widths.get(mode);
        for (int i=0; i<MODES.length; ++i) {
            PenMode pen = MODES[i];
            boolean active = mode == pen;
            rows[i].setSelected(active);
            rows[i].setBackground(frame(false,active ? 2 : 0));
            if (!widths.get(pen).equals(samples[i].getTag()) || (pen == MARKER && shade != sampledShade)) {
                samples[i].setImageBitmap(sample(pen,widths.get(pen),shade));
                if (pen == MARKER) sampledShade = shade;
                samples[i].setTag(widths.get(pen));
            }
        }
        for (MarkerShade tone : shades.keySet()) {
            Button b = shades.get(tone);
            boolean selected = tone == shade;
            highlight(b,selected);
            GradientDrawable swatch = (GradientDrawable)b.getCompoundDrawablesRelative()[0];
            swatch.setStroke(dp(1),selected ? Color.WHITE : Color.BLACK);
        }
        value.setText(PenTools.pixels(context,width));
        minus.setEnabled(width>1);
        plus.setEnabled(width<256);
        minus.setTextColor(minus.isEnabled() ? Color.BLACK : Color.GRAY);
        plus.setTextColor(plus.isEnabled() ? Color.BLACK : Color.GRAY);
        for (int i=0; i<sizes.length; ++i) {
            float size = ink.widthFor(mode,PenTools.presets(mode)[i]);
            highlight(sizes[i],size == width);
            sizes[i].setContentDescription(sizes[i].getText()+", "+PenTools.pixels(context,size));
        }
        int index = favoriteIndex();
        star.setText(index>=0 ? R.string.superink_favorite_remove : R.string.superink_favorite_add);
        saved.removeAllViews();
        if (favorites.isEmpty()) saved.addView(text(R.string.superink_favorite_empty,15,false));
        for (int i=0; i<favorites.size(); ++i) {
            Favorite f = favorites.get(i);
            String details = PenTools.pixels(context,f.width);
            if (f.pen == MARKER)
                details = context.getString(R.string.superink_marker_details,shadeLabel(f.shade),details);
            Button b = button(context.getString(PenTools.label(f.pen))+"\n"+details,v -> {
                if (f.pen == MARKER) shade = f.shade;
                choose(f.pen,f.width);
            });
            b.setMaxLines(2);
            b.setAutoSizeTextTypeUniformWithConfiguration(9,15,1,android.util.TypedValue.COMPLEX_UNIT_SP);
            highlight(b,i==index);
            saved.addView(b,cell(54));
        }
    }

    // Render a pressure ramp and turns through the actual sheet renderer.
    private static Bitmap sample(PenMode mode, float width, MarkerShade shade) {
        // Leave enough room for both caps even at the 256 px sheet limit.
        final int steps=120, extra=Math.max(0,(int)Math.ceil(width)-48);
        final int w=480+extra, h=112+extra;
        InkDocument doc = new InkDocument(w,h,steps+1,1);
        for (int i=0; i<=steps; ++i) {
            float t = (float)i/steps;
            float x = 36 + extra*.5f + 408*t;
            float y = h*.5f - (float)(Math.sin(4*Math.PI*t)*(30-10*t));
            float pressure = (float)Math.sin(Math.PI*t);
            if (i == 0) doc.begin(SuperInkView.penTool(mode,shade),width,x,y,pressure);
            else doc.append(x,y,pressure,i);
        }
        doc.commit();
        int[] pixels = new int[w*h];
        doc.readPixels(0,0,w,h,pixels);
        return Bitmap.createBitmap(pixels,w,h,Bitmap.Config.ARGB_8888);
    }

    private int dp(int n) { return Math.round(n*context.getResources().getDisplayMetrics().density); }
    private LinearLayout row() {
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }
    private LinearLayout column() {
        LinearLayout list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        return list;
    }
    private LinearLayout.LayoutParams block(int height) {
        return new LinearLayout.LayoutParams(MATCH_PARENT,dp(height));
    }
    private LinearLayout.LayoutParams cell(int height) {
        LinearLayout.LayoutParams cell = new LinearLayout.LayoutParams(0,dp(height),1);
        cell.setMargins(dp(2),0,dp(2),0);
        return cell;
    }
    private TextView text(int resource, int sp, boolean bold) {
        TextView label = new TextView(context);
        if (resource != 0) label.setText(resource);
        label.setTextSize(sp);
        label.setTextColor(Color.BLACK);
        if (bold) label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setGravity(Gravity.CENTER_VERTICAL);
        return label;
    }
    private GradientDrawable frame(boolean filled, int border) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(filled ? Color.BLACK : Color.WHITE);
        bg.setCornerRadius(dp(5));
        if (border>0) bg.setStroke(dp(border),Color.BLACK);
        return bg;
    }
    private void highlight(Button button, boolean selected) {
        button.setSelected(selected);
        button.setTextColor(selected ? Color.WHITE : Color.BLACK);
        button.setBackground(frame(selected,1));
    }
    private Button button(String label, View.OnClickListener action) {
        Button b = new Button(context);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextSize(16);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(6),0,dp(6),0);
        b.setStateListAnimator(null);
        b.setOnClickListener(action);
        highlight(b,false);
        return b;
    }
}
