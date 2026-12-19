# SuperInk 1.0.0

This release resets the version number and keeps the features, [public API](api-1.0.txt) and [sheet formats](format.md) of development build 1.4.0. Both apps support in-place installation over that build with the same signing key.

An earlier prototype also used the name 1.0.0. The Android version codes distinguish the builds.

| App | Original prototype 1.0.0 | Development build 1.4.0 | Current 1.0.0 |
| --- | ---: | ---: | ---: |
| Sketchpad | 15 | 25 | 26 |
| Ink Reply | 1 | 12 | 13 |

## Development history

The following entries use their original development numbers. The [1.4 API snapshot](api-1.4.txt) matches the current release.

### Prototype 1.4.0

![The shared pen bar with Marker selected](pen-bar.png)

Sketchpad and Ink Reply now have four one-tap tools. **Pencil** draws fixed-width lines. **Pen** responds to pressure. **Calligraphy** varies with direction and pressure. **Marker** shows three shade buttons. Both erasers are available in the compact Ink Reply toolbar.

Each app remembers a separate width for each tool and the last marker shade. Pick a width directly or tap the active tool again to adjust in 1 px steps. Hold a tool for samples, favorites and the Manta guide switch. Changing tools keeps the writing area in place.

The default editor uses [`PEN_BAR`](embedding.md#toolbar). Hosts can opt in to persistent settings with `setPenPreferences`. The previous toolbar actions remain available. The file format, pen rendering and pressure curves are unchanged. This build includes the 1.3.4 guide cleanup.

### Prototype 1.3.4

On the Manta, the thin Marker guide could linger until the next stroke even after Undo became available. Both apps now briefly match the guide on the Android canvas at lift, then clear the firmware overlay and repaint the highlight without another touch. The [Manta check](manta.md#marker-visibility) covers a single swipe, quick strokes and overlapping highlights. The public API, sheet format and exports are unchanged.

### Prototype 1.3.3

The Manta now requests a thin firmware line to track the nib while SuperInk fills in the full highlight. The temporary line is on by default. To turn it off, open [Pens](marker-guide.png), uncheck **Show a thin guide line while highlighting** and tap **Use pen**. The app also prepares the marker display when you select the tool, moving a page-sized copy out of the first pen-down event.

This keeps the 1.3.2 overlap behavior, file format, public API and export shades. The physical speed and cleanup of the guide still need a [Manta check](manta.md#marker-visibility).

### Prototype 1.3.2

The [Manta writing area](manta.md#marker-visibility) now draws Marker in the app alone. Crossing another highlight keeps the darker shade. Drawing with Fixed, Pressure or Calligraphy still uses the fast firmware pen. As the pen crosses a highlight, SuperInk updates the pen edges and marker dots together before lift. A Manta tester confirmed that the overlap and blanking issues were resolved and reported lag during highlighting.

The sheet format, public API and exported shades are unchanged. Android reserves a byte per pixel for the display copy, up from one bit in 1.3.1. At 1920 × 2560 this adds about 4.1 MiB per document. The portable C API now needs only the original grayscale plane.

### Prototype 1.3.1

In both apps, [Manta preview](manta.md#marker-visibility) now updates Marker throughout the swipe, even when the firmware accepts a request and shows no ink. The writing area uses a fine dot pattern for all three shades to help highlights stay visible under black handwriting. Saved sheets, PNGs and reply images retain their smooth grays.

Eraser buttons respond on press. The pen picker opens without dimming the page. Switching from an unused pen to a software eraser releases the firmware drawing area without an extra clear. Erasing and undo work as before.

The public API and sheet format are unchanged. The canvas reserves one additional bit per pixel to distinguish marker coverage from gray pen edges. This adds 600 KiB for a 1920 × 2560 sheet. C hosts should continue to size their buffers with `ink_bytes`.

### Prototype 1.3.0

New Calligraphy strokes respond to which way the pen travels. This narrows many horizontal strokes and preserves more contrast between a pull and its return. The [calibration comparison](manta.md#calligraphy-calibration) measures saved strokes against public Manta outlines. The Manta continues to draw the live stroke using firmware tool 15. Small changes on lift are still possible.

Existing Calligraphy strokes retain their original nib. A sheet with any new Calligraphy stroke in its history needs a [version 4 reader](format.md) such as SuperInk 1.3. The pen picker, document renderer, erasers and exports agree on the new footprint.

### Prototype 1.2.0

Open **Pens** and tap **Light**, **Gray** or **Dark** in the [Marker shade row](pens.png). Choose a width and tap **Use pen**. The pen sample updates as you choose. **☆ Add** saves the shade along with the width. Older marker favorites retain the original Gray.

The renderer keeps black writing visible and prevents repeated passes from accumulating. The Manta adapter requests the corresponding firmware shade. A sheet with Light or Dark anywhere in its history requires [format version 3](format.md) and SuperInk 1.2 or later. Other sheets keep their existing format.

The erasers are unchanged. A pixel cut leaves one recorded stroke with a visible gap. Touching either visible piece with the whole-stroke eraser removes both. Undo restores the pieces with the gap intact.

### Prototype 1.1.0

Sketchpad and Ink Reply share a [pen picker](pens.png). Open **Pens** or hold the current pen to compare four live samples rendered by the portable core. Select a size, adjust it by one sheet pixel at a time, and tap **Use pen**. **☆ Add** saves a pen and width immediately. Up to three favorites persist per app. Selecting a favorite shows its sample and enables **★ Remove**.

**Marker** lays down gray without covering darker strokes. **Calligraphy** varies with direction and pressure. Both work in the C renderer, export, erasing and undo. Manta preview requests the corresponding firmware pens. A rejected request keeps the selected pen in software and leaves the other pens available for native preview. Physical shade and nib shape need a [Manta comparison](manta.md#additional-pens).

Tap the current pen to swap the two most recent types. While erasing, the first tap returns to writing. The crossed stroke and block eraser replace the two text labels. Hold an icon to read its name. The eraser trails, delay and shortcuts are unchanged.

Existing sheets remain readable. Sheets with either new pen in their undo or redo history require a [version 2 reader](format.md) such as SuperInk 1.1. Use PNG for sharing a flattened drawing.

### Prototype 1.0.3

Ink Reply increases **Pressure + Broad** from 11 to 15 sheet pixels at full pressure. At half pressure the document renders a 9.75 px line. Fixed Broad remains 11 px. Fine, Medium, erasers and the Sketchpad defaults are unchanged.

Hosts can opt in per preset with [setPressureWidthOverride](embedding.md#toolbar). The same maximum controls the requested live preview diameter and the saved stroke. The firmware controls the live pressure curve.

### Prototype 1.0.2

Sketchpad and Ink Reply now use one button for **Fixed** and **Pressure**. It displays the current pen style. Tap to switch styles while keeping the same width. When an eraser is active, tapping the pen resumes writing with its previous style.

The default editor uses `InkEditor.Action.PEN_MODE`. Custom toolbars can use that action or keep their separate `FIXED` and `PRESSURE` buttons.

### Prototype 1.0.1

Moving a pen outside the canvas and back in during a single contact now leaves both visible sections in the document. In prototype 1.0.0 the firmware could display the return briefly before the next redraw removed it. Ink Reply and Sketchpad now clip both crossings to the writing boundary, skip the intervening gap and resume drawing on entry. The same rule applies to pixel cuts and whole-stroke selection.

One undo removes the entire gesture in the live editor. [Version 1 files](format.md#crossing-a-writing-boundary) retain the separate visible sections and the existing file format. The public 1.0 API is unchanged.

### Prototype 1.0.0

This release combines the 0.8 embedding milestone and 1.0 stability milestone in a single upgrade from 0.6.0. The portable core and editable sheet format are unchanged. The distribution contains the Android AAR, two locally signed debug APKs, the source, tests and a rendered ink proof.

#### 0.8 embedding

- [InkEditor](embedding.md) can be inflated from XML or constructed in Java. Hosts can choose, reorder and hide actions, change width presets or own the entire toolbar.
- A fixed logical page can fit a view or keep a stable width while its height changes. The editor accounts for padding, ancestor movement and clipping when positioning a live overlay.
- Ink Reply is a separate offline Android app using the same AAR. It demonstrates compact and expanded writing areas, two toolbar presets, whole-page inspection and a cropped reply preview. The example uses a fictional prompt and holds the draft in memory.

[View the emulator example](ink-reply.png)

#### 1.0 stability

- A dropped pen-up event can no longer leave the software stroke eraser trail indefinitely. The visual timeout is 650 ms for whole strokes and 160 ms for pixel erasure. Resuming the gesture preserves one undo operation. The normal stroke eraser hold remains 180 ms after lift.
- **Refresh ink** rebuilds the tiles from the committed document. In Sketchpad use **Stats**. In Ink Reply use **All tools**. Redrawing leaves the undo and redo branches intact.
- Sketchpad shows the last accepted stylus pressure range and the corresponding document tip diameters. Fixed Broad remains 11 sheet pixels. Pressure Broad spans 3.3–11 sheet pixels over the normalized pressure range.
- Packaging checked the [original API baseline](api-prototype-1.0.txt). The 1.0 AAR preserves the existing 0.6 public Java declarations. Local sheets retain the same package name, storage paths, recovery policy and file version. Install Sketchpad as an update with the same signing key to keep app storage.

#### Verification

The native tests include 101 pressure levels for each of the two Broad pen styles, integrated grayscale coverage and exact undo/redo replay. The host checks include C sanitizers, JNI, file validation, recovery and simulated firmware commands.

On the Android 11 ARM64 tablet emulator, both apps run against the packaged AAR. Sketchpad exercises batched pressure, dots, cancellation, stale eraser trails, recovery and a simulated Manta transport. Ink Reply checks toolbar selection and state, clipped and translated bounds, software fallback under transforms, document replacement, expansion, crop, resizing during input and history preservation.

A [physical Manta check](manta.md#pressure-and-fixed-width) confirmed visible width variation during writing and after lift with Pressure and Broad. The tester did not specify the app version. The exact firmware curve, true latency, residual e-paper marks and overlay boundaries still require [on-device checks](manta.md#10-device-check). Neither app connects to Signal or performs handwriting recognition.
