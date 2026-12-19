# SuperInk

SuperInk 1.0.0 is a portable C11 handwriting library with an Android editor for the Supernote Manta (A5 X2). The Android AAR includes a bare canvas, a configurable toolbar, editable documents, local recovery and a Manta preview adapter. The canvas can fill an activity or share space with a conversation.

| Start here | What you get |
| --- | --- |
| [SuperInk Sketchpad](#try-the-sketchpad) | Named sheets, autosave, undo, pressure diagnostics and PNG export with the shared pen bar |
| [Ink Reply](#try-ink-reply) | A sample conversation with an embedded editor, a temporary draft and a local image preview |
| [Embedding guide](docs/embedding.md) | XML and Java examples, sizing, callbacks, preview lifecycle and API compatibility |
| [1.0.0 release notes](docs/releases.md) | Pen bar, editable file compatibility and test coverage |

Both apps are offline. There is no handwriting recognition, account connection or message transport. On Supernote hardware the demos request Manta preview from a private firmware service, with a software fallback. The library itself starts in software. Tests cover the host CPU and an ARM64 Android 11 emulator at 1920 × 2560. A [Manta pen test](docs/manta.md#pressure-and-fixed-width) confirmed that **Pen + Broad** varies during writing and retains the variation after lift. Display cleanup and overlay boundaries still need a [Manta check](docs/manta.md#10-device-check). Other e-paper tablets remain unverified.

## Choose a pen in either app

![Ink Reply showing Marker, Medium and Light selected](docs/pen-bar.png)

Tap a tool to write immediately. Tap **Fine**, **Medium** or **Broad** to change its width. Each app remembers the four widths separately, including custom values, and remembers the marker shade. The settings apply to future strokes.

Tap the selected tool again or the sliders above the pixel count to replace the presets with **−** and **+**. Adjust in 1 px steps, then tap **Done** to show the presets again. You can keep writing while adjusting. Hold a tool to open the [picker](docs/pens.png) with samples, favorites and the Manta marker guide option.

| Pen | Fine · Medium · Broad (sheet pixels) | How it writes |
| --- | --- | --- |
| Pencil | 3 · 6 · 11 | Uniform black line |
| Pen | 3 · 6 · 11 in Sketchpad, 3 · 6 · 15 in Ink Reply | Light pressure gives a thinner line |
| Marker | 18 · 28 · 38 | Light, Gray or Dark highlighter that leaves darker ink visible |
| Calligraphy | 6 · 11 · 24 | Pressure and direction control width. Downstrokes can be heavier than the return stroke. |

Select **Marker** to reveal **Light**, **Gray** and **Dark** beside the widths. **Gray** matches the original marker. Retracing a highlight with the same shade keeps it even.

With [Manta preview](docs/manta.md#marker-visibility), SuperInk draws highlights as fine dots. Where two bands cross, the darker shade wins. The other pens keep their fast firmware preview. The app updates the crossing as you write. **Preview reply**, PNG export and the software preview show smooth grays.

On Manta, Marker requests a thin black guide line so you can follow the nib as the highlight fills in. After lift, the app redraws the highlight to remove the line. The guide stays out of saved drawings and exports. To turn it off, hold **Marker**, uncheck [Show a thin guide line while highlighting](docs/marker-guide.png) and tap **Use pen**. Each app remembers its own choice.

**☆ Add** saves a favorite immediately. Each app remembers up to three pens with their widths and marker shades. Tap a favorite to preview it, then **Use pen** to write or **★ Remove** to forget it.

The crossed-out stroke icon erases whole strokes. The block eraser cuts pixels. Cut a gap in one line and the two visible pieces still belong to the same stroke. Touch either end with the stroke eraser to remove both. Touching only the empty gap leaves them in place. Hold either icon to see its name. Both erasers are available in the compact toolbar.

SuperInk 1.0.0 opens [editable sheets](docs/format.md) in all four existing file formats and preserves their original geometry and shades. The [release notes](docs/releases.md) explain how to distinguish this release from the earlier prototype labeled 1.0.0.

## Try Ink Reply

Run `./tools/demo-emulator.sh --reply` or install the separate app on a test device.

```sh
adb -s SERIAL install -r dist/superink-reply-debug.apk
adb -s SERIAL shell am start -n dev.superink.reply/.ReplyActivity
```

Write a [reply to the sample prompt](docs/ink-reply.png). Tap **Expand** for more room and **All tools** for Clear and Refresh ink. **Fit page** reveals the whole sheet in the white writing area. **Fit width** anchors the top and can hide ink below the viewport. **Preview reply** shows the cropped image of the whole drawing inside the conversation. Editing removes the old preview. Ink Reply keeps its draft in memory for the activity session. Use Sketchpad for work you want to keep.

In Ink Reply, **Pen + Broad** uses a 15 px maximum so everyday pen pressure produces a fuller line. **Pencil + Broad** stays at 11 px. Fine and Medium stay at 3 and 6 px. These are sheet pixels. Fitting the entire page reduces the displayed width of every stroke.

## Try the sketchpad

For a local demo run `./tools/demo-emulator.sh`. It builds from source, starts the SuperInk30 Android virtual device, installs the app and opens it. Tap **Stylus only** to use the mouse. Close the emulator window or press Ctrl+C to stop. The optional `--headless` flag runs without a window.

This workspace has an SDK and a tablet emulator under the ignored `.local/` directory. The archive excludes both. On another computer, set `ANDROID_HOME`, create an Android tablet virtual device and use `SUPERINK_AVD=YourTablet ./tools/demo-emulator.sh`. The launcher reserves emulator port 5584 and uses a separate adb server on port 5099.

With a test device or emulator ready, replace `SERIAL` with its identifier from `adb devices`. The debug APK is in the distribution archive or can be built with `tools/package.sh`.

```sh
adb -s SERIAL install -r dist/superink-sketchpad-debug.apk
adb -s SERIAL shell am start -n dev.superink.sketchpad/.SketchpadActivity
```

1. Open **Test sheet** to see pressure ramps, crossing loops, a cut through hatching, a row of dots and a lined writing area. These are editable strokes. **My sheet** returns to the original drawing and its undo history. Leaving the test sheet discards the test edits.
2. Write with a stylus. On an emulator, tap **Stylus only** to allow a mouse or finger. Tap a width to select it. **Erase stroke** leaves a striped trail and marks each touched stroke with finer diagonal hatching. Both disappear shortly after lift. Tap **Undo** once to restore the whole swipe. **Erase pixels** shows stripes only on ink being cut. Blank paper stays blank. The stripes clear on lift or after 160 ms without further movement events. The physical eraser uses the last chosen eraser mode, initially whole strokes. **New sheet** creates a separate drawing and keeps the current sheet.
3. During erasure, tap any of the four tools to resume writing at its remembered width.
   Tap the preview name in the footer to compare previews or adjust Manta options. Manta preview starts with **Pencil** and the software previews start with **Pen**. An explicit choice persists across preview changes for this session. Marker uses the C renderer, as does Calligraphy if the firmware rejects the request. Open **Stats** to check the active preview. The Android canvas comparison uses a fixed-width path for the two round black pens and the C renderer for Marker and Calligraphy.
4. In the Manta dialog, **Show dots before pen-up** requests an early Android frame for stationary taps. **Ignore pen-lift movement** prevents the release position from extending a stroke. Try unchecking it if very fast flicks end too soon. **Stats** shows the last ignored displacement, last tap timing, input delay and drawing time. These numbers do not measure the physical display.
5. Use **Export PNG** to save a cropped image with a white background. The printed guides stay out of the image. Export requires an Android document picker. The app requests no permissions.

### Save and reopen drawings

The sketchpad opens your last local sheet automatically. Start with **My sheet**, or tap **New sheet** and give it a name. The suggested name works without a keyboard. Tap **Sheets** to reopen a drawing. To delete a sheet and its recovery copy, open another sheet first and choose **Sheets → Delete…**. The test sheet remains temporary.

The header shows **Saving…**, **Saved** or **Save failed**. The sketchpad groups edits over 250 ms, requests an immediate save on pause and waits for pending saves when changing sheets. A sudden process kill can lose the current stroke and edits that have not finished saving. On startup, an incomplete or damaged latest save falls back to the previous valid copy with a recovery notice. A sheet with no readable copy is left untouched.

- **Sheets → Save a copy** writes an editable `.superink` file with the full undo and redo history. **This includes erased and cleared content.** Use **Export PNG** to share only the visible drawing.
- **Sheets → Open file** imports a copy under a new local name. Editing the imported sheet leaves the original file alone.
- Local sheets work without a file picker. Import and export use Android’s document picker. Local storage is private to this app, has no additional file encryption and is excluded from backup. Uninstalling or clearing app storage removes local sheets. Save copies elsewhere to keep them.

### Compare Manta erasers

Select **Manta preview**, leave **Use native eraser preview** unchecked and swipe **Erase stroke** across two lines on the **Test sheet**. A hatched path follows the tip. Finer hatching marks the lines selected for removal. Lift and keep the stylus near the screen. The trail and selections should disappear after 180 ms, leaving no cursor. Tap **Undo** once to restore the two lines. Try **Erase pixels** across the same lines. Pause over the second line, continue to the third, then lift. The cuts should be clean and a single **Undo** should restore all three lines.

The Manta pen still uses the firmware when writing. By default, SuperInk draws the eraser trail itself so that a firmware preview cannot obscure the stripes. **Use native eraser preview** adds the firmware eraser for comparison. **Stats** reports which eraser is active. Try switching directly back to **Pen** or **Pencil** after a swipe.

### Try pressure sensitivity

With **Manta preview** selected, tap **Pen** and **Broad**. Draw one slow line from light to firm to light. Watch it during contact and after lift. Open **Stats** before switching pens and check **Last stroke pressure**. The first number is the lowest accepted pen pressure and the second is the highest. The readings include batched samples and exclude the release position.

Repeat with **Pencil** and **Broad**. In the document, Broad stays at 11 sheet pixels for Pencil and varies from 3.3 to 11 for Pen. **Document tip** shows the diameter range calculated from the last stylus contact. The firmware controls the live shape. Compare the two lines in an exported PNG if the panel appears to change after lift. **Stats → Refresh ink** discards temporary visuals and rebuilds the tiles from the committed document.

### Check the fixed pen

On **Test sheet**, select **Manta preview**, **Pencil** and **Broad**. Draw beside the Broad reference line in **04 Try your pen**. Write lightly, press harder and pause. Compare the first and last words before opening **Stats** and again after **Done**. Opening the dialog asks the firmware to release its temporary ink. The reference lines stay out of exports.

**Stats** counts fixed-width strokes by size and pressure-sensitive strokes separately. The counts come from undo history since the last clear, including erased strokes. The test sheet starts with 42 pressure-sensitive examples. If the words look uneven despite all new strokes being recorded as Broad, try **Clear preview after a pause** in the Manta dialog. This requests a single overlay clear after 700 ms of inactivity. It starts off because the screen may flash. See [Manta width checks](docs/manta.md#uneven-line-widths).

## Build and test on a computer

Use a C11 compiler, Make and the standard math library. The JNI tests require a JDK. Set `JAVA_HOME` if the script cannot locate it.

```sh
make                   # build/libsuperink.a
make test              # clipping, editing, history, capacity, blits and pixel replay
make sanitize          # AddressSanitizer and UndefinedBehaviorSanitizer
make test-jni          # Java bridge, simulated firmware transactions and build/ink-proof.png
make bench             # 500 synthetic strokes on a 1920 × 2560 sheet
```

The benchmark times 256,000 pen samples, a 100-sample stroke erasure and their respective undo operations on the host CPU. It requests a fresh raster after every sample and then repeats the erasure with four samples per frame. It excludes Android input dispatch, texture uploads, display refresh and physical pen latency.

## Build Android

The checked-in wrapper uses Gradle 9.8.2. The verified build used JDK 23, Android platform 35, Build Tools 36.0.0 and NDK 28.2.13676358. Set `ANDROID_HOME` or add `sdk.dir` to `local.properties`. The first build downloads dependencies. The AAR includes arm64-v8a and x86_64 libraries for API 27 and later.

```sh
./gradlew :superink:assembleRelease :sketchpad:assembleDebug :reply:assembleDebug
./gradlew :superink:lintRelease :sketchpad:lintDebug :reply:lintDebug
tools/package.sh       # uses Python 3 to bundle sources, release AAR, both debug APKs and ink proof
tools/check-api.sh     # check the packaged declarations against docs/api-1.0.txt
```

The default app builds depend on the Android library module. The packaging script checks the AAR's public API and builds both apps against the standalone `dist/superink.aar`. Android requires a matching signing key for in-place updates. Debug keys stay local.

### Emulator checks

Start a tablet Android emulator with an unlocked screen. Add the SDK's `platform-tools` to your path. Substitute its serial below. These checks replace both demos and their test packages on the selected emulator. Sketchpad tests use an isolated directory. The script refuses physical devices.

If you started the emulator with the demo launcher, run `export ANDROID_ADB_SERVER_PORT=5099` in your second terminal. In this workspace use `export PATH="$PWD/.local/sdk/platform-tools:$PATH"` there as well.

```sh
tools/test-emulator.sh emulator-5584
# To check the release AAR after packaging
ORG_GRADLE_PROJECT_superinkAar="$PWD/dist/superink.aar" tools/test-emulator.sh emulator-5584
```

The Android instrumentation exercises startup with a simulated Manta service, batched pressure samples, palm rejection, explicit cancellation, recovery after missing pen-up, tile boundaries, PNG round trips, both hatched erasers, cleanup while hovering, preview fallback, focus loss, fixed-width replay, autosaving while a temporary sheet is visible and editing after an activity restart. A simulated overlay covers the lifecycle logic without claiming hardware support.

## Embed in an Android app

For a complete editor, see the [InkEditor guide](docs/embedding.md) and the [Ink Reply layout](android/reply/src/main/res/layout/reply.xml). To supply all of your own controls, start with the bare view below.

Copy the AAR into the app's `libs` directory and add `implementation files('libs/superink.aar')` under `dependencies` in the module's Groovy build file. Use the view on the UI thread.

```java
import dev.superink.InkDocument;
import dev.superink.SuperInkView;

// In Activity.onCreate
SuperInkView sheet = new SuperInkView(this);
sheet.setPenWidth(6);
sheet.setOnChange(() -> {
    InkDocument doc = sheet.document();
    boolean canUndo = doc.count() > 0;
    boolean canRedo = doc.canRedo();
    // Update the host controls here.
});
setContentView(sheet);
```

The document is created at first layout. `sheet.snapshot(24)` returns an opaque cropped bitmap with up to 24 pixels of margin, or null for an empty sheet. `doc.stroke(index)` copies the tool, diameter and packed x, y, pressure and elapsed milliseconds for one operation. `doc.strokeStyle(index)` reads just the tool and diameter. All four pens preserve pressure samples. Account for both eraser tools and clear commands before passing strokes to a recognizer.

The library view starts with the C renderer. A host app can call `sheet.setMantaPreview(true)` before layout. The firmware request waits for the view to be visible, focused and laid out. The return value reports whether the overlay is active at the time of the call.

Use `sheet.setPenMode(SuperInkView.PenMode.PRESSURE)` for a variable width or `PenMode.FIXED` for uniform lines. `PenMode.AUTO` is the default. It takes the adapter's `fixedWidth()` value when you call `sheet.setLiveInk(adapter)` and uses pressure for software. Explicit choices survive adapter changes. `sheet.isFixedWidthPen()` reports the selected style even if `sheet.overlayActive()` becomes false. The observer's `penPressure(min, max)` reports the raw contact range on each committed stylus stroke.

Implement the `PenMode` overload of `LiveInk.startPen` to handle all four styles. Older adapters continue to receive round pen requests through the boolean overload. For displays that retain temporary ink, `sheet.setOverlayIdleClearMillis(700)` enables delayed cleanup. The default is zero, which disables the timer.

Use `sheet.setEraserMode(SuperInkView.EraserMode.STROKE)` followed by `sheet.setEraser(true)` to enable whole-stroke erasing. The view defaults to `PIXEL` for compatibility. Call `sheet.setEraser(false)` to return to writing. Hatching begins on contact and stays out of the document and exported PNG. Hover alone draws nothing. A stroke eraser that misses preserves the redo history.

The pixel eraser hatches only the removed ink. Its preview clears on lift or after 160 ms without another move event. The stroke eraser keeps the trail visible for 180 ms after lift and clears it after 650 ms without movement if lift never arrives. A pause leaves the gesture open. Set `sheet.setStrokeEraseHoldMillis(0)` to show the trail only during the drag, or use a positive delay in milliseconds. The document commits immediately on lift, so starting another edit, undoing or exporting works during that interval.

Device adapters can implement `LiveInk.startEraser` for the moving trail. Its diameter is in physical display pixels. The default returns false, which releases the overlay for erasure only. `sheet.eraserOverlay()` reports the active eraser mode or null. Starting with 0.5.1, call `sheet.setNativeEraserPreview(true)` to opt in to the firmware eraser. The writing adapter can be used independently.

Both Manta pens have an optional early Android redraw for dots. Call `sheet.setEarlyDotPreview(false)` to disable it. The optional observer callback `dot(finishMillis, earlyDrawMillis)` reports milliseconds from the pen-down event to tap completion and to the first Android draw during contact. A draw time of −1 means no such frame was observed. A very quick tap can finish before the scheduled frame.

The Manta stylus path ignores release coordinates by default. The filter preserves the initial contact, historical samples with pressure, and light-pressure moves. After positive pressure, zero-pressure movement is excluded. To accept all samples, call `sheet.setPenLiftFilter(false)` before the next stroke. The observer's `penLift(distance)` reports the distance from the last accepted point to the discarded release in sheet pixels.

Call `sheet.refresh()` after editing a document directly. Only one view should consume a document's dirty region. Supply your own `InkDocument` with `setDocument` to change sheet size or storage limits. The default budget is 262,144 points and 8,192 operations. Exceeding it rolls back the active stroke. Export and start a new sheet to reclaim capacity. An undoable clear retains the old samples.

### Editable drafts in another app

`sheet.document().snapshot()` captures an immutable editable file. `sheet.snapshot(margin)` creates a cropped bitmap for sharing. To load one file, use `InkDocument.read(inputStream)` on a worker and hand the decoded document to `sheet.setDocument(doc)` on the UI thread.

For local drafts, create a single `InkStore` per directory and serialize its work on one background executor. After loading a draft, bind autosave on the UI thread. Use a distinct opaque key per conversation and keep the drawing view disabled until the load has completed.

```java
// store = new InkStore(new File(getNoBackupFilesDir(), "drafts"));
// io = Executors.newSingleThreadExecutor();
// On the worker, store.load(key) returns null, or a Loaded object with
// document and recovered fields. Handle IOException before enabling editing.
InkAutosave saver = new InkAutosave(store, key, io, state -> {
    // Surface SAVED, SAVING or FAILED in the host UI.
});
sheet.setOnChange(() -> saver.changed(sheet.document()));
// In onPause, call saver.flush(). Before switching drafts, stop input and
// call saver.flush(ok -> { ... }). Switch only on success.
```

The [sketchpad implementation](android/sketchpad/src/main/java/dev/superink/sketchpad/Sheets.java) shows how to reopen, import and recover a sheet. The file store uses the default Android read limits of 16,777,216 pixels, 262,144 points and 8,192 operations. Choose a separate storage policy for sensitive messages.

## Native hosts

The [editable format](docs/format.md) is shared by C and Android. Use `ink_encoded_size` and `ink_encode` to capture a file. Check `ink_file_header` and enforce allocation limits, then call `ink_decode` with a fresh canvas sized for the sheet and its history.

```c
#include <stdlib.h>
#include "superink.h"

int draw(void) {
    size_t n = ink_bytes(800, 600, 32768, 1024);
    void *memory = malloc(n);
    ink_canvas *sheet = ink_init(memory, n, 800, 600, 32768, 1024);
    if (!sheet || !ink_begin(sheet, INK_PEN, 6, (ink_point){50, 100, .4f, 0})
               || !ink_append(sheet, (ink_point){300, 150, 1, 85})
               || !ink_commit(sheet)) {
        free(memory);
        return 1;
    }
    // ink_pixels(sheet) is a borrowed 800 × 600 grayscale buffer.
    // ink_take_dirty(sheet, &rect) consumes the changed area.
    free(memory);
    return 0;
}
```

[superink.h](include/superink.h) defines the portable API. A caller-owned allocation holds pixels, operations and samples. The engine allocates no additional memory while drawing. A pending stroke sits after any redo data so cancel preserves the old branch. Undo reconstructs the affected rectangle from intersecting edits since the last clear. Undoing a clear rebuilds the full page. Reset logically discards history and leaves the storage allocated.

For a new host, map the device's input into page pixels and normalized pressure. Consume `ink_take_dirty` once per frame and use `ink_copy_pixels` with your destination stride, byte capacity and preferred format (gray, alpha or opaque RGBA). The host owns orientation, refresh scheduling and device-specific display controls. An Android device can reuse the existing view or supply a [LiveInk adapter](android/superink/src/main/java/dev/superink/LiveInk.java) for an independent pen overlay. A native host can use the C API without a JVM. The [engineering notes](docs/manta.md) explain which parts depend on Supernote firmware.
