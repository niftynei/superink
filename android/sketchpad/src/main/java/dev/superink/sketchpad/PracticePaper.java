package dev.superink.sketchpad;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;

/** A non-exporting underlay aligned with the editable calibration sheet. */
final class PracticePaper extends Drawable {
    private final int width, height;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Typeface heading = Typeface.create("sans-serif-medium",Typeface.NORMAL);

    PracticePaper(int width, int height) {
        this.width = width;
        this.height = height;
    }

    @Override public void draw(Canvas c) {
        int save = c.save();
        float scale = Math.min((float)getBounds().width()/width,(float)getBounds().height()/height);
        c.translate(getBounds().centerX()-width*scale/2,getBounds().centerY()-height*scale/2);
        c.scale(scale,scale);
        float u = Math.min(width*.8f,height*.9f), y = height*.1f;
        paint.setTextSize(u*.0185f);
        label(c, y-.038f*u, "01   Pressure", "Light to firm");
        label(c, y+.187f*u, "02   Loops", "Watch the crossings");
        label(c, y+.431f*u, "03   Eraser and dots", "Check the gaps");
        if (y+.66f*u < height) {
            label(c, y+.59f*u, "04   Try your pen", "Compare your strokes with these widths");
            int sample = 0;
            for (float line=y+.69f*u; line < height*.96f; line+=.092f*u) {
                paint.setColor(0xffb0b0b0);
                paint.setStrokeWidth(Math.max(1,u*.001f));
                c.drawLine(width*.1f,line,width*.9f,line,paint);
                if (sample < SketchpadActivity.WIDTHS.length) {
                    int pixels = SketchpadActivity.WIDTHS[sample];
                    float center = line-.039f*u;
                    paint.setTextAlign(Paint.Align.LEFT);
                    paint.setColor(0xff333333);
                    c.drawText(SketchpadActivity.NAMES[sample],width*.1f,center+.006f*u,paint);
                    paint.setColor(0xff000000);
                    paint.setStrokeWidth(pixels);
                    paint.setStrokeCap(Paint.Cap.ROUND);
                    c.drawLine(width*.18f,center,width*.27f,center,paint);
                    paint.setStrokeCap(Paint.Cap.BUTT);
                    ++sample;
                }
            }
        }
        c.restoreToCount(save);
    }

    private void label(Canvas c, float at, String caption, String hint) {
        paint.setColor(0xff202020);
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setTypeface(heading);
        c.drawText(caption,width*.1f,at,paint);
        paint.setTextAlign(Paint.Align.RIGHT);
        paint.setTypeface(Typeface.DEFAULT);
        paint.setColor(0xff555555);
        c.drawText(hint,width*.9f,at,paint);
    }

    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
