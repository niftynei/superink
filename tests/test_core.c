#include "superink_internal.h"
#include <assert.h>
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

enum { W = 96, H = 64 };
static ink_point at(float x, float y) { return (ink_point){x,y,1,123}; }

static ink_canvas *new_page(size_t points, size_t commands, bool screen) {
    size_t bytes = screen ? ink_screen_bytes(W,H,points,commands) : ink_bytes(W,H,points,commands);
    void *storage = malloc(bytes);
    ink_canvas *(*init)(void *,size_t,int,int,size_t,size_t) = screen ? ink_screen_init : ink_init;
    assert(storage && !init(storage, bytes-1, W,H,points,commands));
    ink_canvas *c = init(storage,bytes,W,H,points,commands);
    assert(c);
    return c;
}

static ink_canvas *page(size_t points, size_t commands) {
    return new_page(points,commands,false);
}

static void check_drawing(void) {
    ink_canvas *c = page(100, 16);
    ink_rect r;
    assert(ink_take_dirty(c,&r) && r.right == W && r.bottom == H);
    assert(!ink_take_dirty(c,&r) && !ink_bounds(c,&r));
    assert(!ink_commit(c) && !ink_append(c,at(1,2)));
    assert(!ink_begin(c,INK_CLEAR,2,at(1,2)));
    assert(!ink_begin(c,INK_PEN,NAN,at(1,2)));
    assert(!ink_begin(c,INK_PEN,2,at(INFINITY,1)));
    assert(ink_begin(c,INK_PEN,8,at(10,10)));
    assert(!ink_begin(c,INK_PEN,5,at(3,4)));
    assert(!ink_clear(c) && !ink_undo(c) && !ink_redo(c));
    assert(ink_append(c,at(50,10)) && ink_commit(c));
    assert(ink_take_dirty(c,&r) && r.left > 0 && r.right < W && r.bottom < H);
    for (int x=10; x<=50; ++x) assert(ink_pixels(c)[10*W+x] == 0);
    assert(ink_bounds(c,&r) && r.left == 6 && r.top == 6 && r.right == 54 && r.bottom == 14);
    ink_stroke s;
    assert(ink_get_stroke(c,0,&s) && s.count == 2 && s.tool == INK_PEN);
    assert(s.points[1].x == 50 && s.points[0].time_ms == 123);
    assert(!ink_get_stroke(c,1,&s));

    uint8_t original[W*H];
    memcpy(original,ink_pixels(c),sizeof original);
    assert(ink_begin(c,INK_ERASER,14,at(25,10)) && ink_commit(c));
    assert(ink_pixels(c)[10*W+25] == 255);
    assert(ink_undo(c) && !memcmp(original,ink_pixels(c), sizeof original));
    assert(ink_begin(c,INK_PEN,9,at(50,50)));
    ink_cancel(c);
    assert(!memcmp(original,ink_pixels(c), sizeof original));
    assert(ink_redo(c) && ink_pixels(c)[10*W+25] == 255);
    assert(ink_clear(c) && !ink_bounds(c,&r));
    assert(ink_undo(c) && ink_bounds(c,&r) && ink_redo(c) && !ink_bounds(c,&r));
    assert(ink_undo(c) && ink_undo(c));
    assert(ink_begin(c,INK_PEN,2,at(2,2)));
    for (int i=0; i<20; ++i) assert(ink_append(c,at(i,i)));
    assert(ink_commit(c) && !ink_redo(c));
    assert(ink_get_stroke(c,1,&s) && s.count == 21 && s.points[20].x == 19);
    ink_reset(c);
    assert(!ink_count(c) && !ink_undo(c) && !ink_bounds(c,&r));
    free(c);
}

static void check_pressure_and_clipping(void) {
    ink_canvas *c = page(32, 8);
    assert(ink_begin(c,INK_PEN,12,(ink_point){10,20,-1,0}));
    assert(ink_append(c,(ink_point){80,20,2,1}) && ink_commit(c));
    assert(ink_pixels(c)[24*W+10] == 255 && ink_pixels(c)[24*W+80] == 0);
    ink_stroke s;
    assert(ink_get_stroke(c,0,&s) && s.points[0].pressure == 0 && s.points[1].pressure == 1);
    assert(ink_begin(c,INK_PEN,4,at(-10,-10)) && ink_append(c,at(120,120)) && ink_commit(c));
    for (int i=0; i<H; ++i) assert(ink_pixels(c)[i*W+i] == 0);
    ink_rect r;
    assert(ink_bounds(c,&r) && r.left == 0 && r.top == 0 && r.bottom == H);
    ink_reset(c);
    assert(ink_begin(c,INK_PEN,4,at(-50,-30)) && ink_commit(c) && !ink_bounds(c,&r));
    free(c);
}

/* Integrate grayscale coverage at a straight cross-section. This detects
 * changes smaller than one pixel, including accidental diameter quantization. */
static void check_pressure_curve(void) {
    ink_canvas *c = page(4,2);
    for (int fixed=0; fixed<=1; ++fixed) {
        float prior = 0;
        for (int step=0; step<=100; ++step) {
            float p = step/100.0f;
            ink_reset(c);
            assert(ink_begin(c,fixed ? INK_FIXED_PEN : INK_PEN,11,(ink_point){10,32,p,0}));
            assert(ink_append(c,(ink_point){80,32,p,1}) && ink_commit(c));
            const uint8_t *pixels = ink_pixels(c);
            float width = 0;
            for (int y=0; y<H; ++y) width += (255-pixels[y*W+45])/255.0f;
            float expected = fixed ? 11 : 3.3f + 7.7f*p;
            assert(fabsf(width-expected) < 0.01f);
            assert(fixed || width > prior);
            prior = width;
            uint8_t before[W*H];
            memcpy(before,pixels,sizeof before);
            assert(ink_undo(c) && ink_redo(c));
            assert(!memcmp(before,ink_pixels(c),sizeof before));
        }
    }
    free(c);
}

static void check_capacity(void) {
    assert(!ink_bytes(-1, H, 1, 1) && !ink_bytes(1, 1, SIZE_MAX, 1));
    assert(!ink_bytes(1, 1, 1, SIZE_MAX) && !ink_bytes(1, 1, 0, 1));
    ink_canvas *c = page(2,2);
    assert(ink_begin(c,INK_PEN,4,at(2,2)) && ink_commit(c));
    uint8_t expected[W*H];
    memcpy(expected,ink_pixels(c),sizeof expected);
    assert(ink_begin(c,INK_PEN,4,at(12,12)) && !ink_append(c,at(20,20)));
    assert(!memcmp(expected,ink_pixels(c),sizeof expected) && ink_count(c) == 1);
    assert(ink_begin(c,INK_PEN,4,at(5,7)) && !ink_append(c,at(NAN,0)));
    assert(ink_clear(c) && !ink_clear(c) && !ink_begin(c,INK_PEN,4,at(1,2)));
    ink_reset(c);
    assert(ink_begin(c,INK_PEN,4,at(2,1)) && ink_commit(c));
    free(c);
}

/* Pixel deltas must fit inside the reported dirty region, even off-page. */
static void check_replay(void) {
    ink_canvas *c = page(5000,128);
    uint8_t before[W*H];
    ink_rect r;
    ink_take_dirty(c,&r);
    srand(17);
    for (int i=0; i<80; ++i) {
        for (int j=0; j<20; ++j) {
            memcpy(before,ink_pixels(c),sizeof before);
            ink_point p = {rand()%200-50,rand()%120-30,(float)(rand()%101)/100,(uint32_t)j};
            if (j) assert(ink_append(c,p));
            else assert(ink_begin(c, i%3 ? INK_PEN : INK_ERASER, i%15+1, p));
            ink_take_dirty(c,&r);
            for (int k=0; k<W*H; ++k)
                if (before[k] != ink_pixels(c)[k])
                    assert(k%W>=r.left && k%W<r.right && k/W>=r.top && k/W<r.bottom);
        }
        assert(ink_commit(c));
    }
    memcpy(before,ink_pixels(c),sizeof before);
    assert(ink_undo(c) && ink_undo(c) && ink_redo(c) && ink_redo(c));
    assert(!memcmp(before,ink_pixels(c),sizeof before));
    free(c);
}

static void check_blit(void) {
    ink_canvas *c = page(20,5);
    assert(ink_begin(c,INK_PEN,4,at(4,3)) && ink_commit(c));
    ink_rect r = {1,1,9,7};
    uint8_t buf[6*40];
    for (int mode=INK_GRAY8; mode<=INK_RGBA8888; ++mode) {
        memset(buf,42,sizeof buf);
        assert(ink_copy_pixels(c,r,(ink_format)mode,buf,sizeof buf,40));
        for (int y=0; y<6; ++y) {
            for (int x=0; x<8; ++x) {
                int g = ink_pixels(c)[(y+1)*W+x+1];
                if (mode == INK_RGBA8888) {
                    uint8_t *p = buf+40*y+x*4;
                    assert(p[0]==g && p[1]==g && p[2]==g && p[3]==255);
                } else assert(buf[40*y+x] == (mode == INK_GRAY8 ? g : 255-g));
            }
            assert(buf[40*y+39] == 42);
        }
    }
    assert(!ink_copy_pixels(c,r,INK_GRAY8,buf,207,40));
    assert(!ink_copy_pixels(c,r,INK_GRAY8,buf,sizeof buf,SIZE_MAX));
    assert(!ink_copy_pixels(c,r,INK_RGBA8888,buf,sizeof buf,31));
    r.left = -1;
    assert(!ink_copy_pixels(c,r,INK_GRAY8,buf,sizeof buf,40));
    free(c);
}

static void check_local_rollback(void) {
    ink_canvas *c = page(512,128);
    ink_rect dirty;
    uint8_t snapshots[50][W*H];
    for (int i=0; i<50; i++) {
        memcpy(snapshots[i],ink_pixels(c),W*H);
        if (i == 28) { assert(ink_clear(c)); continue; }
        float x = (i*7)%W, y = (i*11)%H;
        assert(ink_begin(c,i%4 ? INK_PEN : INK_ERASER,9,at(x,y)));
        assert(ink_append(c,at(x+18,y+14)) && ink_commit(c));
    }
    ink_take_dirty(c,&dirty);
    for (int i=49; i>=0; --i) {
        assert(ink_undo(c) && ink_take_dirty(c,&dirty));
        if (i != 28) assert(dirty.right-dirty.left < 32 && dirty.bottom-dirty.top < 28);
        assert(!memcmp(snapshots[i],ink_pixels(c),W*H));
    }
    free(c);
}

static void line(ink_canvas *c, ink_tool tool, float w, int x0, int y0, int x1, int y1) {
    assert(ink_begin(c,tool,w,at(x0,y0)) && ink_append(c,at(x1,y1)) && ink_commit(c));
}

static void check_erase_preview(void) {
    ink_canvas *c = page(20,8);
    line(c,INK_PEN,5,8,12,85,12);
    line(c,INK_PEN,5,60,3,60,42);
    enum { stride = W+5 };
    uint8_t tile[H*stride], before[H*stride], faded[H*stride];
    ink_rect r = {0,0,W,H};
    memset(tile,37,sizeof tile);
    assert(ink_copy_pixels(c,r,INK_ALPHA8,tile,sizeof tile,stride));
    memcpy(before,tile,sizeof tile);
    assert(ink_begin(c,INK_STROKE_ERASER,8,at(12,12)));
    assert(ink_copy_pixels(c,r,INK_ALPHA8_ERASE_PREVIEW,tile,sizeof tile,stride));
    assert(tile[12*stride+78] > 0 && tile[12*stride+78] < 255);
    assert(ink_pixels(c)[12*W+78] == 255);  // display feedback only
    assert(tile[12*stride+60] == 255 && tile[9*stride+60] == 255);
    assert(tile[12*stride+W] == 37 && tile[60*stride+5] == 0);
    memcpy(faded,tile,sizeof tile);
    assert(ink_copy_pixels(c,r,INK_ALPHA8_ERASE_PREVIEW,tile,sizeof tile,stride));
    assert(!memcmp(tile,faded,sizeof tile));
    memcpy(tile,before,sizeof tile);
    assert(ink_copy_pixels(c,r,INK_ALPHA8_ERASE_HATCH,tile,sizeof tile,stride));
    for (int x=10; x<84; ++x)
        assert(tile[12*stride+x] == ((x+12)%8 < 3 ? 255 : 255-ink_pixels(c)[12*W+x]));
    assert(tile[12*stride+60] == 255 && tile[13*stride+60] == 255);
    // A subrect copied at an arbitrary offset must agree with the whole sheet.
    memcpy(faded,tile,sizeof tile);
    ink_rect sub = {13,9,83,27};
    int start = 9*stride+13;
    for (int y=9; y<27; ++y)
        memcpy(tile+y*stride+13,before+y*stride+13,70);
    assert(ink_copy_pixels(c,sub,INK_ALPHA8_ERASE_HATCH,tile+start,sizeof tile-start,stride));
    assert(!memcmp(tile,faded,sizeof tile));
    assert(ink_commit(c));
    assert(ink_copy_pixels(c,r,INK_ALPHA8,tile,sizeof tile,stride));
    assert(tile[12*stride+78] == 0 && tile[12*stride+60] == 255);
    assert(ink_undo(c) && ink_copy_pixels(c,r,INK_ALPHA8,tile,sizeof tile,stride));
    assert(!memcmp(tile,before,sizeof tile));
    free(c);
}

static void check_erase_frames(void) {
    ink_canvas *eager = page(200,20), *batched = page(200,20);
    ink_rect r;
    for (int k=0; k<2; ++k) {
        ink_canvas *c = k ? eager : batched;
        for (int i=0; i<10; ++i) line(c,INK_FIXED_PEN,3,7,4+6*i,87,4+6*i);
        line(c,INK_ERASER,8,32,1,32,63);
        line(c,INK_FIXED_PEN,4,60,2,60,61);
        assert(ink_take_dirty(c,&r));
    }
    uint8_t before[W*H], out[W*H];
    memcpy(before,ink_pixels(eager),sizeof before);
    for (int trial=0; trial<4; ++trial) {
        assert(ink_begin(eager,INK_STROKE_ERASER,3,at(32,3)));
        assert(ink_begin(batched,INK_STROKE_ERASER,3,at(32,3)));
        for (int i=1; i<=20; ++i) {
            ink_point p = at(i<=4 ? 32 : 20,3*i);
            assert(ink_append(eager,p) && ink_append(batched,p));
            ink_take_dirty(eager,&r);
            if (i==12 && trial!=0) {
                assert(ink_copy_pixels(batched,(ink_rect){0,0,W,H},INK_GRAY8,out,sizeof out,W));
                assert(!memcmp(out,ink_pixels(eager),sizeof out));
            }
        }
        if (trial==0) {
            ink_cancel(batched);
            ink_cancel(eager);
        } else if (trial==1) {
            assert(ink_take_dirty(batched,&r) && !ink_take_dirty(batched,&r));
            assert(!memcmp(ink_pixels(eager),ink_pixels(batched),sizeof before));
            ink_cancel(batched);
            ink_cancel(eager);
        } else if (trial==2) {
            assert(ink_commit(batched) && ink_commit(eager));
            assert(!memcmp(ink_pixels(eager),ink_pixels(batched),sizeof before));
            assert(ink_undo(batched) && ink_undo(eager));
        } else {
            ink_reset(batched);
            assert(!ink_bounds(batched,&r));
            break;
        }
        assert(!memcmp(before,ink_pixels(batched),sizeof before));
    }
    free(eager);
    free(batched);
}

static void check_whole_strokes(void) {
    ink_canvas *c = page(200,60);
    uint8_t pristine[W*H], erased[W*H];
    ink_rect box;
    ink_stroke op;
    assert(ink_begin(c,INK_FIXED_PEN,6,(ink_point){8,16,.01f,0}));
    assert(ink_append(c,(ink_point){86,16,1,5}) && ink_commit(c));
    assert(ink_pixels(c)[18*W+8] == 0 && ink_pixels(c)[18*W+85] == 0);
    assert(ink_get_stroke(c,0,&op) && op.points[0].pressure == .01f);
    line(c,INK_PEN,4,8,39,86,39);
    line(c,INK_PEN,4,15,4,15,50);
    assert(ink_begin(c,INK_PEN,6,at(75,55)) && ink_commit(c));
    memcpy(pristine,ink_pixels(c),sizeof pristine);
    ink_take_dirty(c,&box);
    assert(ink_begin(c,INK_STROKE_ERASER,4,at(75,1)));
    assert(ink_append(c,at(75,59)));
    assert(ink_pixels(c)[16*W+10] == 255 && ink_pixels(c)[39*W+80] == 255);
    assert(ink_pixels(c)[55*W+75] == 255 && ink_pixels(c)[16*W+15] == 0);
    assert(ink_take_dirty(c,&box) && box.left <= 5 && box.right >= 89 && box.bottom >= 58);
    memcpy(erased,ink_pixels(c),sizeof erased);
    assert(ink_commit(c) && ink_count(c) == 5);
    assert(ink_get_stroke(c,4,&op) && op.tool == INK_STROKE_ERASER && op.count == 2);
    assert(ink_undo(c) && !memcmp(pristine,ink_pixels(c),sizeof pristine));
    assert(ink_begin(c,INK_STROKE_ERASER,5,at(15,16)));
    assert(!ink_append(c,at(INFINITY,32)));
    assert(!memcmp(pristine,ink_pixels(c),sizeof pristine));
    assert(ink_begin(c,INK_STROKE_ERASER,4,at(3,60)) && ink_commit(c));
    assert(ink_count(c) == 4 && ink_redo(c) && !memcmp(erased,ink_pixels(c),sizeof erased));
    assert(ink_begin(c,INK_STROKE_ERASER,3,at(15,22)) && ink_commit(c));
    assert(!ink_bounds(c,&box) && ink_undo(c) && !memcmp(erased,ink_pixels(c),sizeof erased));
    assert(ink_undo(c) && !memcmp(pristine,ink_pixels(c),sizeof pristine));
    // Replace the previous redo branch. Both strokes directly under the tip vanish.
    assert(ink_begin(c,INK_STROKE_ERASER,3,at(15,16)) && ink_commit(c));
    assert(!ink_redo(c) && ink_pixels(c)[35*W+15]==255 && ink_pixels(c)[16*W+85]==255);
    assert(ink_pixels(c)[39*W+56] == 0 && ink_pixels(c)[55*W+75] == 0);
    assert(ink_clear(c));
    line(c,INK_STROKE_ERASER,8,3,6,92,61);
    assert(ink_count(c)==6 && ink_undo(c) && ink_undo(c));
    assert(!memcmp(pristine,ink_pixels(c),sizeof pristine));
    ink_reset(c);
    // A pixel-erased gap stays empty even if a different pen was drawn over it.
    line(c,INK_PEN,5,3,32,92,32);
    line(c,INK_ERASER,18,38,24,38,40);
    line(c,INK_FIXED_PEN,4,38,5,38,56);
    line(c,INK_STROKE_ERASER,4,38,32,38,32);
    assert(ink_pixels(c)[32*W+20]==0 && ink_pixels(c)[32*W+38]==255);
    line(c,INK_STROKE_ERASER,2,40,32,40,32);
    assert(ink_count(c)==4);
    // The pixel cut hides part of the original stroke. Touching a visible
    // end still removes both ends. Undo restores both ends with the gap intact.
    line(c,INK_STROKE_ERASER,2,20,32,20,32);
    assert(!ink_bounds(c,&box));
    assert(ink_undo(c) && ink_pixels(c)[32*W+20]==0 && ink_pixels(c)[32*W+70]==0);
    assert(ink_pixels(c)[32*W+38]==255);
    // A fast diagonal spanning several mask tiles cannot skip a small dot.
    ink_reset(c);
    assert(ink_begin(c,INK_FIXED_PEN,2,at(75,50)) && ink_commit(c));
    line(c,INK_STROKE_ERASER,2,0,0,96,64);
    assert(!ink_bounds(c,&box));
    // The blank-paper shortcut must recognize even a barely visible edge.
    ink_reset(c);
    assert(ink_begin(c,INK_PEN,0.04f,(ink_point){40,20.5f,0.01f,0}) && ink_commit(c));
    uint8_t shade = ink_pixels(c)[20*W+39];
    assert(shade > 245 && shade < 255);
    line(c,INK_STROKE_ERASER,3,40,20,40,20);
    assert(!ink_bounds(c,&box));
    assert(ink_undo(c) && ink_pixels(c)[20*W+39] == shade);
    free(c);
}

/* A deletion may sit in redo while the user tests and cancels another drag.
 * Compare a long mixed sequence against the exact pixels at every cursor. */
static void check_pens(void) {
    ink_canvas *c = page(64,32);
    uint8_t file[2048];
    line(c,INK_FIXED_PEN,4,36,3,36,55);
    assert(ink_encode(c,file,sizeof file) && file[8]==1);
    assert(ink_begin(c,INK_MARKER,18,(ink_point){10,20,.02f,0}));
    assert(ink_append(c,at(85,20)) && ink_commit(c));
    const uint8_t *pixels = ink_pixels(c);
    assert(pixels[20*W+36]==0 && pixels[20*W+12]==128 && pixels[12*W+81]==128);
    line(c,INK_MARKER,18,10,20,85,20);
    assert(pixels[20*W+12]==128);
    line(c,INK_ERASER,12,16,6,16,36);
    line(c,INK_STROKE_ERASER,2,16,10,16,30);
    assert(ink_count(c)==4 && pixels[20*W+16]==255);
    line(c,INK_STROKE_ERASER,2,68,28,69,28);
    assert(ink_count(c)==5 && pixels[20*W+60]==255 && pixels[20*W+36]==0);
    assert(ink_encode(c,file,sizeof file) && file[8]==2);
    ink_reset(c);
    // At a fixed pressure the angled nib makes fine upstrokes and heavy downstrokes.
    line(c,INK_CALLIGRAPHY,20,15,51,81,13);
    int up = 0, down = 0;
    for (int y=0;y<H;y++) if (pixels[y*W+48] < 128) up++;
    ink_reset(c);
    line(c,INK_CALLIGRAPHY,20,15,13,81,51);
    for (int y=0;y<H;y++) if (pixels[y*W+48] < 128) down++;
    assert(up>=4 && down>2*up);
    ink_reset(c);
    assert(ink_begin(c,INK_CALLIGRAPHY,24,(ink_point){48,32,0,0}) && ink_commit(c));
    ink_rect light, firm;
    assert(ink_bounds(c,&light));
    assert(ink_begin(c,INK_CALLIGRAPHY,24,at(48,32)) && ink_commit(c));
    assert(ink_bounds(c,&firm) && firm.right-light.right>=3);
    line(c,INK_STROKE_ERASER,1,56,27,56,27);
    assert(ink_bounds(c,&firm) && !memcmp(&firm,&light,sizeof light));
    assert(ink_undo(c) && ink_bounds(c,&firm) && firm.right>light.right);
    free(c);
}

static float nib_width(ink_canvas *c, int dx, int dy, float pressure) {
    ink_reset(c);
    ink_point a = {48-dx,32-dy,pressure,0}, b = {48+dx,32+dy,pressure,10};
    assert(ink_begin(c,INK_DIRECTIONAL_CALLIGRAPHY,24,a));
    assert(ink_append(c,b) && ink_commit(c));
    const uint8_t *pixels = ink_pixels(c);
    float width = 0;
    for (int i=0; i<(dx ? H : W); ++i)
        width += (255-pixels[dx ? i*W+48 : 32*W+i])/255.f;
    return width;
}

static void check_directional_calligraphy(void) {
    ink_canvas *c = page(64,20);
    float down = nib_width(c,0,24,.3f), up = nib_width(c,0,-24,.3f);
    float right = nib_width(c,32,0,.3f), left = nib_width(c,-32,0,.3f);
    assert(down > 15 && down < 16 && up > 12 && up < 13);
    assert(right > 4.5f && right < 5.5f && left > right);
    assert(nib_width(c,0,24,.1f) < down && nib_width(c,0,24,.6f) > down);
    assert(nib_width(c,0,24,1) == nib_width(c,0,24,.6f));
    ink_reset(c);
    // A disconnected return stroke starts with a dot. The gap cannot
    // supply a direction or join the sections on replay.
    assert(ink_begin(c,INK_DIRECTIONAL_CALLIGRAPHY,24,at(12,10)));
    assert(ink_append(c,at(30,52)) && ink_resume(c,at(85,52)));
    assert(ink_append(c,at(67,10)) && ink_commit(c));
    uint8_t original[W*H], file[1024];
    memcpy(original,ink_pixels(c),sizeof original);
    assert(original[32*W+48]==255 && original[32*W+21]==0 && original[32*W+76]==0);
    assert(ink_undo(c) && ink_count(c)==0 && ink_redo(c));
    assert(!memcmp(original,ink_pixels(c),sizeof original));
    line(c,INK_STROKE_ERASER,2,31,32,31,32);
    assert(ink_pixels(c)[32*W+21]==255 && ink_pixels(c)[32*W+76]==0);
    size_t size = ink_encoded_size(c);
    assert(ink_encode(c,file,sizeof file) && file[8]==4);
    ink_reset(c);
    assert(ink_decode(c,file,size) && ink_undo(c));
    assert(!memcmp(original,ink_pixels(c),sizeof original));
    free(c);
}

static void check_marker_shades(void) {
    ink_canvas *c = page(64,32), *copy = page(64,32);
    const ink_tool pens[] = {INK_LIGHT_MARKER,INK_MARKER,INK_DARK_MARKER};
    const uint8_t gray[] = {192,128,96};
    uint8_t file[2048], rgba[4];
    const uint8_t *pixels = ink_pixels(c);
    line(c,INK_FIXED_PEN,4,50,2,50,62);
    for (int i=0; i<3; ++i) {
        int y = 12+i*20;
        assert(ink_begin(c,pens[i],12,(ink_point){10,y,.01f,0}));
        assert(ink_append(c,at(85,y)) && ink_append(c,at(10,y)) && ink_commit(c));
        assert(pixels[y*W+50]==0 && pixels[y*W+13]==gray[i] && pixels[(y+5)*W+77]==gray[i]);
        assert(ink_copy_pixels(c,(ink_rect){13,y,14,y+1},INK_RGBA8888,rgba,4,4));
        assert(rgba[0]==gray[i] && rgba[1]==gray[i] && rgba[2]==gray[i] && rgba[3]==255);
        line(c,INK_ERASER,14,30,y-7,30,y+7);
        size_t count = ink_count(c);
        line(c,INK_STROKE_ERASER,2,30,y,30,y);
        assert(ink_count(c)==count);
        line(c,INK_STROKE_ERASER,2,70,y,70,y);
        assert(pixels[y*W+13]==255 && pixels[y*W+50]==0);
        assert(ink_undo(c) && pixels[y*W+13]==gray[i] && pixels[y*W+30]==255);
    }
    // Older tools after a new shade must never lower the encoded version.
    line(c,INK_MARKER,6,20,52,20,12);
    assert(pixels[12*W+20]==128 && pixels[52*W+20]==96);
    assert(ink_undo(c));
    assert(ink_encode(c,file,sizeof file) && file[8]==3);
    assert(ink_decode(copy,file,ink_encoded_size(c)));
    assert(!memcmp(pixels,ink_pixels(copy),W*H));
    assert(ink_redo(copy) && ink_redo(c) && !memcmp(pixels,ink_pixels(copy),W*H));
    free(c);
    free(copy);
}

static void check_marker_screen(void) {
    ink_canvas *c = new_page(48,24,true);
    ink_rect full = {0,0,W,H}, part = {17,6,75,58};
    uint8_t display[W*H], original[W*H], tile[W*H];
    ink_tool tones[] = {INK_LIGHT_MARKER,INK_MARKER,INK_DARK_MARKER};
    int coverage[] = {16,32,40};
    for (int i=0; i<3; ++i) {
        int y = 12+i*20;
        line(c,tones[i],16,8,y,88,y);
        assert(ink_copy_marker_screen(c,full,false,original,sizeof original,W));
        int black = 0;
        for (int v=y-4; v<y+4; ++v) for (int x=19; x<27; ++x) {
            uint8_t alpha = original[v*W+x];
            assert(alpha==0 || alpha==255);
            if (alpha==255) ++black;
        }
        assert(black==coverage[i]);
    }
    // Keep the pen edge in every gap and preserve every solid dot.
    line(c,INK_FIXED_PEN,5,50,0,50,64);
    assert(ink_copy_marker_screen(c,full,false,display,sizeof display,W));
    for (int y=0; y<H; ++y) {
        assert(display[y*W+50]==255);
        assert(display[y*W+47]==(original[y*W+47] ? 255 : 128));
        assert(display[y*W+10]==original[y*W+10]);
    }
    assert(ink_undo(c));
    assert(ink_copy_marker_screen(c,full,false,display,sizeof display,W));
    assert(!memcmp(display,original,sizeof display));
    assert(ink_begin(c,INK_ERASER,12,at(40,2)) && ink_append(c,at(40,62)));
    assert(ink_copy_marker_screen(c,full,true,display,sizeof display,W));
    memcpy(tile,display,sizeof tile);
    int offset = part.top*W+part.left;
    assert(ink_copy_marker_screen(c,part,true,tile+offset,sizeof tile-offset,W));
    assert(!memcmp(tile,display,sizeof tile));
    ink_cancel(c);
    assert(ink_copy_marker_screen(c,part,false,tile+offset,sizeof tile-offset,W));
    for (int y=part.top; y<part.bottom; ++y)
        assert(!memcmp(tile+y*W+part.left,original+y*W+part.left,part.right-part.left));
    assert(!ink_copy_marker_screen(c,full,false,tile,sizeof tile-1,W));
    free(c);
}

static void check_marker_overlaps(void) {
    ink_canvas *c = new_page(64,32,true);
    ink_canvas *plain = page(64,32);
    ink_rect full = {0,0,W,H}, dirty;
    const ink_tool pens[] = {INK_LIGHT_MARKER, INK_MARKER, INK_DARK_MARKER,
            INK_FIXED_PEN, INK_PEN, INK_DIRECTIONAL_CALLIGRAPHY};
    uint8_t band[W*H], over[W*H], both[W*H], reversed[W*H];
    for (int i=0; i<3; ++i) for (int j=0; j<6; ++j) {
        ink_reset(c);
        ink_reset(plain);
        line(c,pens[i],20,6,32,90,32);
        assert(ink_copy_marker_screen(c,full,false,band,sizeof band,W));
        assert(ink_take_dirty(c,&dirty));
        // Identical retracing should not wake up the panel.
        assert(ink_begin(c,pens[i],20,at(6,32)) && ink_append(c,at(90,32)));
        assert(!ink_marker_frame(c) && !ink_take_dirty(c,&dirty));
        assert(ink_commit(c) && ink_count(c)==2);
        assert(ink_begin(c,pens[j],5,at(24,2)));
        assert(ink_marker_frame(c)==(j<3));
        assert(ink_append(c,at(76,62)) && ink_marker_frame(c));
        assert(ink_copy_marker_screen(c,full,false,both,sizeof both,W));
        assert(ink_take_dirty(c,&dirty) && !ink_marker_frame(c));
        assert(ink_commit(c));
        line(plain,pens[i],20,6,32,90,32);
        line(plain,pens[j],5,24,2,76,62);
        assert(!memcmp(ink_pixels(c),ink_pixels(plain),W*H));
        assert(ink_undo(c));
        assert(ink_copy_marker_screen(c,full,false,reversed,sizeof reversed,W));
        assert(!memcmp(band,reversed,sizeof band));
        ink_reset(c);
        line(c,pens[j],5,24,2,76,62);
        assert(ink_copy_marker_screen(c,full,false,over,sizeof over,W));
        // Selecting Marker prepares the second plane once, even when
        // changing shades repeatedly on top of existing ink.
        assert(ink_take_dirty(c,&dirty));
        ink_prepare_marker_screen(c);
        ink_prepare_marker_screen(c);
        assert(!ink_take_dirty(c,&dirty));
        assert(ink_copy_marker_screen(c,full,false,reversed,sizeof reversed,W));
        assert(!memcmp(over,reversed,sizeof over));
        line(c,pens[i],20,6,32,90,32);
        assert(ink_copy_marker_screen(c,full,false,reversed,sizeof reversed,W));
        assert(!memcmp(both,reversed,sizeof both));
        for (size_t p=0; p<sizeof both; ++p)
            assert(both[p]==(band[p]>over[p] ? band[p] : over[p]));
    }
    assert(!ink_screen_bytes(W,H,SIZE_MAX,1) && !ink_screen_bytes(-1,H,4,1));
    free(c);
    free(plain);
}

static void check_mixed_history(void) {
    ink_canvas *c = new_page(600,200,true);
    uint8_t (*snapshots)[W*H] = malloc(201 * W*H);
    uint8_t (*screens)[W*H] = malloc(201 * W*H), actual[W*H];
    ink_rect full = {0,0,W,H};
    assert(snapshots && screens);
    memcpy(snapshots[0],ink_pixels(c),W*H);
    assert(ink_copy_marker_screen(c,full,false,screens[0],W*H,W));
    srand(41);
    for (int i = 0; i < 160; ++i) {
        ink_tool tool = i%4 == 0 ? INK_STROKE_ERASER : i%5 == 0 ? INK_ERASER
                      : i%9 == 0 ? INK_DIRECTIONAL_CALLIGRAPHY
                      : i%11 == 0 ? INK_LIGHT_MARKER : i%13 == 0 ? INK_DARK_MARKER
                      : i%3 == 0 ? INK_CALLIGRAPHY : i%7 == 0 ? INK_MARKER
                      : i%2 ? INK_PEN : INK_FIXED_PEN;
        if (i == 70) assert(ink_clear(c));
        else {
            ink_point p = {rand()%112-8,rand()%80-8,(rand()%101)/100.f,0};
            assert(ink_begin(c,tool,2+i%8,p));
            p.x = rand()%112-8;
            p.y = rand()%80-8;
            assert(ink_append(c,p) && ink_commit(c));
        }
        memcpy(snapshots[ink_count(c)],ink_pixels(c),W*H);
        assert(ink_copy_marker_screen(c,full,false,screens[ink_count(c)],W*H,W));
    }
    size_t total = ink_count(c);
    size_t bytes = ink_encoded_size(c);
    uint8_t *file = malloc(bytes);
    assert(file && ink_encode(c,file,bytes));
    ink_canvas *copy = new_page(600,200,true);
    assert(ink_decode(copy,file,bytes));
    assert(ink_copy_marker_screen(copy,full,false,actual,W*H,W));
    assert(!memcmp(screens[total],actual,W*H));
    assert(ink_count(copy) == total && !memcmp(ink_pixels(copy),ink_pixels(c),W*H));
    while (ink_undo(c)) {
        assert(ink_undo(copy) && !memcmp(ink_pixels(copy),ink_pixels(c),W*H));
        assert(!memcmp(snapshots[ink_count(c)],ink_pixels(c),W*H));
        assert(ink_begin(c,INK_STROKE_ERASER,18,at(50,30)));
        ink_cancel(c);
        assert(!memcmp(snapshots[ink_count(c)],ink_pixels(c),W*H));
        assert(ink_copy_marker_screen(c,full,false,actual,W*H,W));
        assert(!memcmp(screens[ink_count(c)],actual,W*H));
    }
    while (ink_redo(c)) {
        assert(!memcmp(snapshots[ink_count(c)],ink_pixels(c),W*H));
        assert(ink_redo(copy) && !memcmp(ink_pixels(copy),ink_pixels(c),W*H));
        assert(ink_copy_marker_screen(copy,full,false,actual,W*H,W));
        assert(!memcmp(screens[ink_count(c)],actual,W*H));
    }
    assert(ink_count(c) == total);
    free(copy);
    free(file);
    free(snapshots);
    free(screens);
    free(c);
}

static void check_disconnected_runs(void) {
    ink_canvas *c = page(64,12);
    ink_canvas *copy = page(64,12);
    uint8_t before[W*H], cut[W*H], file[2048], again[2048];
    ink_rect box;
    assert(!ink_resume(c,at(10,10)));
    assert(ink_begin(c,INK_PEN,6,at(10,40)) && ink_append(c,at(10,0)));
    assert(ink_resume(c,at(45,0)) && ink_append(c,at(45,40)));
    assert(ink_resume(c,at(85,0)) && ink_append(c,at(85,40)));
    assert(ink_count(c)==0 && ink_encoded_size(c)==36);
    assert(ink_commit(c) && ink_count(c)==3);
    memcpy(before,ink_pixels(c),sizeof before);
    assert(before[20*W+85]==0 && before[20*W+45]==0 && before[20*W+10]==0);
    for (int y=0;y<H;++y) assert(before[y*W+25]==255 && before[y*W+60]==255);
    assert(ink_undo(c) && !ink_count(c) && !ink_bounds(c,&box));
    size_t size = ink_encoded_size(c);
    assert(ink_encode(c,file,size));
    assert(ink_begin(c,INK_FIXED_PEN,4,at(12,30)) && ink_resume(c,at(76,30)));
    assert(ink_encode(c,again,size) && !memcmp(file,again,size));
    ink_cancel(c);
    assert(!ink_bounds(c,&box) && ink_redo(c) && !memcmp(before,ink_pixels(c),sizeof before));

    // Both erasers must skip the line between the two islands.
    for (int i=0;i<2;++i) {
        assert(ink_begin(c,i ? INK_STROKE_ERASER : INK_ERASER,8,at(10,20)));
        assert(ink_resume(c,at(85,20)) && ink_commit(c));
        memcpy(cut,ink_pixels(c),sizeof cut);
        assert(cut[20*W+10]==255 && cut[20*W+85]==255 && cut[20*W+45]==0);
        assert(ink_undo(c) && !memcmp(before,ink_pixels(c),sizeof before));
        assert(ink_redo(c) && !memcmp(cut,ink_pixels(c),sizeof cut));
        size = ink_encoded_size(c);
        ink_reset(copy);
        assert(ink_encode(c,file,size) && ink_decode(copy,file,size));
        assert(!memcmp(cut,ink_pixels(copy),sizeof cut));
        assert(ink_undo(c) && ink_undo(c) && !ink_bounds(c,&box));
        assert(ink_redo(c) && !memcmp(before,ink_pixels(c),sizeof before));
    }
    free(c);
    free(copy);

    // Exceeding either limit rolls back every visible piece.
    c=page(8,2);
    assert(ink_begin(c,INK_FIXED_PEN,6,at(10,20)) && ink_resume(c,at(30,20)));
    assert(!ink_resume(c,at(50,20)) && !ink_bounds(c,&box) && !ink_commit(c));
    free(c);
    c=page(2,8);
    assert(ink_begin(c,INK_FIXED_PEN,6,at(10,20)) && ink_resume(c,at(30,20)));
    assert(!ink_append(c,at(50,20)) && !ink_bounds(c,&box) && !ink_commit(c));
    free(c);
}

static void check_files(void) {
    ink_canvas *c = page(100,16), *copy = page(100,16);
    uint8_t file[2048], again[2048];
    ink_file_info info;
    assert(ink_encoded_size(c)==36 && ink_encode(c,file,sizeof file));
    assert(ink_decode(copy,file,36));
    assert(ink_begin(c,INK_FIXED_PEN,7,(ink_point){10,14,.2f,UINT32_MAX}));
    assert(ink_append(c,at(80,14)) && ink_commit(c));
    line(c,INK_PEN,4,50,5,50,54);
    line(c,INK_ERASER,12,50,14,50,14);
    line(c,INK_STROKE_ERASER,4,20,14,30,14);
    assert(ink_clear(c) && ink_undo(c) && ink_undo(c));
    size_t size = ink_encoded_size(c);
    assert(!ink_encode(c,file,size-1) && ink_encode(c,file,size));
    assert(ink_file_header(file,size,&info) && info.width==W && info.height==H &&
           info.points==8 && info.strokes==5 && info.cursor==3);
    assert(ink_begin(c,INK_STROKE_ERASER,5,at(50,30)));
    assert(ink_encode(c,again,sizeof again) && !memcmp(file,again,size));
    ink_cancel(c);
    for (size_t n=0; n<size; ++n) {
        assert(!ink_decode(copy,file,n));
        file[n] ^= 0x80;
        assert(!ink_decode(copy,file,size));
        file[n] ^= 0x80;
    }
    assert(!ink_decode(copy,file,size+1));
    ink_canvas *small = page(7,16);
    assert(!ink_decode(small,file,size));
    free(small);
    assert(ink_decode(copy,file,size) && !ink_decode(copy,file,size));
    assert(ink_count(copy)==3 && ink_can_redo(copy));
    ink_stroke stroke;
    assert(ink_get_stroke(copy,0,&stroke) && stroke.tool==INK_FIXED_PEN &&
           stroke.points[0].time_ms==UINT32_MAX && stroke.points[0].pressure==.2f);
    assert(ink_encode(copy,again,sizeof again) && !memcmp(file,again,size));
    assert(!memcmp(ink_pixels(c),ink_pixels(copy),W*H));
    while (ink_redo(c)) assert(ink_redo(copy) && !memcmp(ink_pixels(c),ink_pixels(copy),W*H));
    while (ink_undo(c)) assert(ink_undo(copy) && !memcmp(ink_pixels(c),ink_pixels(copy),W*H));
    line(copy,INK_FIXED_PEN,5,15,12,55,12);
    assert(!ink_can_redo(copy) && ink_count(copy)==1);
    free(c);
    free(copy);
}

int main(void) {
    check_marker_overlaps();
    check_marker_screen();
    check_directional_calligraphy();
    check_marker_shades();
    check_pens();
    check_disconnected_runs();
    check_files();
    check_erase_preview();
    check_erase_frames();
    check_mixed_history();
    check_whole_strokes();
    check_blit();
    check_local_rollback();
    check_drawing();
    check_pressure_and_clipping();
    check_pressure_curve();
    check_capacity();
    check_replay();
    puts("SuperInk core tests passed");
    return 0;
}
