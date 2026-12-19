# Manta engineering notes

SuperInk keeps the document separate from the live display. A physical overlay can disappear on refresh or stay out of screenshots. The C renderer keeps a complete copy for editing, redraw and export regardless of preview mode.

| Mode | During pen contact | After pen-up |
| --- | --- | --- |
| C renderer (library default) | Fixed or pressure-sensitive segments with 8-bit coverage | Same pixels |
| Android canvas | Fixed-width Android Path | C pixels replace the path |
| Manta preview (Supernote sketchpad default) | Requests Needle-Point, Ink or Calligraphy. SuperInk draws Marker with an optional firmware guide | C pixels use the selected pen |

In 0.5.2 the sketchpad selects Manta preview when Android reports Supernote as the manufacturer or brand. The tested Manta reports “Supernote Nomad” as its model. The activity selects the adapter before layout, and the view requests the pen once it has focus and visible drawing bounds. A missing service or failed request switches the footer to **C renderer** and retains the selected pen style. Software choices made in the footer survive focus changes. A fresh launch uses the device default. Native eraser preview stays off by default.

In a first Manta test of 0.2, the firmware preview felt close to Notes, but lines appeared to thin during redraw. The technical pen requested a fixed diameter while the saved pen used 30–100% of that diameter according to pressure. In 0.3 the firmware path records a fixed-width stroke and retains raw pressure for later use. The firmware's exact physical width still needs comparison. With **Pressure**, the Android canvas option continues to taper on redraw. An overlay request that succeeds silently without showing a live stroke will still leave C ink at pen-up. Choose **C renderer** in that case.

## Pressure and fixed width

The current toolbar calls the fixed-width tool **Pencil** and the pressure-sensitive tool **Pen**. Earlier test reports use Fixed and Pressure. Version numbers in the test history refer to [development builds](releases.md#development-history) from before the release numbering reset. The firmware requests are unchanged.

In 0.4.4 a Manta tester reported stable Broad strokes and no visible pressure response. Both the firmware request and the document used a fixed pen. Version 0.5.0 keeps that default for Manta and adds a **Pressure** button. Selecting either pen explicitly overrides preview defaults for the session.

**Manta A5 X2, 19 December 2026 — passed.** With **Pressure** and **Broad** selected, the tester reported that a light → firm → light stroke varied in width during writing and kept that variation after lift. The app version and numeric pressure range were unconfirmed. This visual check leaves the exact firmware pressure curve unmeasured.

[Supernote's pen guide](https://support.supernote.com/en_US/Tools-Features/introduction-to-the-toolbar) describes the pressure-sensitive Ink Pen and constant-width Needle-Point Pen. SuperInk uses the [community tool mapping](https://github.com/plateaukao/supernote_draw/blob/187fdc5f2305/app/src/main/java/com/example/supernotedraw/SupernoteInk.kt#L32-L46) to request one of these pens. The firmware handles live input. No Binder calls are needed for individual pressure samples.

For **Pressure**, the C renderer clamps pressure to 0–1 and uses `diameter × (0.30 + 0.70 × pressure)` at each point. Both pens retain pressure samples and share the Manta dot and lift handling. If a light-to-firm stroke looks uniform, check **Stats** for the selected pen, preview and **Last stroke pressure** before switching tools. A narrow pressure range can limit width variation. If only the live stroke looks uniform, compare it with the exported PNG to isolate the preview.

The emulator feeds a batched pressure ramp into the view and checks the firmware request, thin and thick cross-sections, neighboring fixed Broad line, eraser undo, focus changes and software fallback.

### Additional pens

In the 1.0.x Manta trial, the tester rated writing on par with Supernote Notes or better, particularly liked the eraser and wanted more choice of pens. This is a subjective comparison. The eraser behavior is a useful baseline for testing new pens.

The [Supernote toolbar guide](https://support.supernote.com/en_US/Tools-Features/introduction-to-the-toolbar) describes Marker. Supernote describes [Calligraphy](https://supernote.com/blogs/supernote-blog/inkhub-for-sharing-resources-new-calligraphy-pen-for-expressive-handwriting) as responsive to direction and pressure. SuperInk 1.1 requests both using the [community firmware mapping](https://github.com/plateaukao/supernote_draw/blob/187fdc5f2305/app/src/main/java/com/example/supernotedraw/SupernoteInk.kt#L32-L53). The [example sizes](https://github.com/plateaukao/supernote_draw/blob/187fdc5f2305/app/src/main/java/com/example/supernotedraw/MainActivity.kt#L19-L29) include a fixed 3800-unit marker. SuperInk requests scaled diameters for all styles. Firmware might ignore marker sizes or apply its own writing posture. The [saved nib geometry](format.md) is a portable approximation. Only the requests have been verified with a simulated service.

SuperInk 1.2 pairs the [three firmware gray values](https://github.com/plateaukao/supernote_draw/blob/187fdc5f2305/app/src/main/java/com/example/supernotedraw/SupernoteInk.kt#L48-L53) with the [example client’s display grays](https://github.com/plateaukao/supernote_draw/blob/187fdc5f2305/app/src/main/java/com/example/supernotedraw/MainActivity.kt#L270-L276). The emulator verifies the requests and the exported shades. For the physical check, highlight one black word with each shade at the same width. Compare the three bands during contact, after lift and after a manual refresh. Check that the black word stays legible.

For each new pen, compare a dot, a light-to-firm line and a loop with strokes in several directions during contact, after lift, after refresh and in a reopened sheet and PNG. Check both erasers at the edges of wide strokes and undo each pass. A live-only change can disappear when the C renderer redraws the page.

### Marker visibility

On Ink Reply 1.3.0, a tester saw little or no Light Marker ink until lift. Writing across a highlight made it flicker before it returned in full. An accepted firmware request suppressed nearly all Android tile uploads during contact. A temporary change in how the panel presents gray could explain the flicker. The firmware does not report when a stroke becomes visible.

In 1.3.1, the Manta adapter requested the selected firmware marker while the app drew the same stroke as dots. A tester still saw highlights flicker or disappear under another marker or a pen. A renderer test also found that some partially covered pen edges replaced existing black dots with gray, and some edges disappeared in the white gaps. That pixel-level defect alone does not explain an entire band disappearing.

In 1.3.2, selecting Marker released the firmware drawing area. SuperInk alone drew the swipe. A Manta tester confirmed that the overlapping bands and blanking were fixed, but had trouble tracking the tip because the highlight appeared late. Fixed, Pressure and Calligraphy still use the firmware. From the first crossing of a highlight until lift, the view also draws the pending stroke in the app.

In 1.3.3, the same app renderer draws the highlight. The Manta adapter also asks the firmware for a temporary black technical pen (type 10) to show the center of the swipe. The guide width is the smaller of 3 physical pixels and a quarter of the displayed marker width. Below 6 pixels, or if the request fails, the app continues without a guide. No firmware command is sent per sample. The [picker](marker-guide.png) offers a per-app comparison with the guide disabled.

In 1.3.3 a Manta tester found the guide helpful but saw it linger until the next contact. Undo was already available, confirming that the editor had committed the highlight. The view requested a firmware clear on the next animation frame. If Android had already drawn the entire band during the swipe, the app could submit identical pixels before and after the clear.

In 1.3.4 the view records the accepted points in the existing preview path, including breaks at the edge of the pad. The firmware still tracks the nib during contact. On lift the app briefly draws the matching centerline over the highlight. After 32 ms it requests a firmware clear on an animation frame and redraws the underlying pixels. The delay gives the first frame time to appear. Actual panel timing needs physical verification. A new contact drops the Android line immediately and defers the firmware clear until lift. Switching to another pen or a native eraser clears the guide first. The temporary path stays out of tiles, history and exports.

Android reserves a second grayscale plane for display. In Manta preview the view prepares it when selecting Marker. Replay and direct document edits can also initialize it. Ordered dithering converts each marker sample into sheet-aligned 2 × 2 dots before combining it with the existing display pixels. Light, Gray and Dark have 4, 8 and 10 black dots out of 16. A black pen darkens the gaps without lightening existing dots. Undo, replay and pixel cuts update both planes. Eraser hit tests, reply previews and PNGs use the original smooth shades of 192, 128 and 96.

The native tests cross each marker with all three markers and all three black pens, checking every pixel in both orders. The Ink Reply emulator test checks the live crossing, lift, undo, pixel cuts and smooth export against a simulated service. The emulator cannot reproduce panel refresh or measure physical latency.

For a Manta check in Ink Reply, choose **Marker → Light → Broad**. Draw one long horizontal band, lift and leave the pad untouched for a second. The guide should disappear on its own while the highlight stays visible. Then draw two quick loops and cross the band with Dark and Pencil. Check for flashes or lingering lines. Tap **Preview reply** to check the smooth image. Repeat with the guide off.

### Calligraphy calibration

On the Manta, the firmware shows pen 15 during contact. SuperInk then draws its own saved stroke. The adapter receives no outline from that request. In 1.2 a tester saw intermittent changes in shape and thickness at this handoff and preferred the live line. A second loop looked stable on the same build.

The original elliptical tip gives the same width when a line is traversed in reverse at the same pressure. The [Manta samples](https://github.com/philips/supernote-typescript/blob/b7bd37316115890b77e6dffaaa2657e427a3794b/tests/input/caligraphy-n5-20260016-widths-erase.note) show different widths. The 1.3 renderer uses the signed direction and pressure of each segment. Older strokes retain the previous geometry so a new pen cannot change old erasures or exported drawings.

The [comparison tool](../tools/compare-calligraphy.py) reads centerlines, pressure and stored outlines using the [public format description](https://github.com/philips/supernote-typescript/blob/b7bd37316115890b77e6dffaaa2657e427a3794b/plans/vector-format-spec.md#point_contour--decoded-the-devices-own-rendered-outline). It normalizes pressure to 0–1 with the Manta's 4095 maximum. It measures the nearest pair of outline crossings on a normal to the centerline and integrates rendered coverage along the same normal at 1/8-pixel intervals. Duplicate paths, nearly stationary samples and ambiguous intersections are filtered. The sections are correlated samples along strokes.

| Fixture | Sections | Mean absolute width error, 1.2 | Mean absolute width error, 1.3 |
| --- | ---: | ---: | ---: |
| [Widths and erasures](https://github.com/philips/supernote-typescript/blob/b7bd37316115890b77e6dffaaa2657e427a3794b/tests/input/caligraphy-n5-20260016-widths-erase.note), used for tuning | 8,110 | 0.890 px | 0.372 px |
| [Isolated tools](https://github.com/philips/supernote-typescript/blob/b7bd37316115890b77e6dffaaa2657e427a3794b/tests/input/stroke-n5-20260016-isolation-tools-colors-widths.note), one independent Calligraphy stroke | 188 | 1.759 px | 0.350 px |

These are saved Notes outlines at 6, 9 and 12 px. The 24 px Broad preset extrapolates the same proportions. Physical preview behavior, writing posture and differences between firmware releases remain unmeasured. To check a Manta, write a tall clockwise loop, a horizontal crossbar and the reverse loop at similar pressure. Compare during contact, after lift and after refresh.

To reproduce, download the two linked test files from the pinned revision and use Python with NumPy and SciPy on a host with a C compiler. These dependencies are only for this comparison.

```sh
python3 tools/compare-calligraphy.py caligraphy-n5-20260016-widths-erase.note stroke-n5-20260016-isolation-tools-colors-widths.note
```

## Uneven line widths

On a Manta running 0.4.0 one word appeared broad while earlier ink looked closer to medium. Two effects can produce different widths on the same page.

* **A different pen at contact.** Through 0.4.1, the app selected the pressure pen whenever the preview was inactive at pen-down. In an emulator test, losing the preview midway through a page changed the next stroke from fixed to pressure-sensitive while the nominal diameter remained 11 px. At 0.08 pressure, that produces about 3.9 px of ink. This affects new strokes only. The test simulates a service failure. It does not show whether one happened on the tablet.
* **A different image after refresh.** A word can still have the firmware's temporary ink on top of it while other words show the page underneath. Opening **Stats** releases the overlay and **Done** requests it again. A word that changes appearance at that point, with consistent widths in the exported PNG, suggests a display issue. Actual firmware pen width and refresh behavior need physical measurements.

In 0.4.2 the view keeps the selected pen style through suspension and software fallback. Fine, Medium and Broad use diameters of 3, 6 and 11 sheet pixels. In automatic mode, choosing a software preview restores pressure-sensitive strokes. Existing strokes keep their original style. **Stats** reads the tool and diameter from document history without copying handwriting samples. Undo and clear affect the counts. Resetting timing statistics leaves the history intact.

The emulator test draws 32 horizontal Broad lines at alternating pressures, toggles erasure, releases and resumes focus, then disconnects a simulated preview halfway through. It checks the 11-pixel cross-sections in the Android tiles and export bitmap and compares the full image after clear and undo.

**Clear preview after a pause** is an optional experiment. After the view draws the committed ink, a 700 ms timer requests a single overlay clear and view redraw. A new stroke cancels the timer, as do release and explicit overlay cleanup. This uses the same buffer operation as undo. It may cause a visible flash or reveal that the firmware width differs from the document width. It never edits the document. Leave it off if the panel already settles cleanly.

## Dots during handwriting

On a Manta running 0.3, the fixed-width change appeared to work. A quick dot over the “i” in “nice” sometimes appeared only after the word was finished. The C core rasterizes a dot on pen-down, but the original overlay path normally scheduled the next Android redraw on pen-up. The observation alone cannot tell us when the firmware presented that frame.

Version 0.3.1 requests one early Android frame if a fixed-width pen stays near its starting position. The callback runs on the first animation frame available after a 12 ms grace period. Moving farther than the pen radius or 3 page pixels, whichever is larger, cancels the request. The check includes batched movement samples. A quick lift uses the ordinary commit path. An early frame reads the pending stroke without adding samples, committing it or clearing the firmware overlay.

To compare, enable **Show dots before pen-up** in the Manta dialog. Make a single tap and pause, then write “nice” and dot the “i” before writing “ce”. Open **Stats**. Repeat with the option off. The last tap's Android draw time measures when the view drew the pending dot, or the first view draw after lift if contact ended too quickly. A delayed visible dot despite an early frame suggests a later display update. Also check for flicker on regular letters.

## Pen-lift hooks

In an emulator test on 0.4.0, a straight stroke followed by an up event displaced 8 pixels right and 11 pixels down grew a full-width hook at redraw. That reproduces a possible cause of the reported extra marks. The actual digitizer samples on the Manta may differ.

In 0.4.1 **Ignore pen-lift movement** keeps the initial dot and ends the fixed-width pen at the last accepted contact. The current coordinates on stylus up and pointer up are excluded. Zero-pressure moves are dropped once the pen has reported positive pressure. Pens that report zero throughout a stroke still draw. All positive-pressure moves pass through, including light intentional curves. This does not change the firmware overlay, erasers or finger input.

Draw short straight lines and lift sideways. Compare with drawn hooks, fast flicks and single dots. In **Stats**, **Last lift** is the distance from the last accepted pen point to the release coordinate. The value includes both axes and is in sheet pixels. A fast flick with its only movement reported on release may become a dot. To compare with the old behavior, turn off **Ignore pen-lift movement**. A mark visible only on the panel and absent from a PNG may come from the temporary overlay.

## Eraser behavior

In 0.5.0 a Manta tester saw a lingering eraser icon after lift. Hover events could draw the ring and ticks again. In 0.5.1 both erasers drew a round-ended path of diagonal stripes on contact. Hover can finish an interrupted stroke and switch the tool without painting. The pattern repeats every 10 sheet pixels with four black pixels per row. Its phase stays fixed to the page so retracing cannot fill the gaps.

**Erase stroke** uses a 22-pixel path. Fine hatching on selected lines uses `INK_ALPHA8_ERASE_HATCH`. Both patterns stay visible for 180 ms after lift unless another edit starts sooner. Only document pixels reach PNG export and undo history.

On 0.5.1 a tester reported **Erase pixels** stripes that survived a screen refresh. The exact device cause is unconfirmed. In 0.5.3 this tool still cuts a 30- or 33-pixel swath, but the preview uses `INK_ALPHA8_ERASE_HATCH` only on ink removed by that cut. It adds no dark pixels on blank paper. On lift the view restores the affected tile regions directly from the document. Cancellation restores the prior drawing.

If neither lift nor hover arrives, 160 ms without a movement event clears the temporary stripes. This timer affects only the display. Continuing the swipe starts a new preview from the current pixels in the same edit. Emulator tests check for darkening on blank paper, retracing across tile boundaries, cancellation, missing lift and hover, pause and resume, a pixel-for-pixel match against the committed image and one-step undo.

The whole-stroke path updates on each display frame. The core tests every input sample and skips history searches on blank paper. The first frame displays any selected lines immediately. As the swipe continues, the view groups whole-stroke tile updates over 48 ms, including when the tip comes to rest. On lift it cancels any queued selection update, commits immediately and refreshes the final selection. Cancellation and focus loss also remove the queued update. This keeps full-stroke raster work off most frames of a long swipe. Run `make bench` to compare C costs at 1, 4 and 16 samples per selection update. Physical tracking latency still needs measurement.

### Optional firmware eraser

**Use native eraser preview** starts off in 0.5.1. In the default mode SuperInk releases the firmware overlay during erasure so it cannot hide the hatching. Returning to the writing tip restores the selected pen. With the option enabled, SuperInk also requests a native Manta eraser for both toolbar erasers and the physical eraser tip. Hover can switch the tool ahead of contact. The view waits for the writing tip to return before requesting black ink again, since hover exit can immediately precede eraser contact. Contact works without hover.

The [community Binder client](https://github.com/plateaukao/supernote_draw/blob/187fdc5f2305/app/src/main/java/com/example/supernotedraw/SupernoteInk.kt#L124-L129) uses type 1 for a freehand eraser and type 3 for rectangular selection. Both SuperInk tools sweep a round tip. We use type 1 and color 255 for both. The requested width follows the existing pen conversion of 100 units per display pixel. At 1:1 scale, **Erase stroke** sends 2200 and **Erase pixels** sends 3000 or 3300 depending on pen size. The visual diameter and pattern still need checking on Manta.

If the firmware accepts the request, SuperInk continues drawing its hatched path and schedules a firmware buffer clear after the committed frame. Only the stroke eraser waits for the extra hold interval. A new swipe cancels the pending clear. Returning to the pen first clears outstanding eraser feedback so a timer cannot wipe new handwriting. The buffer clear may cause a flash. A rejected request leaves just the app's hatched trail.

To compare the two paths, swipe diagonally across two pressure ramps, reverse direction and lift. Check that the stripes keep up and untouched ramps stay solid. Hover after lifting and check for leftover marks. Tap **Undo** once to restore both ramps. Repeat with **Use native eraser preview** on. Compare lag, hatching and flashes.

The stroke eraser checks the entire path between samples in 64 × 64 pixel blocks. It checks marks in reverse order, skipping earlier deletions and accounting for gaps made by pixel erasers. It only removes directly touched strokes. Other lines crossing those strokes elsewhere remain. The core rebuilds affected bounds during the drag, records all deletions as a single operation on lift, and restores the previous drawing on cancellation. On the test sheet the loops are a single continuous stroke, so touching one loop removes the whole row. The four pressure ramps are separate strokes.

## What the software tests establish

The host suite checks exact pixel restoration, command history, region bounds, copy strides, clipping and rollback. A simulated transport checks the order and contents of the firmware requests, repeated configuration, service loss, failures during setup and release after partial setup. The Android 11 emulator exercised actual ARM64 JNI, Android bitmap uploads and the view lifecycle. We compared the final bitmaps from C, Android Path and a simulated overlay. The firmware service was absent on the emulator, so we could verify fallback.

An in-process Binder in the emulator accepts or rejects actual parcels from the Manta adapter. Tests check the tool, owner, color, scaled width, input switching, hover, cleanup, undo and fallback. The emulator cannot verify firmware compatibility, pressure calibration, true pen lag, physical palm rejection, panel flashes, ghosting or whether the overlay stays inside the requested area.

## Design and source notes

- **Input.** Android's [stylus guidance](https://developer.android.com/develop/ui/views/touch-and-input/stylus-input/advanced-stylus-features) and [input compatibility guide](https://developer.android.com/develop/ui/compose/touch-input/input-compatibility-on-large-screens) informed the use of pointer IDs, event history, unbuffered dispatch and cancellation. SuperInk ignores fingers by default, gives a pen priority over a finger, and rolls back explicit cancels. [inkread's controller](https://github.com/j-raghavan/inkread/blob/a8d15d9e9dd1/app/src/main/java/dev/jraghavan/inkread/StylusInkController.kt) documents missing pen-up events. The view can commit a pending pen stroke on stylus hover or a fresh pen-down. A pause alone never ends contact.
- **Live ink.** The [Léamh Manta report](https://github.com/afluffywaffle/layuv/blob/99d3b4b0d4a4/leamh_tracker.md) and [DrawPath client](https://github.com/afluffywaffle/layuv/blob/99d3b4b0d4a4/android_native/app/src/main/kotlin/com/afluffywaffle/layuv/reader/DrawPathClient.kt) describe independent stylus input and temporary firmware marks. Some flag observations were made on Nomad. The exact combination used by SuperInk needs confirmation on Manta.
- **Protocol.** [supernote_draw](https://github.com/plateaukao/supernote_draw/blob/187fdc5f2305/app/src/main/java/com/example/supernotedraw/SupernoteInk.kt) and [inkread's firmware client](https://github.com/j-raghavan/inkread/blob/a8d15d9e9dd1/app/src/main/java/dev/jraghavan/inkread/eink/SupernoteInk.kt) describe the service names, pen constants, buffer clear and release. SuperInk's optional adapter uses Android Binder and no vendor libraries. Private API restrictions or firmware changes could break it.
- **Redraw.** The Android view coalesces pending changes per draw, copies only dirty subrectangles into 256 × 256 alpha tiles and draws the tiles over the host's background. This reduces app-side transfer work. [inkread's refresh notes](https://github.com/j-raghavan/inkread/blob/a8d15d9e9dd1/docs/EINK-LIMITS.md) explain why an app's dirty region cannot guarantee a matching physical panel refresh. SuperInk leaves global display settings alone.
- **Alternate approach.** [AnimInk's performance notes](https://github.com/YoramDevGH/AnimInk/blob/7d85a555bb24/docs/PERFORMANCE_RESEARCH.md) and [PngNoteSN's canvas](https://github.com/Karino2DIYApp/PngNoteSN/blob/f1b22e9128c6/app/src/main/java/io/github/karino2/supernote/EinkPenCanvas.kt) discuss a transient bitmap writer. That route would need its own adapter and physical tests. Running both writers together would complicate pen ownership and duplicate marks.

### Firmware request sequence

[DrawPathSession](../android/superink/src/main/java/dev/superink/DrawPathSession.java) handles configuration independently from [MantaPreview](../android/superink/src/main/java/dev/superink/MantaPreview.java), the Android transport. A foreground, focused, visible view with the Manta adapter selected looks up `service_myservice` or `service.myservice`. Each transaction includes the interface token and app package.

1. Reset with area command 1 and the 18888 sentinel.
2. Send command 2 with the tool type, scaled diameter in hundredths of a pixel and color. Fixed (10), Pressure (16) and Calligraphy (15) request black (0). Through 1.3.1, Marker (11) requested Light (254), Gray (−102) or Dark (−101). The freehand eraser uses type 1 and 255.
3. Request a single writable area using command 1, screen-space left, top, width and height, and flag 1.
4. Clear stale overlay pixels after an undo, cancellation or sheet switch using command 6 with fields 255 and 0. On release, also send the 19999 disable sentinel.

With the same writable bounds, changing tool or diameter only needs command 2. The adapter releases on loss of focus, hiding, disabling, detaching or switching to software erasure. It can detect a missing service or failed transaction. A successful Binder response only indicates that the request was sent. It gives no proof about the displayed pixels. Version 1.0 rechecks the clipped area after host movement and suspends the overlay under rotation or scaling of the view. Keep the area unobstructed. Verify the physical boundary on each firmware before relying on an embedded preview.

## 1.0 device check

1. In Sketchpad, select **Pen** and **Broad**. Draw a light → firm → light line. In **Stats**, compare **Last stroke pressure** with **Document tip**. A full input range should yield about 3.3–11 px. Repeat with **Pencil** and **Broad** and expect 11 px throughout. Compare the stroke before lift, after lift and after **Refresh ink**. The calculated widths describe document ink. The live firmware curve can differ.
2. Cross two lines with **Erase stroke** and pause. The stripes disappear after 650 ms of stationary input, or 180 ms after an ordinary lift. Continue through a third line and lift. A single undo should restore the swipe. Repeat with **Erase pixels**, which clears the preview after 160 ms of inactivity or immediately after lift. If marks linger, compare **Refresh ink** and an exported PNG.
3. In **Ink Reply**, write at each edge, then use **Expand**, **Fit page**, **Fit width** and **Collapse**. The white page should accept writing and the gray margins and controls should stay clean. Check **Preview reply** for a complete image, including the bottom of the expanded sheet. Switch apps and verify that the preview releases.

## Physical test plan for later

Record the Manta firmware version, pen, orientation, display settings and APK version. Use a disposable drawing.

1. In Supernote Notes, draw short taps, fast loops, long diagonals and light-to-heavy lines. Rest your palm near the bottom edge.
2. Open **Test sheet** in SuperInk. Check that the pressure ramps grow smoothly, the loops meet cleanly and the cut through the hatching stays white. Use the lines to repeat the same gestures. Compare the three previews in the table above at the same width. Check that **Manta preview** is already selected on launch. Switch to **C renderer** and open and close **Stats** to check that it stays selected.
3. Record missed dots, jumps at pen-up, unwanted flashes and ghosting. Cross the writing-area boundary. No ink should appear on the controls. Open **Stats** to record sample counts and Android timings. The distributions cover the latest 1,024 events or frames. Input delay is measured from the latest event timestamp to the view's input callback. Draw time covers the view's drawing calls.
4. Select **Erase stroke**, swipe across two pressure ramps and tap **Undo** once. Both should return. Check that hovering leaves the page clean and the hatched path follows contact. Use **Erase pixels** to cut a gap, then pass **Erase stroke** through only the gap. The rest of the line should stay visible. Check **Redo**, **Clear**, then **Undo**. Export a PNG before leaving the sheet. Verify that the image excludes erased marks, the eraser trail and guide labels.
5. Rotate, open the document picker, cancel it, return home, switch to Notes and sleep/wake. Check that the overlay releases and no marks leak into other apps. Reopen SuperInk and verify preview behavior.
6. If overlay behavior looks wrong, select **C renderer** and use the device's manual refresh. Record the failing step before trying a firmware-specific change.

For a physical measurement, film the pen tip and display together at 240 fps or faster. Count frames from first contact to the first visible mark and multiply by 1000 divided by the frame rate. Compare at least 20 taps per mode and report median and 95th percentile. A screen recording may omit the overlay altogether.

| Mode | Median ms | p95 ms | Missed marks | Pen-up change | Refresh artifacts |
| --- | --- | --- | --- | --- | --- |
| Supernote Notes | | | | | |
| C renderer | | | | | |
| Android canvas | | | | | |
| Manta preview | | | | | |
