# Embed SuperInk 1.0.0

Use `InkEditor` for a writing area with standard controls. Use `SuperInkView` directly when the app owns every control. Both use the same `InkDocument`, crop, undo history, renderer and optional display adapter.

[Ink Reply](../android/reply/src/main/java/dev/superink/reply/ReplyActivity.java) uses the editor inside a conversation. [Sketchpad](../android/sketchpad/src/main/java/dev/superink/sketchpad/SketchpadActivity.java) supplies its own controls and adds local files. Both can build using only the standalone AAR.

## Add an editor

Copy `dist/superink.aar` into the host's `libs` folder. Add `implementation files('libs/superink.aar')` to the module's Groovy dependencies. The AAR includes ARM64 and x86-64 native code for Android API 27 and up. It requires no network, file or runtime permissions.

Give the editor a bounded height. This example starts at 320 dp. A weighted child or constrained height works for an expanding composer.

```xml
<dev.superink.InkEditor
    xmlns:android="http://schemas.android.com/apk/res/android"
    android:id="@+id/ink"
    android:layout_width="match_parent"
    android:layout_height="320dp" />
```

```java
import android.os.Build;
import dev.superink.InkDocument;
import dev.superink.InkEditor;
import dev.superink.SuperInkView;
import static dev.superink.InkEditor.Action.*;

// In the activity, after setContentView
InkEditor editor = findViewById(R.id.ink);
editor.setTools(PEN_BAR, ERASE_STROKE, ERASE_PIXELS, UNDO, REDO);
editor.setToolbarPosition(InkEditor.Position.BOTTOM);

SuperInkView ink = editor.ink();
ink.setDocument(new InkDocument(1800, 2400, InkDocument.DEFAULT_POINTS,
        InkDocument.DEFAULT_OPERATIONS));
ink.setScaleMode(SuperInkView.ScaleMode.FIT_WIDTH);
ink.setPenMode(SuperInkView.PenMode.FIXED);
if ("Supernote".equalsIgnoreCase(Build.MANUFACTURER)
        || "Supernote".equalsIgnoreCase(Build.BRAND)) {
    ink.setMantaPreview(true);
}
```

The editor accepts styluses by default. Call `ink.setStylusOnly(false)` for a mouse or finger. A finger uses full pressure and temporarily suspends the hardware preview. Use one editor per document. Perform all view operations on the Android UI thread.

## Toolbar

The list passed to `setTools` determines order. Duplicates and null actions are rejected. Buttons scroll horizontally when space is tight. The default toolbar contains `PEN_BAR`, both erasers, undo, redo and clear. For the previous layout, specify `PEN_MODE`, `WIDTH` and `PENS` in place of `PEN_BAR`. Use `setTools()` to remove every button or `Position.HIDDEN` to hide the current set temporarily. The other positions are `TOP` and `BOTTOM`.

| Action | Behavior |
| --- | --- |
| `PEN_BAR` | Show the [four tools](pen-bar.png) and width presets. Pencil uses `FIXED`, Pen uses `PRESSURE`. Marker reveals three shades. Tap the active tool again or the sliders for 1 px adjustments. Hold a tool for the picker. |
| `PEN_MODE` | Show the current pen style. Tap to swap the two most recent pen types. Hold to open the picker. During erasure the first tap returns to the displayed pen. |
| `PENS` | Open the [picker](pens.png) for style, width, samples and three app-local favorites. |
| `FIXED`, `PRESSURE` | Optional individual buttons for hosts that want direct selection of a specific style. |
| `WIDTH` | Cycle the configured diameters in sheet pixels. The initial width is 6. The default presets are 3/6/11 for the round black pens, 18/28/38 for Marker and 6/11/24 for Calligraphy. |
| `ERASE_STROKE`, `ERASE_PIXELS` | The crossed stroke selects whole strokes. The block eraser cuts pixels. Both icons have text descriptions and long-press hints. Tapping the active eraser again returns to the pen. |
| `UNDO`, `REDO`, `CLEAR` | Edit the current history. Clear can be undone. |
| `REDRAW` | Drop temporary feedback and rebuild the display from the document. |

The bar remembers each tool’s width across tool changes and toolbar rebuilds. To persist widths and marker shade across sessions, pass a dedicated preference file to `editor.setPenPreferences(getSharedPreferences("pen-settings", MODE_PRIVATE))` after configuring the initial tool and any pressure override. This restores the saved width for that tool and keeps the selected tool under host control. Passing null stops persistence. Sheets and undo history contain only drawing operations.

`setPenWidths` overrides the `WIDTH` action’s cycle for every pen. The bar and picker retain the three style presets. The method takes finite, positive values up to 256. Changing the list preserves the current diameter until the next tap. The editor starts with whole-stroke erasing for the physical eraser. A bare view starts with pixel erasing and a 5 px pen. Both default to `PenMode.AUTO`, which uses the selected adapter's default pen or pressure for software.

To give a preset a different maximum for pressure ink, call `ink.setPressureWidthOverride(11, 15)`. Ink Reply uses this to keep the Broad button selected when switching between an 11 px fixed pen and a 15 px pressure pen. `ink.penWidth()` reports the active maximum. The preset still controls the pixel eraser diameter. Overrides belong to the view, affect new ink only and leave raw pressure samples intact. Call `ink.setPressureWidthOverride(11, 11)` to remove this override.

The editor observes the canvas internally. Calling `ink.setOnChange`, `ink.setObserver` or `ink.setOnCapacityReached` leaves the toolbar connected. Host changes such as `ink.setPenMode(...)` and `ink.setDocument(...)` update the controls. Disable input and controls together with `editor.setEnabled(false)` while switching drafts.

For a custom toolbar, keep a `PenTools` instance per view. Call `switchPen()`, `cycleWidth()` or `showPicker(onPick)` and update labels with `penLabel()` and `widthLabel()`. Use `PenTools.eraserButton(context, mode)` with a click listener and update its selection with `setSelected`. The button supplies its own pressed and selected background. Favorites store only style names, widths and marker shades in private app preferences. They are shared between the app’s editors.

A bare view accepts `PenMode.MARKER` and `PenMode.CALLIGRAPHY` via `setPenMode`. Set the desired diameter with `setPenWidth`. Marker keeps its full width. For Calligraphy, `diameterAtPressure` reports the maximum possible tip diameter at that pressure. Actual width varies with travel direction. The pixel eraser retains the size from the last round black pen. A custom adapter can implement the `PenMode` overload of `LiveInk.startPen`. It receives a resolved mode. Return false for unsupported pens. Legacy adapters continue to receive Fixed and Pressure via the boolean overload.

Call `ink.setMarkerShade(SuperInkView.MarkerShade.LIGHT)` before or after selecting `PenMode.MARKER`. The other shades are `GRAY` (default) and `DARK`. Calling this setter leaves other pens and previous strokes unchanged. Check `style.tool.isMarker()` to recognize every shade in a document. The C equivalents are `INK_LIGHT_MARKER`, `INK_MARKER` and `INK_DARK_MARKER`.

An adapter can implement `LiveInk.startMarker` to support the new shades. The default method routes Gray to the original `startPen` overload and uses software for Light and Dark.

The built-in [Manta preview](manta.md#marker-visibility) draws highlights as fine dots in Android. By default it also requests a temporary technical-pen guide no wider than 3 screen pixels. For Marker, `overlayActive()` reports whether that guide is active. The app continues drawing the band when the guide is off, the displayed width is under 6 pixels or the request fails. The [picker preference](marker-guide.png) applies across editors within the app. Switching back to software restores smooth gray. Custom adapters and `snapshot` retain the original shades.

`PenMode.CALLIGRAPHY` creates `Stroke.Tool.DIRECTIONAL_CALLIGRAPHY` strokes. The existing `Stroke.Tool.CALLIGRAPHY` still renders older sheets using the elliptical nib. Use `style.tool.isCalligraphy()` to recognize either style. The native tool constants are `INK_DIRECTIONAL_CALLIGRAPHY` and `INK_CALLIGRAPHY`. The preview adapter continues to receive `PenMode.CALLIGRAPHY`.

## Geometry and preview

| Mode | On resize | Use it for |
| --- | --- | --- |
| `FIT` (default) | Center the entire document at its original aspect ratio. Ignore input in the margins. | Inspecting the full reply |
| `FIT_WIDTH` | Align the sheet at the top and scale to the padded width. Height changes reveal or hide the bottom. | Expanding a composer without moving its first line |

The document's dimensions and samples remain fixed. Without an explicit document the first positive layout creates a sheet at the padded canvas size. `document()` can return null before that layout. `pageBounds()` returns a copy in local view pixels. Use it to draw a background or margins. The [example layout](../android/reply/src/main/res/layout/reply.xml) has a separate header, toolbar and footer.

A size or scale change that alters the mapping cancels the pending gesture. During a drag, crossing the boundary ends the visible line at the edge. Re-entering starts another line there without connecting across the gap. This also applies to the erasers. The entire contact commits at lift and can be canceled or undone together in the live document. [Editable files](format.md) store the separate visible sections. A pen or eraser tip can extend beyond its center, and whole-stroke erasing removes the entire touched line, including any parts below the viewport.

Manta preview starts only when a visible, enabled, focused area is available. The host checks ancestor movement and clipping before drawing. It supplies screen coordinates and scaled diameters to `LiveInk`. Scale, rotation and translucent view transforms suspend the preview. Rectangular clipping cannot detect a floating sibling covering the sheet. Reserve an unobstructed area and disable the editor while covering it. Use a single live hardware adapter at a time. The native firmware is private and can differ between versions. Software drawing remains available.

## Edits, storage and export

- Register `setOnChange` for completed edits, undo, redo, clear and reset. Toolbar changes, redraws, document replacement and a missed whole-stroke erasure leave the host's draft alone. For direct document edits, call `ink.refresh()` and notify your storage layer yourself.
- `ink.snapshot(20)` returns a cropped opaque bitmap of **all visible document ink**, including portions outside the current viewport. A blank drawing returns null. Capture after lift. Calling it during a gesture cancels that gesture. The bitmap excludes toolbar, guides, hatching and undo history. Use it for the image shown to a recipient.
- `ink.document().snapshot()` captures an immutable editable file. It includes redo and erased content. Capture on the UI thread, then write on a worker. For per-conversation drafts see [autosave and recovery](../README.md#editable-drafts-in-another-app). Decide on retention and encryption before storing real conversations. Ink Reply keeps its draft only in memory.
- `ink.redraw()` cancels a pending gesture, clears transient overlay ink and rebuilds Android tiles without modifying history. A physical panel refresh is device-specific.
- The default limits are 262,144 samples and 8,192 operations including redo. A failed append rolls back the active operation. Handle capacity by saving and replacing the sheet. Clear retains old samples for undo. Reset discards history.

## API boundary

The [1.0.0 declaration list](api-1.0.txt) records Android public declarations and the portable [C header](../include/superink.h). Run `tools/check-api.sh` after building the release AAR. Packaging runs it automatically. For an intentional API revision, review the output of `tools/check-api.sh dist/superink.aar --print` against the previous list. The check compares declarations. The tests cover behavior and the [file versions](format.md) separately.

The public Android integration points are `InkEditor`, `PenTools`, `SuperInkView`, `InkDocument`, `InkStore`, `InkAutosave` and `LiveInk`. Keep device logic behind `LiveInk` or implement a native host with the C API. Avoid depending on the internal toolbar tree, tile representation, Java native methods or Supernote service numbers.
