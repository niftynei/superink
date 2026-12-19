package dev.superink;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import java.util.EnumMap;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

/**
 * An embeddable writing area with an optional, horizontally scrolling toolbar.
 * Give it a bounded height. Use ink() for documents, tool settings and events.
 * All methods are confined to the Android UI thread.
 */
public final class InkEditor extends LinearLayout {
    public enum Position { TOP, BOTTOM, HIDDEN }
    public enum Action {
        FIXED(R.string.superink_fixed), PRESSURE(R.string.superink_pressure),
        WIDTH(R.string.superink_medium), ERASE_STROKE(R.string.superink_erase_stroke),
        ERASE_PIXELS(R.string.superink_erase_pixels), UNDO(R.string.superink_undo),
        REDO(R.string.superink_redo), CLEAR(R.string.superink_clear),
        REDRAW(R.string.superink_redraw),
        /** Switch recent pens while writing, or return to the pen after erasing. */
        PEN_MODE(R.string.superink_fixed),
        PENS(R.string.superink_pens),
        /** Four direct tools with independent widths, adjustment and marker shades. */
        PEN_BAR(R.string.superink_pens);

        final int label;
        Action(int label) { this.label = label; }
    }

    private final SuperInkView ink;
    private final HorizontalScrollView bar;
    private final LinearLayout row;
    private final EnumMap<Action,Button> buttons = new EnumMap<>(Action.class);
    private Position position = Position.TOP;
    private final PenTools pens;
    private PenBar penBar;

    public InkEditor(Context context) { this(context,null); }

    public InkEditor(Context context, AttributeSet attrs) {
        super(context,attrs);
        setOrientation(VERTICAL);
        bar = new HorizontalScrollView(context) {
            @Override public boolean shouldDelayChildPressedState() {
                return canScrollHorizontally(-1) || canScrollHorizontally(1);
            }
        };
        bar.setBackgroundColor(Color.BLACK);
        bar.setPadding(0,0,0,dp(1));
        bar.setFillViewport(true);
        bar.setHorizontalScrollBarEnabled(false);
        row = new LinearLayout(context);
        row.setBackgroundColor(Color.WHITE);
        row.setGravity(Gravity.CENTER_VERTICAL);
        bar.addView(row,new HorizontalScrollView.LayoutParams(WRAP_CONTENT,WRAP_CONTENT));
        addView(bar,new LayoutParams(MATCH_PARENT,WRAP_CONTENT));
        ink = new SuperInkView(context);
        ink.setContentDescription(context.getString(R.string.superink_paper));
        pens = new PenTools(ink);
        ink.setPenWidth(6);
        ink.setEraserMode(SuperInkView.EraserMode.STROKE);
        ink.setEnabled(isEnabled());
        addView(ink,new LayoutParams(MATCH_PARENT,0,1));
        ink.setEditorStateListener(this::sync);
        setTools(Action.PEN_BAR,Action.ERASE_STROKE,
                Action.ERASE_PIXELS,Action.UNDO,Action.REDO,Action.CLEAR);
    }

    public SuperInkView ink() { return ink; }
    public Position toolbarPosition() { return position; }

    /** Restore and remember individual widths and marker shade in a dedicated
     * preference file. Call after applying custom pressure presets. Null
     * returns to per-editor memory without deleting the saved choices. */
    public void setPenPreferences(SharedPreferences preferences) {
        pens.setPreferences(preferences);
    }

    /** Changes placement without detaching the drawing view or replacing its document. */
    public void setToolbarPosition(Position next) {
        if (next == null) throw new IllegalArgumentException("Missing position");
        if (next == position) return;
        position = next;
        if (next != Position.HIDDEN) {
            removeView(bar);
            bar.setPadding(0,next == Position.BOTTOM ? dp(1) : 0,0,next == Position.TOP ? dp(1) : 0);
            addView(bar,next == Position.TOP ? 0 : 1);
        }
        sync();
    }

    /** Choose and order buttons. An empty list gives the entire area to the page. */
    public void setTools(Action... actions) {
        if (actions == null) throw new IllegalArgumentException("Missing actions");
        java.util.EnumSet<Action> seen = java.util.EnumSet.noneOf(Action.class);
        for (Action a : actions)
            if (a == null || !seen.add(a)) throw new IllegalArgumentException("Invalid action list");
        row.removeAllViews();
        buttons.clear();
        penBar = seen.contains(Action.PEN_BAR) ? new PenBar(ink,pens) : null;
        int inset = penBar==null ? 0 : dp(4);
        row.setPadding(inset,inset,inset,inset);
        int pad = dp(12);
        for (Action a : actions) {
            if (a == Action.PEN_BAR) {
                row.addView(penBar,new LayoutParams(WRAP_CONTENT,dp(54),4));
                continue;
            }
            boolean erase = a == Action.ERASE_STROKE || a == Action.ERASE_PIXELS;
            int icon = penBar==null ? 0 : actionIcon(a);
            if (penBar!=null && (a==Action.UNDO || a==Action.ERASE_STROKE) && row.getChildCount()>0) {
                View divider = new View(getContext());
                divider.setBackgroundColor(0xff999999);
                LayoutParams params = new LayoutParams(dp(1),dp(30));
                params.setMargins(dp(4),0,dp(4),0);
                row.addView(divider,params);
            }
            Button button = erase ? PenTools.eraserButton(getContext(),a == Action.ERASE_STROKE ?
                    SuperInkView.EraserMode.STROKE : SuperInkView.EraserMode.PIXEL) :
                    icon!=0 ? PenTools.icon(getContext(),icon,a.label) : new Button(getContext());
            if (!erase && icon==0) {
                button.setAllCaps(false);
                button.setSingleLine();
                button.setText(a.label);
                button.setTextSize(15);
                button.setTypeface(Typeface.DEFAULT_BOLD);
            }
            button.setStateListAnimator(null);
            button.setMinHeight(dp(48));
            button.setMinWidth(dp(56));
            button.setPadding(pad,dp(8),pad,dp(8));
            if (a == Action.PEN_MODE) {
                // Keep the tap target and its neighbors still when the label changes.
                float widest = 0;
                for (SuperInkView.PenMode pen : SuperInkView.PenMode.values())
                    widest = Math.max(widest,button.getPaint().measureText(
                            getContext().getString(PenTools.label(pen))));
                button.setMinWidth(2*pad+(int)Math.ceil(widest));
                button.setOnLongClickListener(v -> { pens.showPicker(null); return true; });
            }
            button.setOnClickListener(v -> invoke(a));
            row.addView(button,penBar!=null && (erase || icon!=0) ?
                    new LayoutParams(dp(48),dp(54),1) : new LayoutParams(WRAP_CONTENT,WRAP_CONTENT,1));
            buttons.put(a,button);
        }
        bar.scrollTo(0,0);
        sync();
    }

    private static int actionIcon(Action action) {
        switch (action) {
            case UNDO: return R.drawable.superink_undo;
            case REDO: return R.drawable.superink_redo;
            case CLEAR: return R.drawable.superink_clear;
            case REDRAW: return R.drawable.superink_redraw;
            default: return 0;
        }
    }

    /** Diameters in logical sheet pixels, cycled in the supplied order.
     * The current width is preserved until the user taps the width control. */
    public void setPenWidths(float... values) {
        if (values == null || values.length == 0) throw new IllegalArgumentException("Missing widths");
        for (float v : values)
            if (!(v > 0 && v <= 256)) throw new IllegalArgumentException("Invalid width");
        pens.setCycle(values);
    }

    @Override public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        if (ink != null) ink.setEnabled(enabled);
    }

    private int dp(int value) {
        return Math.round(value*getResources().getDisplayMetrics().density);
    }

    private void invoke(Action action) {
        switch (action) {
            case PENS: pens.showPicker(null); break;
            case PEN_MODE: pens.switchPen(); break;
            case FIXED: case PRESSURE:
                ink.setPenMode(action == Action.FIXED ?
                        SuperInkView.PenMode.FIXED : SuperInkView.PenMode.PRESSURE);
                ink.setEraser(false);
                break;
            case WIDTH: pens.cycleWidth(); break;
            case ERASE_STROKE: case ERASE_PIXELS:
                SuperInkView.EraserMode mode = action == Action.ERASE_STROKE ?
                        SuperInkView.EraserMode.STROKE : SuperInkView.EraserMode.PIXEL;
                boolean use = !ink.isErasing() || ink.eraserMode() != mode;
                ink.selectEraser(mode,use);
                break;
            case UNDO: ink.undo(); break;
            case REDO: ink.redo(); break;
            case CLEAR: ink.clear(); break;
            case REDRAW: ink.redraw(); break;
        }
    }

    private void sync() {
        bar.setVisibility(position == Position.HIDDEN || row.getChildCount()==0 ? GONE : VISIBLE);
        if (penBar!=null) penBar.sync();
        InkDocument doc = ink.document();
        boolean undo = doc != null && doc.count() != 0;
        for (Action a : buttons.keySet()) {
            Button b = buttons.get(a);
            boolean selected = false, enabled = ink.isEnabled();
            switch (a) {
                case PEN_MODE:
                    selected = !ink.isErasing();
                    String mode = pens.penLabel();
                    boolean changed = !mode.contentEquals(b.getText());
                    if (changed || b.isSelected()!=selected ||
                            b.getContentDescription()==null) {
                        if (changed) b.setText(mode);
                        b.setContentDescription(getContext().getString(selected ?
                                R.string.superink_pen_change : R.string.superink_pen_resume,mode));
                    }
                    break;
                case FIXED: selected = !ink.isErasing() && ink.resolvedPen() == SuperInkView.PenMode.FIXED; break;
                case PRESSURE: selected = !ink.isErasing() && ink.resolvedPen() == SuperInkView.PenMode.PRESSURE; break;
                case ERASE_STROKE: selected = ink.isErasing() &&
                        ink.eraserMode() == SuperInkView.EraserMode.STROKE; break;
                case ERASE_PIXELS: selected = ink.isErasing() &&
                        ink.eraserMode() == SuperInkView.EraserMode.PIXEL; break;
                case UNDO: case CLEAR: enabled &= undo; break;
                case REDO: enabled &= doc != null && doc.canRedo(); break;
                case WIDTH:
                    String label = pens.widthLabel();
                    if (!label.contentEquals(b.getText()) || b.getContentDescription() == null) {
                        b.setText(label);
                        b.setContentDescription(getContext().getString(
                                R.string.superink_width_description,label));
                    }
                    break;
                default: break;
            }
            if (b.getTag() != null && b.isSelected() == selected && b.isEnabled() == enabled) continue;
            b.setTag(a);
            b.setSelected(selected);
            b.setEnabled(enabled);
            if (a == Action.ERASE_STROKE || a == Action.ERASE_PIXELS ||
                    (penBar!=null && actionIcon(a)!=0)) continue;
            b.setBackgroundColor(selected ? Color.BLACK : Color.WHITE);
            b.setTextColor(!enabled ? 0xff888888 : selected ? Color.WHITE : Color.BLACK);
        }
    }
}
