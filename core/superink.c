#include "superink_internal.h"
#include <math.h>
#include <string.h>

typedef struct {
    ink_tool tool;
    float width;
    size_t start, count;
    ink_rect bounds;
    size_t erased_by;  /* 1-based history index, including operations in redo */
    bool marked;       /* provisional deletion during an eraser drag */
    bool continuation; /* another visible run of the same live gesture */
} command;

/* The raster is a cache of the current editing state. A stroke eraser may
 * select several strokes between display frames. Render that change once,
 * on the first read or commit. */
typedef struct {
    ink_rect pending_erase;
    /* A highlighted display pixel may have both a marker dot and a
     * partially covered pen edge. Blend them independently of export. */
    uint8_t *screen;
    bool screen_reserved, crossed_marker;
    uint8_t pixels[];
} raster;

struct ink_canvas {
    int width, height;
    raster *image;
    ink_point *points;
    command *history;
    size_t max_points, max_strokes;
    size_t cursor, length;
    command pending;
    size_t *breaks;    /* pending run offsets, separate from the redo branch */
    size_t break_count;
    ink_rect dirty;
};

size_t ink_bytes(int w, int h, size_t points, size_t strokes) {
    if (w < 1 || h < 1 || w > 16384 || h > 16384 || !points || !strokes)
        return 0;
    size_t pixels = (size_t)w * h;
    size_t bytes = sizeof(ink_canvas) + sizeof(raster) + pixels;
    if (points > (SIZE_MAX - bytes) / sizeof(ink_point)) return 0;
    bytes += sizeof(ink_point) * points;
    size_t per_stroke = sizeof(command) + sizeof(size_t);
    if (strokes > (SIZE_MAX - bytes) / per_stroke) return 0;
    return bytes + per_stroke * strokes;
}

static void blank(ink_canvas *c) {
    c->image->pending_erase = (ink_rect){0};
    c->image->screen = NULL;
    c->image->crossed_marker = false;
    memset(c->image->pixels,255,(size_t)c->width*c->height);
    c->dirty = (ink_rect){0, 0, c->width, c->height};
}

ink_canvas *ink_init(void *storage, size_t bytes, int w, int h,
                     size_t points, size_t strokes) {
    size_t need = ink_bytes(w, h, points, strokes);
    if (!storage || !need || bytes < need || (uintptr_t)storage % _Alignof(ink_canvas))
        return NULL;
    ink_canvas *c = storage;
    *c = (ink_canvas){.width=w, .height=h, .max_points=points, .max_strokes=strokes};
    c->history = (command *)(c + 1);
    c->breaks = (size_t *)(c->history + strokes);
    c->points = (ink_point *)(c->breaks + strokes);
    c->image = (raster *)(c->points + points);
    c->image->screen_reserved = false;
    blank(c);
    return c;
}

size_t ink_screen_bytes(int w, int h, size_t points, size_t strokes) {
    size_t n = ink_bytes(w,h,points,strokes);
    if (!n || (size_t)w*h > SIZE_MAX-n) return 0;
    return n + (size_t)w*h;
}

ink_canvas *ink_screen_init(void *storage, size_t bytes, int w, int h,
                            size_t points, size_t strokes) {
    size_t need = ink_screen_bytes(w,h,points,strokes);
    if (!need || bytes < need) return NULL;
    ink_canvas *c = ink_init(storage,bytes,w,h,points,strokes);
    if (c) c->image->screen_reserved = true;
    return c;
}

static float smaller(float a, float b) { return a < b ? a : b; }
static float larger(float a, float b) { return a > b ? a : b; }
static float clamp(float x, float limit) { return smaller(larger(x, 0), limit); }

static bool is_pen(ink_tool tool) {
    return tool == INK_PEN || tool == INK_FIXED_PEN ||
           tool == INK_MARKER || tool == INK_CALLIGRAPHY ||
           tool == INK_LIGHT_MARKER || tool == INK_DARK_MARKER ||
           tool == INK_DIRECTIONAL_CALLIGRAPHY;
}

/* Each pass darkens up to the chosen gray. Overlapping segments and
 * repeated highlighting never muddy the text beneath the marker. */
static float ink_opacity(ink_tool tool) {
    switch (tool) {
        case INK_LIGHT_MARKER: return 255 - 192;
        case INK_MARKER: return 255 - 128;
        case INK_DARK_MARKER: return 255 - 96;
        default: return 255;
    }
}

bool ink_marker_frame(const ink_canvas *c) {
    return c->pending.count && c->dirty.right &&
            (c->image->crossed_marker || ink_opacity(c->pending.tool) < 255);
}

void ink_prepare_marker_screen(const ink_canvas *c) {
    // The two images agree until the first marker. Let Android do this
    // page-sized copy at tool selection, off the pen-down path.
    if (c->image->screen || !c->image->screen_reserved) return;
    size_t pixels = (size_t)c->width*c->height;
    c->image->screen = c->image->pixels + pixels;
    memcpy(c->image->screen,c->image->pixels,pixels);
}

static float radius(const command *s, ink_point p) {
    if (s->tool == INK_CALLIGRAPHY)
        return s->width * 0.5f * (0.55f + 0.45f * p.pressure);
    return s->width * 0.5f * (s->tool == INK_PEN ? 0.3f + 0.7f * p.pressure : 1);
}

/* Calibrated against Manta pen-15 contours. A pull toward the bottom
 * right broadens more rapidly with pressure than a push in reverse.
 * The nib leaves a hairline across that axis. Use the same signed
 * direction at both ends so a change in pressure tapers continuously. */
static void directional_radii(float width, ink_point a, ink_point b, float *ra, float *rb) {
    float dx = b.x - a.x, dy = b.y - a.y;
    float d2 = dx*dx + dy*dy;
    float t = d2 > 1e-8f ? (0.39875f*dx + 0.91706f*dy) / sqrtf(d2) : 0;
    float gain = smaller(1, t > 0 ? t*t*sqrtf(t) : -t);
    float tip = width * .5f;
    if (t >= 0) {
        *ra = tip * smaller(1,.23f + 1.77f*a.pressure);
        *rb = tip * smaller(1,.23f + 1.77f*b.pressure);
    } else {
        *ra = tip * smaller(.66f,.32f + .77f*a.pressure);
        *rb = tip * smaller(.66f,.32f + .77f*b.pressure);
    }
    float hair = tip*.15f;
    *ra = hair + (*ra - hair)*gain;
    *rb = hair + (*rb - hair)*gain;
}

static void extend(ink_rect *d, ink_rect r) {
    if (d->right == 0) { *d = r; return; }
    if (r.left < d->left) d->left = r.left;
    if (r.top < d->top) d->top = r.top;
    if (r.right > d->right) d->right = r.right;
    if (r.bottom > d->bottom) d->bottom = r.bottom;
}

static bool intersects(ink_rect a, ink_rect b) {
    return a.left < b.right && a.right > b.left &&
           a.top < b.bottom && a.bottom > b.top;
}

static ink_rect sheet(const ink_canvas *c) {
    return (ink_rect){0,0,c->width,c->height};
}

enum { MASK_SIZE = 64 };

static ink_rect region(const ink_canvas *c, ink_point a, ink_point b, float pad) {
    int top = (int)clamp(smaller(a.y,b.y) - pad, c->height);
    int bottom = (int)clamp(larger(a.y,b.y) + pad, c->height);
    int left = (int)clamp(smaller(a.x,b.x) - pad, c->width);
    int right = (int)clamp(larger(a.x,b.x) + pad, c->width);
    return (ink_rect){left,top,right,bottom};
}

static float padding(const command *s) {
    return s->tool == INK_CALLIGRAPHY ? 2 : 1;
}

static void measure_segment(const ink_canvas *c, command *s, ink_point a, ink_point b) {
    ink_rect r = region(c,a,b,larger(radius(s,a),radius(s,b))+padding(s));
    if (r.left < r.right && r.top < r.bottom) extend(&s->bounds,r);
}

/* The calligraphy nib has a long axis 30 degrees above horizontal.
 * Stretch the perpendicular by 4 so we can sweep a circle in nib space.
 * Convert the edge ramp back to sheet pixels for antialiasing. */
static float nib_coverage(float u, float v, float r) {
    float z = 0.5f*u + 0.8660254f*v;
    float d2 = u*u + v*v + 15*z*z;
    float edge = r - sqrtf(d2);
    if (edge >= 2) return 1;
    if (edge <= -2) return 0;
    if (d2 > 0) edge *= sqrtf(d2 / (d2 + 240*z*z));
    return clamp(edge + 0.5f,1);
}

/* A pressure-tapered segment with a one-pixel coverage ramp.
 * With a scratch mask, paint the eraser sweep, subtract earlier pixel erasures
 * or test a pen for overlap. This uses exactly the same caps and taper as ink. */
static bool segment(const ink_canvas *c, const command *s, ink_point a, ink_point b,
                    ink_rect clip, uint8_t *mask, ink_rect *damage) {
    float ra = radius(s, a), rb = radius(s, b);
    if (s->tool == INK_DIRECTIONAL_CALLIGRAPHY)
        directional_radii(s->width,a,b,&ra,&rb);
    float dx = b.x - a.x, dy = b.y - a.y;
    bool nib = s->tool == INK_CALLIGRAPHY;
    float mx = dx, my = dy;
    if (nib) {
        float stretch = 15 * (0.5f*dx + 0.8660254f*dy);
        mx += stretch*0.5f;
        my += stretch*0.8660254f;
    }
    float length2 = dx * mx + dy * my;
    float inv = length2 > 1e-8f ? 1.0f / length2 : 0;
    float pad = larger(ra, rb) + padding(s);
    ink_rect bounds = region(c,a,b,pad);
    int left = bounds.left, top = bounds.top, right = bounds.right, bottom = bounds.bottom;
    if (left < clip.left) left = clip.left;
    if (top < clip.top) top = clip.top;
    if (right > clip.right) right = clip.right;
    if (bottom > clip.bottom) bottom = clip.bottom;
    if (left >= right || top >= bottom) return false;
    if (damage) *damage = (ink_rect){left, top, right, bottom};
    bool test = mask && is_pen(s->tool);
    float opacity = ink_opacity(s->tool);
    bool marker = opacity < 255 && !mask;
    // Pens only darken. Skip fully covered pixels before computing distance.
    // Hit tests and eraser masks still need the exact original coverage.
    int floor_gray = !mask && s->tool != INK_ERASER ? 255 - (int)opacity : -1;
    if (marker) ink_prepare_marker_screen(c); // also covers replay and direct document edits
    uint8_t *screen = mask ? NULL : c->image->screen;
    // Bayer thresholds in sheet coordinates. Quantize each marker before
    // blending, so a dot can't knock out ink and a pen can't lighten a dot.
    static const uint8_t threshold[4][4] = {
        {8,136,40,168}, {200,72,232,104}, {56,184,24,152}, {248,120,216,88}
    };
    bool painted = false;

    /* Restrict long diagonal strokes to the strip crossing each scanline. */
    for (int y = top; y < bottom; ++y) {
        float py = y + 0.5f - a.y;
        int first = left, last = right;
        if (dy > pad || dy < -pad) {
            float t0 = clamp((py - pad) / dy, 1), t1 = clamp((py + pad) / dy, 1);
            float x0 = a.x + t0 * dx, x1 = a.x + t1 * dx;
            first = (int)larger(smaller(x0,x1) - pad, left);
            last = (int)smaller(larger(x0,x1) + pad, right);
        }
        for (int x = first; x < last; ++x) {
            int index = y * c->width + x;
            uint8_t *p = mask ? &mask[(y-clip.top)*MASK_SIZE + x-clip.left]
                              : &c->image->pixels[index];
            // A pen edge can already be darker than the marker in export,
            // yet still have room for a solid dot in the display copy.
            if (*p <= floor_gray && (!screen || !screen[index] ||
                    opacity <= threshold[(y >> 1) & 3][(x >> 1) & 3])) continue;
            float px = x + 0.5f - a.x;
            float t = clamp((px * mx + py * my) * inv, 1);
            float u = px - t * dx, v = py - t * dy;
            float r = inv ? ra + (rb - ra) * t : larger(ra, rb);
            float coverage = nib ? nib_coverage(u,v,r)
                                 : clamp(r + 0.5f - sqrtf(u * u + v * v), 1);
            int shade = (int)(coverage * opacity + 0.5f);
            if (screen && shade) {
                uint8_t *d = screen + index;
                if (s->tool == INK_ERASER) {
                    if (*d < shade) *d = (uint8_t)shade;
                } else if (marker) {
                    if (*d && shade > threshold[(y >> 1) & 3][(x >> 1) & 3]) {
                        *d = 0;
                        painted = true;
                    }
                } else {
                    if (damage && *p != *d) c->image->crossed_marker = true;
                    if (*d > 255 - shade) *d = (uint8_t)(255 - shade);
                }
            }
            if (test) {
                if (shade && *p != 255) return true;
            } else if (s->tool == INK_ERASER) {
                if (*p < shade) *p = (uint8_t)shade;
            } else if (*p > 255 - shade) {
                *p = (uint8_t)(255 - shade);
                painted = true;
            }
        }
    }
    return painted;
}

static bool replay(const ink_canvas *c, const command *s, ink_rect clip, uint8_t *mask) {
    if (s->tool == INK_STROKE_ERASER || s->marked ||
        (s->erased_by && s->erased_by <= c->cursor) || !intersects(s->bounds, clip))
        return false;
    const ink_point *p = c->points + s->start;
    float pad = s->width * .5f + padding(s);
    for (size_t i = 0; i < s->count; i++) {
        ink_point a = p[i ? i-1 : 0], b = p[i];
        // Most of a long line lies outside the tiny eraser mask. Reject by
        // full diameter before calculating pressure, taper and pixel coverage.
        if (mask && ((a.x < clip.left-pad && b.x < clip.left-pad) ||
                     (a.x > clip.right+pad && b.x > clip.right+pad) ||
                     (a.y < clip.top-pad && b.y < clip.top-pad) ||
                     (a.y > clip.bottom+pad && b.y > clip.bottom+pad))) continue;
        if (segment(c,s,a,b,clip,mask,NULL) && mask) return true;
    }
    return false;
}

/* Only the undone stroke's footprint can change. Clip every earlier mark
 * during reconstruction so overlapping erasures outside it stay untouched. */
static void paint_region(const ink_canvas *c, ink_rect clip) {
    if (!clip.right) return;
    size_t first = c->cursor;
    while (first && c->history[first-1].tool != INK_CLEAR) --first;
    for (int y = clip.top; y < clip.bottom; ++y) {
        size_t start = (size_t)y*c->width + clip.left;
        memset(c->image->pixels + start,255,clip.right-clip.left);
        if (c->image->screen) memset(c->image->screen + start,255,clip.right-clip.left);
    }
    for (; first < c->cursor; ++first) replay(c, &c->history[first], clip, NULL);
}

static void rebuild(ink_canvas *c, ink_rect clip) {
    if (!clip.right) return;
    extend(&c->dirty,clip);
    paint_region(c,clip);
}

static void flush_erase(const ink_canvas *c) {
    if (!c->image->pending_erase.right) return;
    paint_region(c,c->image->pending_erase);
    c->image->pending_erase = (ink_rect){0};
}

/* During one eraser drag the raster can still show newly selected marks,
 * but removal can only lighten it. A white pixel cannot hide a new hit.
 * Avoid replaying the stroke history when the sweep is over blank paper. */
static bool touches_ink(const ink_canvas *c, ink_rect tile, const uint8_t *mask) {
    for (int y = tile.top; y < tile.bottom; ++y) {
        const uint8_t *row = c->image->pixels + y*c->width + tile.left;
        for (int x = 0; x < tile.right-tile.left; ++x)
            if (row[x] != 255 && mask[x] != 255) return true;
        mask += MASK_SIZE;
    }
    return false;
}

/* Sweep the full interval between input samples, including a single tap.
 * Walk newest first: a pixel eraser punches a hole in the mask only for pens
 * drawn before it. Pen hits never expand the selection to connected strokes. */
static void erase_strokes(ink_canvas *c, ink_point a, ink_point b) {
    ink_rect area = region(c,a,b,c->pending.width*0.5f + 1);
    ink_rect changed = {0};
    uint8_t mask[MASK_SIZE*MASK_SIZE];
    for (int y = area.top; y < area.bottom; y += MASK_SIZE) {
        for (int x = area.left; x < area.right; x += MASK_SIZE) {
            ink_rect tile = {x,y,x+MASK_SIZE,y+MASK_SIZE};
            if (tile.right > area.right) tile.right = area.right;
            if (tile.bottom > area.bottom) tile.bottom = area.bottom;
            memset(mask,255,sizeof mask);
            if (!segment(c,&c->pending,a,b,tile,mask,NULL)) continue;
            if (!touches_ink(c,tile,mask)) continue;
            for (size_t i = c->cursor; i; --i) {
                command *s = c->history + i-1;
                if (s->tool == INK_CLEAR) break;
                if (replay(c,s,tile,mask)) {
                    s->marked = true;
                    extend(&changed,s->bounds);
                }
            }
        }
    }
    if (changed.right) {
        extend(&c->pending.bounds,changed);
        extend(&c->dirty,changed);
        extend(&c->image->pending_erase,changed);
    }
}

static void draw_sample(ink_canvas *c, ink_point a, ink_point b) {
    if (c->pending.tool == INK_STROKE_ERASER) {
        erase_strokes(c,a,b);
        return;
    }
    ink_rect damage = {0};
    bool painted = segment(c,&c->pending,a,b,sheet(c),NULL,&damage);
    if (damage.right) {
        // Even a completely hidden marker pass has editable geometry.
        // It doesn't need a tile upload when both images stayed unchanged.
        extend(&c->pending.bounds,damage);
        if (painted || ink_opacity(c->pending.tool) == 255) extend(&c->dirty,damage);
    }
}

static size_t used(const ink_canvas *c, size_t n) {
    return n ? c->history[n-1].start + c->history[n-1].count : 0;
}

static bool valid(ink_point p) {
    return p.x >= -65536 && p.x <= 65536 && p.y >= -65536 && p.y <= 65536
        && isfinite(p.pressure);
}

bool ink_begin(ink_canvas *c, ink_tool tool, float width, ink_point p) {
    if (c->pending.count || (!is_pen(tool) &&
            tool != INK_ERASER && tool != INK_STROKE_ERASER)
        || !(width > 0 && width <= 256) || !valid(p)
        || c->cursor == c->max_strokes || used(c,c->length) == c->max_points)
        return false;
    /* Stage after redo data. Cancellation must leave the redo branch intact. */
    c->pending = (command){.tool=tool,.width=width,.start=used(c,c->length),.count=1};
    c->image->crossed_marker = false;
    c->break_count = 0;
    p.pressure = clamp(p.pressure, 1);
    c->points[c->pending.start] = p;
    draw_sample(c,p,p);
    return true;
}

static bool append_point(ink_canvas *c, ink_point p, bool resume) {
    command *s = &c->pending;
    if (!s->count) return false;
    size_t next = s->start + s->count;
    if (!valid(p) || next == c->max_points) { ink_cancel(c); return false; }
    // A stroke eraser stores its targets as deletion links. It can select
    // multiple disjoint sets of targets with a single history entry.
    if (resume && s->tool != INK_STROKE_ERASER) {
        if (c->break_count + 1 >= c->max_strokes - c->cursor) {
            ink_cancel(c);
            return false;
        }
        c->breaks[c->break_count++] = s->count;
    }
    p.pressure = clamp(p.pressure, 1);
    c->points[next] = p;
    ++s->count;
    draw_sample(c,resume ? p : c->points[next-1],p);
    return true;
}

bool ink_append(ink_canvas *c, ink_point p) { return append_point(c,p,false); }
bool ink_resume(ink_canvas *c, ink_point p) { return append_point(c,p,true); }

static void record(ink_canvas *c, command s) {
    if (c->cursor < c->length || s.tool == INK_STROKE_ERASER) {
        for (size_t i = 0; i < c->cursor; ++i) {
            command *prior = c->history+i;
            if (prior->erased_by > c->cursor) prior->erased_by = 0;
            if (prior->marked) {
                prior->erased_by = c->cursor+1;
                prior->marked = false;
            }
        }
    }
    c->history[c->cursor++] = s;
    c->length = c->cursor;
}

bool ink_commit(ink_canvas *c) {
    command s = c->pending;
    if (!s.count) return false;
    flush_erase(c);
    c->pending.count = 0;
    if (s.tool == INK_STROKE_ERASER && !s.bounds.right) return true;
    size_t dest = used(c,c->cursor);
    if (dest != s.start) {
        for (size_t i = 0; i < s.count; i++)
            c->points[dest+i] = c->points[s.start+i];
        s.start = dest;
    }
    if (!c->break_count) {
        record(c,s);
        return true;
    }
    // Keep each run a normal, independently replayable v1 stroke. Stage
    // everything until lift so cancellation never discards redo history.
    size_t offset = 0;
    for (size_t i = 0; i <= c->break_count; ++i) {
        size_t end = i < c->break_count ? c->breaks[i] : s.count;
        command run = {.tool=s.tool,.width=s.width,.start=s.start+offset,
                       .count=end-offset,.continuation=i != 0};
        const ink_point *p = c->points + run.start;
        for (size_t j=0; j<run.count; ++j)
            measure_segment(c,&run,p[j ? j-1 : 0],p[j]);
        record(c,run);
        offset = end;
    }
    return true;
}

void ink_cancel(ink_canvas *c) {
    if (!c->pending.count) return;
    c->image->pending_erase = (ink_rect){0};
    if (c->pending.tool == INK_STROKE_ERASER && c->pending.bounds.right)
        for (size_t i = 0; i < c->cursor; ++i) c->history[i].marked = false;
    c->pending.count = 0;
    rebuild(c,c->pending.bounds);
}

bool ink_undo(ink_canvas *c) {
    if (c->pending.count || !c->cursor) return false;
    ink_rect damage = {0};
    do {
        const command *s = &c->history[--c->cursor];
        if (s->bounds.right) extend(&damage,s->bounds);
    } while (c->cursor && c->history[c->cursor].continuation);
    rebuild(c,damage);
    return true;
}

bool ink_redo(ink_canvas *c) {
    if (c->pending.count || c->cursor == c->length) return false;
    do {
        const command *s = &c->history[c->cursor++];
        if (s->tool == INK_CLEAR) blank(c);
        else if (s->tool == INK_STROKE_ERASER) rebuild(c,s->bounds);
        else {
            replay(c,s,sheet(c),NULL);
            if (s->bounds.right) extend(&c->dirty,s->bounds);
        }
    } while (c->cursor < c->length && c->history[c->cursor].continuation);
    return true;
}

bool ink_clear(ink_canvas *c) {
    if (c->pending.count || c->cursor == c->max_strokes) return false;
    record(c,(command){.tool=INK_CLEAR,.start=used(c,c->cursor),.bounds=sheet(c)});
    blank(c);
    return true;
}

void ink_reset(ink_canvas *c) {
    c->cursor = c->length = c->pending.count = 0;
    blank(c);
}

size_t ink_count(const ink_canvas *c) { return c->cursor; }

bool ink_can_redo(const ink_canvas *c) { return c->cursor < c->length; }

bool ink_get_stroke(const ink_canvas *c, size_t i, ink_stroke *out) {
    if (i >= c->cursor) return false;
    const command *s = c->history + i;
    *out = (ink_stroke){s->tool, s->width, c->points + s->start, s->count};
    return true;
}

const uint8_t *ink_pixels(const ink_canvas *c) {
    flush_erase(c);
    return c->image->pixels;
}

bool ink_take_dirty(ink_canvas *c, ink_rect *out) {
    flush_erase(c);
    *out = c->dirty;
    c->dirty = (ink_rect){0};
    return out->right != 0;
}

bool ink_bounds(const ink_canvas *c, ink_rect *out) {
    const uint8_t *pixels = ink_pixels(c);
    ink_rect r = {c->width, c->height, 0, 0};
    for (int y = 0; y < c->height; ++y) {
        const uint8_t *row = pixels + y * c->width;
        int x = 0;
        while (x < c->width && row[x] == 255) ++x;
        if (x == c->width) continue;
        if (x < r.left) r.left = x;
        if (y < r.top) r.top = y;
        r.bottom = y + 1;
        x = c->width;
        while (row[x-1] == 255) --x;
        if (x > r.right) r.right = x;
    }
    *out = r.right ? r : (ink_rect){0};
    return r.right != 0;
}

static bool copy_pixels(const ink_canvas *c, ink_rect r, ink_format format,
                        void *dest, size_t bytes, size_t stride, bool screen) {
    if (!dest || r.left < 0 || r.top < 0 || r.right > c->width || r.bottom > c->height ||
        r.left >= r.right || r.top >= r.bottom ||
        (format != INK_GRAY8 && format != INK_ALPHA8 && format != INK_RGBA8888 &&
         format != INK_ALPHA8_ERASE_PREVIEW && format != INK_ALPHA8_ERASE_HATCH)) return false;
    size_t w = (size_t)(r.right - r.left), h = (size_t)(r.bottom - r.top);
    size_t row = w * (format == INK_RGBA8888 ? 4 : 1);
    if (stride < row || bytes < row || (bytes - row) / stride < h-1) return false;
    const uint8_t *src = ink_pixels(c);
    if (screen && c->image->screen) src = c->image->screen;
    src += r.top * c->width + r.left;
    for (size_t y = 0; y < h; ++y) {
        const uint8_t *in = src + y * c->width;
        uint8_t *out = (uint8_t *)dest + y * stride;
        if (format == INK_GRAY8) {
            memcpy(out, in, w);
        } else if (format == INK_ALPHA8) {
            for (size_t x = 0; x < w; ++x) out[x] = 255 - in[x];
        } else if (format == INK_ALPHA8_ERASE_HATCH) {
            /* Anchor stripes to sheet pixels so adjacent uploads, retracing and
             * repeated visits to a tile cannot accumulate into a black band. */
            size_t phase = r.left + r.top + y;
            for (size_t x = 0; x < w; ++x) {
                uint8_t now = 255 - in[x];
                uint8_t hatch = ((phase+x) & 7) < 3 ? out[x] : 0;
                out[x] = now > hatch ? now : hatch;
            }
        } else if (format == INK_ALPHA8_ERASE_PREVIEW) {
            /* Keep the surviving ink at full contrast. Capping the old alpha
             * makes overlapping dirty rectangles safe to revisit repeatedly. */
            for (size_t x = 0; x < w; ++x) {
                uint8_t now = 255 - in[x];
                uint8_t faded = out[x] < 112 ? out[x] : 112;
                out[x] = now > faded ? now : faded;
            }
        } else {
            for (size_t x = 0; x < w; ++x) {
                out[x*4] = out[x*4+1] = out[x*4+2] = in[x];
                out[x*4+3] = 255;
            }
        }
    }
    return true;
}

bool ink_copy_pixels(const ink_canvas *c, ink_rect r, ink_format format,
                     void *dest, size_t bytes, size_t stride) {
    return copy_pixels(c,r,format,dest,bytes,stride,false);
}

bool ink_copy_marker_screen(const ink_canvas *c, ink_rect r, bool hatch,
                            void *dest, size_t bytes, size_t stride) {
    return copy_pixels(c,r,hatch ? INK_ALPHA8_ERASE_HATCH : INK_ALPHA8,
                       dest,bytes,stride,true);
}

/* .superink v1–4. All fields are little-endian 32-bit words. Store the
 * eraser's exact targets so loading never repeats a geometric hit test.
 * See docs/format.md. No native structs or pointers cross this boundary. */
enum { HEADER = 32, RECORD = 16, TRAILER = 4 };
_Static_assert(sizeof(float) == 4, "SuperInk files require binary32 floats");

static uint32_t read_word(const uint8_t *p) {
    return p[0] | (uint32_t)p[1]<<8 | (uint32_t)p[2]<<16 | (uint32_t)p[3]<<24;
}

static void write_word(uint8_t *p, uint32_t v) {
    p[0] = (uint8_t)v;
    p[1] = (uint8_t)(v >> 8);
    p[2] = (uint8_t)(v >> 16);
    p[3] = (uint8_t)(v >> 24);
}

static float read_float(const uint8_t *p) {
    uint32_t bits = read_word(p);
    float v;
    memcpy(&v,&bits,sizeof v);
    return v;
}

static void write_float(uint8_t *p, float v) {
    uint32_t bits;
    memcpy(&bits,&v,sizeof bits);
    write_word(p,bits);
}

/* Adler-32 catches torn writes and accidental corruption. Reduce once
 * per block so the inner loop only needs additions. */
static uint32_t checksum(const uint8_t *p, size_t n) {
    uint32_t a = 1, b = 0;
    while (n > 0) {
        size_t chunk = n < 4096 ? n : 4096;
        n -= chunk;
        while (chunk--) { a += *p++; b += a; }
        a %= 65521;
        b %= 65521;
    }
    return (b << 16) | a;
}

static size_t file_size(size_t strokes, size_t points) {
    if (strokes > UINT32_MAX || points > UINT32_MAX ||
        (uint64_t)strokes + points > (SIZE_MAX-HEADER-TRAILER)/RECORD) return 0;
    return HEADER + (strokes + points)*RECORD + TRAILER;
}

size_t ink_encoded_size(const ink_canvas *c) {
    return file_size(c->length,used(c,c->length));
}

bool ink_encode(const ink_canvas *c, void *out, size_t bytes) {
    size_t size = ink_encoded_size(c);
    if (!out || !size || bytes < size) return false;
    uint8_t *p = out;
    memcpy(p,"SUPERINK",8);
    // Choose the oldest reader supporting every tool, including redo.
    ink_tool newest = INK_PEN;
    write_word(p+12,c->width);
    write_word(p+16,c->height);
    write_word(p+20,(uint32_t)c->length);
    write_word(p+24,(uint32_t)c->cursor);
    size_t points = used(c,c->length);
    write_word(p+28,(uint32_t)points);
    p += HEADER;
    for (size_t i = 0; i < c->length; ++i, p += RECORD) {
        const command *s = c->history + i;
        if (s->tool > newest) newest = s->tool;
        write_word(p,s->tool);
        write_float(p+4,s->width);
        write_word(p+8,(uint32_t)s->count);
        write_word(p+12,(uint32_t)s->erased_by);
    }
    write_word((uint8_t *)out+8,newest <= INK_FIXED_PEN ? 1 : newest <= INK_CALLIGRAPHY ? 2 :
                                newest <= INK_DARK_MARKER ? 3 : 4);
    for (size_t i = 0; i < points; ++i, p += RECORD) {
        ink_point q = c->points[i];
        write_float(p,q.x);
        write_float(p+4,q.y);
        write_float(p+8,q.pressure);
        write_word(p+12,q.time_ms);
    }
    write_word(p,checksum(out,size-TRAILER));
    return true;
}

bool ink_file_header(const void *data, size_t bytes, ink_file_info *out) {
    const uint8_t *p = data;
    if (!p || !out || bytes < HEADER+TRAILER || memcmp(p,"SUPERINK",8) ||
        read_word(p+8) < 1 || read_word(p+8) > 4) return false;
    ink_file_info info = {read_word(p+12),read_word(p+16),read_word(p+20),
                          read_word(p+24),read_word(p+28)};
    if (!info.width || info.width > 16384 || !info.height || info.height > 16384 ||
        info.cursor > info.strokes || bytes != file_size(info.strokes,info.points))
        return false;
    *out = info;
    return true;
}

bool ink_decode(ink_canvas *c, const void *data, size_t bytes) {
    const uint8_t *p = data;
    ink_file_info f;
    if (!c || c->length || c->pending.count || !ink_file_header(p,bytes,&f) ||
        f.width != (unsigned)c->width || f.height != (unsigned)c->height ||
        f.strokes > c->max_strokes || f.points > c->max_points ||
        checksum(p,bytes-TRAILER) != read_word(p+bytes-TRAILER)) return false;

    // Fill unused storage. Nothing becomes visible before validation passes.
    uint32_t version = read_word(p+8);
    uint32_t last_tool = version == 1 ? INK_FIXED_PEN :
                         version == 2 ? INK_CALLIGRAPHY :
                         version == 3 ? INK_DARK_MARKER : INK_DIRECTIONAL_CALLIGRAPHY;
    const uint8_t *samples = p + HEADER + RECORD*(size_t)f.strokes;
    p += HEADER;
    size_t point = 0;
    for (size_t i = 0; i < f.strokes; ++i, p += RECORD) {
        uint32_t tool = read_word(p);
        if (tool > last_tool) return false;
        command *s = c->history+i;
        *s = (command){.tool=(ink_tool)tool,.width=read_float(p+4),.start=point,
                       .count=read_word(p+8),.erased_by=read_word(p+12)};
        if (s->erased_by && (!is_pen(s->tool) ||
            s->erased_by <= i+1 || s->erased_by > f.strokes)) return false;
        if (tool == INK_CLEAR) {
            if (s->count || s->width != 0) return false;
            s->bounds = sheet(c);
            continue;
        }
        if (!(s->width > 0 && s->width <= 256) || !s->count ||
            s->count > f.points-point) return false;
        for (size_t j = 0; j < s->count; ++j, ++point, samples += RECORD) {
            ink_point b = {read_float(samples),read_float(samples+4),
                           read_float(samples+8),read_word(samples+12)};
            if (!valid(b) || b.pressure < 0 || b.pressure > 1) return false;
            c->points[point] = b;
            if (tool == INK_STROKE_ERASER) continue;
            measure_segment(c,s,j ? c->points[point-1] : b,b);
        }
    }
    if (point != f.points) return false;
    size_t next_clear = f.strokes;
    for (size_t i = f.strokes; i; --i) {
        command *s = c->history + (i-1);
        if (s->tool == INK_CLEAR) next_clear = i-1;
        if (s->erased_by) {
            command *eraser = c->history + (s->erased_by-1);
            if (s->erased_by > next_clear || eraser->tool != INK_STROKE_ERASER ||
                !s->bounds.right) return false;
            extend(&eraser->bounds,s->bounds);
        }
    }
    for (size_t i = 0; i < f.strokes; ++i)
        if (c->history[i].tool == INK_STROKE_ERASER && !c->history[i].bounds.right)
            return false;
    c->length = f.strokes;
    c->cursor = f.cursor;
    rebuild(c,sheet(c));
    return true;
}
