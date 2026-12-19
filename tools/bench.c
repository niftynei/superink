#include "superink.h"
#include <stdio.h>
#include <stdlib.h>
#include <time.h>
#include <math.h>

int main(void) {
    // The second swipe is staged after the first swipe's undo data.
    enum { strokes = 500, samples = 512, capacity = samples * strokes + 200 };
    size_t n = ink_bytes(1920, 2560, capacity, strokes+1);
    ink_canvas *c = ink_init(malloc(n), n, 1920, 2560, capacity, strokes+1);
    if (!c) return 1;
    ink_point line[samples];
    for (int i = 0; i < samples; i++) {
        float t = (float)i / 12;
        line[i] = (ink_point){i * 3.5f, 30 + 25 * sinf(t), 0.6f + 0.4f * cosf(t), i*4};
    }
    clock_t start = clock();
    for (int y = 0; y < strokes; ++y) {
        for (int i = 0; i < samples; i++) {
            ink_point p = line[i];
            p.y += y * 5;
            if (!(i ? ink_append(c, p) : ink_begin(c, INK_PEN, 6, p))) return 1;
        }
        if (!ink_commit(c)) return 1;
    }
    clock_t end = clock();
    if (!ink_undo(c)) return 1;
    clock_t undo = clock();
    printf("1920x2560, %d samples, %zu bytes. CPU %.2f us/sample, undo %.2f ms\n",
           samples * strokes, n, 1e6 * (end-start) / CLOCKS_PER_SEC / (samples * strokes),
           1e3 * (undo-end) / CLOCKS_PER_SEC);
    if (!ink_redo(c)) return 1;
    size_t bytes = ink_encoded_size(c);
    uint8_t *file = malloc(bytes);
    ink_canvas *copy = ink_init(malloc(n),n,1920,2560,capacity,strokes+1);
    clock_t save = clock();
    if (!file || !copy || !ink_encode(c,file,bytes)) return 1;
    clock_t load = clock();
    if (!ink_decode(copy,file,bytes)) return 1;
    printf("Editable snapshot, %zu bytes. CPU encode %.2f ms, decode %.2f ms\n",
           bytes,1e3*(load-save)/CLOCKS_PER_SEC,1e3*(clock()-load)/CLOCKS_PER_SEC);
    free(copy);
    free(file);
    // The right margin is blank, but the page still has 500 live strokes.
    clock_t miss = clock();
    for (int pass=0; pass<50; ++pass) {
        for (int i=0; i<100; ++i) {
            ink_point p = {1850, 900 + 4*i, 1, 4*i};
            if (!(i ? ink_append(c,p) : ink_begin(c,INK_STROKE_ERASER,22,p))) return 1;
        }
        if (!ink_commit(c) || ink_count(c) != strokes) return 1;
    }
    printf("Stroke eraser in blank margin, 5000 samples. CPU %.2f us/sample\n",
           1e6 * (clock()-miss) / CLOCKS_PER_SEC / 5000);
    // Compare every sample, typical display frames and batched whole-stroke
    // selection refreshes. The moving hatch is drawn separately by the host.
    for (int batch = 1; batch <= 16; batch *= 4) {
        ink_rect dirty;
        ink_take_dirty(c,&dirty);
        clock_t erase = clock();
        for (int i = 0; i < 100; ++i) {
            ink_point p = {800, 900 + 4*i, 1, 4*i};
            if (!(i ? ink_append(c,p) : ink_begin(c,INK_STROKE_ERASER,22,p))) return 1;
            if ((i+1)%batch == 0) ink_take_dirty(c,&dirty);
        }
        if (!ink_commit(c) || ink_count(c) != strokes+1) return 1;
        clock_t done = clock();
        if (!ink_undo(c)) return 1;
        printf("Stroke eraser, 100 samples, %d per selection update. CPU %.3f ms/sample, undo %.2f ms\n",
               batch, 1e3 * (done-erase) / CLOCKS_PER_SEC / 100,
               1e3 * (clock()-done) / CLOCKS_PER_SEC);
    }
    ink_reset(c);
    enum { bands = 48 };
    start = clock();
    for (int y=0; y<bands; ++y) {
        for (int i=0; i<samples; ++i) {
            ink_point p = line[i];
            p.y += y*52;
            if (!(i ? ink_append(c,p) : ink_begin(c,INK_LIGHT_MARKER,38,p))) return 1;
        }
        if (!ink_commit(c)) return 1;
    }
    printf("Light Marker, 38 px, %d samples. CPU %.2f us/sample\n", bands*samples,
           1e6*(clock()-start)/CLOCKS_PER_SEC/(bands*samples));
    free(c);
    return 0;
}
