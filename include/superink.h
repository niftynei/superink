#ifndef SUPERINK_H
#define SUPERINK_H
#define SUPERINK_VERSION "1.0.0"

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct ink_canvas ink_canvas;
typedef struct { float x, y, pressure; uint32_t time_ms; } ink_point;
typedef struct { int left, top, right, bottom; } ink_rect;  /* half-open */
typedef enum {
    INK_PEN,             /* pressure-sensitive */
    INK_ERASER,          /* only remove pixels within the tip */
    INK_CLEAR,           /* use ink_clear() */
    INK_STROKE_ERASER,   /* remove every pen stroke touched by the tip */
    INK_FIXED_PEN,       /* preserve pressure samples, draw at full width */
    INK_MARKER,          /* gray, fixed width, preserves darker writing */
    INK_CALLIGRAPHY,     /* pressure-sensitive angled elliptical nib */
    INK_LIGHT_MARKER,    /* light gray, same blending as INK_MARKER */
    INK_DARK_MARKER,     /* dark gray */
    INK_DIRECTIONAL_CALLIGRAPHY /* width depends on pressure and direction of travel */
} ink_tool;
typedef struct {
    ink_tool tool;
    float width;
    const ink_point *points;
    size_t count;
} ink_stroke;

/* One caller-owned, malloc-aligned buffer. No allocations during editing.
 * Width and height: 1..16384. Capacities include redo and active samples.
 * Zero bytes / NULL indicates invalid dimensions, sizes or storage. */
size_t ink_bytes(int width, int height, size_t max_points, size_t max_strokes);
ink_canvas *ink_init(void *storage, size_t bytes, int width, int height,
                     size_t max_points, size_t max_strokes);

/* Positions in canvas pixels, pressure clamped to [0,1]. Width is the
 * diameter in pixels at full pressure (0 < width <= 256). Out-of-bounds
 * strokes are clipped. A failed append rolls back the entire active stroke.
 * One stroke-eraser gesture is one undo step. Committing a miss succeeds
 * without consuming history, points or an existing redo branch. */
bool ink_begin(ink_canvas *, ink_tool, float width, ink_point);
bool ink_append(ink_canvas *, ink_point);
bool ink_commit(ink_canvas *);
void ink_cancel(ink_canvas *);
bool ink_undo(ink_canvas *);
bool ink_redo(ink_canvas *);
bool ink_clear(ink_canvas *);   /* undoable */
void ink_reset(ink_canvas *);   /* discard all history */

/* Borrowed views, valid until the next edit. Committed history includes
 * erasures and clear commands in replay order, excluding undone commands. */
size_t ink_count(const ink_canvas *);
bool ink_can_redo(const ink_canvas *);
bool ink_get_stroke(const ink_canvas *, size_t index, ink_stroke *out);
const uint8_t *ink_pixels(const ink_canvas *);  /* row major, 255 = white */
bool ink_take_dirty(ink_canvas *, ink_rect *out);
bool ink_bounds(const ink_canvas *, ink_rect *out); /* false on blank page */

/* Copy a rectangle to the first pixel of a caller-owned display buffer.
 * Stride and size are in bytes. Row padding and pixels outside rect are
 * untouched. The caller handles orientation, display refresh and timing. */
typedef enum {
    INK_GRAY8,    /* 0 black, 255 white */
    INK_ALPHA8,   /* black ink coverage on a transparent background */
    INK_RGBA8888, /* opaque grayscale */
    /* In-place eraser feedback. Destination must already hold the
     * corresponding INK_ALPHA8 data from before or during this swipe.
     * Removed ink stays faint until the host copies INK_ALPHA8 again. */
    INK_ALPHA8_ERASE_PREVIEW,
    /* Same in-place operation with page-aligned diagonal hatching for
     * displays that may collapse intermediate shades to solid black. */
    INK_ALPHA8_ERASE_HATCH
} ink_format;
bool ink_copy_pixels(const ink_canvas *, ink_rect rect, ink_format format,
                     void *dest, size_t bytes, size_t stride);

/* Portable .superink files, including undo and redo. Pending edits and
 * display pixels are never serialized. All buffers must be disjoint.
 * The header query checks sizes, not the checksum or the command stream.
 * Decode into a fresh, empty canvas of matching size. Invalid files leave
 * it empty. Callers choose capacity and should bound untrusted inputs. */
typedef struct {
    uint32_t width, height, strokes, cursor, points;
} ink_file_info;
size_t ink_encoded_size(const ink_canvas *);
bool ink_encode(const ink_canvas *, void *out, size_t bytes);
bool ink_file_header(const void *data, size_t bytes, ink_file_info *info);
bool ink_decode(ink_canvas *, const void *data, size_t bytes);

#ifdef __cplusplus
}
#endif
#endif
