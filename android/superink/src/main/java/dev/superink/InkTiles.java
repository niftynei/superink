package dev.superink;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import java.nio.ByteBuffer;

/** Keep small black-on-transparent textures. A stylus sample normally
 * changes only one tile and never requires a page-sized GPU upload. */
final class InkTiles {
    private static final int TILE = 256;
    private final int columns;
    private final Bitmap[] tiles;
    private final Rect[] previewDamage;
    private boolean previewErase, screenMarkers;
    private final InkDocument page;
    private final int[] dirty = new int[4];
    private final Paint black = new Paint();

    InkTiles(InkDocument page, boolean screenMarkers) {
        this.page = page;
        this.screenMarkers = screenMarkers;
        columns = (page.width + TILE-1) / TILE;
        tiles = new Bitmap[columns * ((page.height + TILE-1) / TILE)];
        previewDamage = new Rect[tiles.length];
        page.takeDirty(dirty);
        if (page.count() != 0) update(0,0,page.width,page.height);
    }

    private static native boolean copy(ByteBuffer buffer, Bitmap out,
            int x, int y, int w, int h, int dstX, int dstY, boolean preview, boolean screenMarkers);

    // Change display style only on adapter changes, never on a pen swap,
    // eraser handoff or temporary loss of window focus.
    void setScreenMarkers(boolean enabled) {
        if (screenMarkers == enabled) return;
        screenMarkers = enabled;
        for (int i=0; i<tiles.length; ++i) {
            Bitmap tile = tiles[i];
            if (tile == null) continue;
            int x = (i%columns)*TILE, y = (i/columns)*TILE;
            if (!copy(page.storage,tile,x,y,tile.getWidth(),tile.getHeight(),0,0,false,enabled))
                throw new IllegalStateException("Cannot change marker display");
        }
    }

    void beginErasePreview() {
        // Include strokes that committed since the most recent display frame.
        refresh();
        previewErase = true;
    }

    void endErasePreview() {
        previewErase = false;
        for (int i=0; i<tiles.length; ++i) {
            Rect area = previewDamage[i];
            if (area == null || area.isEmpty()) continue;
            int left = (i%columns)*TILE, top = (i/columns)*TILE;
            if (!copy(page.storage,tiles[i],area.left,area.top,area.width(),area.height(),
                    area.left-left,area.top-top,false,screenMarkers))
                throw new IllegalStateException("Cannot restore ink tile");
            area.setEmpty();
        }
    }

    void refresh() {
        if (page.takeDirty(dirty)) update(dirty[0],dirty[1],dirty[2],dirty[3]);
    }

    void reset() {
        page.takeDirty(dirty);
        java.util.Arrays.fill(tiles,null);
    }

    private void update(int l, int t, int r, int b) {
        for (int top=t/TILE*TILE; top<b; top+=TILE) {
            for (int left=l/TILE*TILE; left<r; left+=TILE) {
                int slot = (top/TILE)*columns + left/TILE;
                Bitmap tile = tiles[slot];
                if (tile == null) {
                    tile = Bitmap.createBitmap(Math.min(TILE,page.width-left),
                            Math.min(TILE,page.height-top),Bitmap.Config.ALPHA_8);
                    tile.setDensity(Bitmap.DENSITY_NONE);
                    tiles[slot] = tile;
                }
                int x = Math.max(l,left), y = Math.max(t,top);
                int w = Math.min(r,left+TILE)-x, h = Math.min(b,top+TILE)-y;
                if (!copy(page.storage,tile,x,y,w,h,x-left,y-top,previewErase,screenMarkers))
                    throw new IllegalStateException("Cannot update ink tile");
                if (previewErase) {
                    // Reuse the damage record across gestures. Small edits
                    // should not recopy 256 × 256 pixels when the trail clears.
                    if (previewDamage[slot] == null) previewDamage[slot] = new Rect();
                    previewDamage[slot].union(x,y,x+w,y+h);
                }
            }
        }
    }

    void draw(Canvas canvas) {
        for (int i=0; i<tiles.length; ++i) {
            if (tiles[i] != null)
                canvas.drawBitmap(tiles[i], (i%columns)*TILE, (i/columns)*TILE, black);
        }
    }

    Bitmap snapshot(int margin) {
        int[] box = new int[4];
        if (!page.bounds(box)) return null;
        int x = Math.max(0,box[0]-margin), y = Math.max(0,box[1]-margin);
        int w = Math.min(page.width,box[2]+margin)-x;
        int h = Math.min(page.height,box[3]+margin)-y;
        Bitmap result = Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        if (!copy(page.storage,result,x,y,w,h,0,0,false,false))
            throw new IllegalStateException("Cannot copy ink snapshot");
        return result;
    }
}
