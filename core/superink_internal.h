#ifndef SUPERINK_INTERNAL_H
#define SUPERINK_INTERNAL_H

#include "superink.h"

/* Android viewport clipping. Start another visible run in the current
 * gesture without drawing or hit-testing a segment across the gap. */
bool ink_resume(ink_canvas *, ink_point);

/* Android reserves a separate display plane. Portable canvases need only
 * the normal grayscale raster. Neither plane is part of the sheet file. */
size_t ink_screen_bytes(int width, int height, size_t points, size_t strokes);
ink_canvas *ink_screen_init(void *storage, size_t bytes, int width, int height,
                            size_t points, size_t strokes);
bool ink_marker_frame(const ink_canvas *);
void ink_prepare_marker_screen(const ink_canvas *);
bool ink_copy_marker_screen(const ink_canvas *, ink_rect, bool hatch,
                            void *dest, size_t bytes, size_t stride);

#endif
