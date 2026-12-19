# SuperInk editable sheet format, versions 1–4

A file contains one sheet. All words are little-endian. Integers are unsigned 32-bit values and floats use IEEE 754 binary32. There is no padding. Total length is `36 + 16 × (operations + points)` bytes.

| Byte offset | Header field |
| --- | --- |
| 0 | Eight ASCII bytes `SUPERINK` |
| 8 | Format version, 1 through 4 |
| 12, 16 | Logical width and height in sheet pixels, each 1–16384 |
| 20 | Operation count including the redo branch |
| 24 | Number of applied operations, from zero to the operation count |
| 28 | Total sample count including the redo branch |

The header is followed by all 16-byte operation records in chronological order. Each record contains the tool ID, nominal diameter as a float, sample count and a deletion reference.

| Tool ID | Meaning |
| --- | --- |
| 0 | Pressure pen |
| 1 | Pixel eraser |
| 2 | Clear, with zero diameter and no samples |
| 3 | Whole-stroke eraser |
| 4 | Fixed-width pen |
| 5 | Gray marker, version 2 or later |
| 6 | Elliptical Calligraphy, version 2 or later |
| 7 | Light marker, version 3 or later |
| 8 | Dark marker, version 3 or later |
| 9 | Directional Calligraphy, version 4 |

SuperInk 1.0.0 reads all four sheet formats. Sheet format numbers are independent of the app version. It writes the oldest compatible version for the entire history, including erased strokes, cleared pages and the redo branch. Record sizes, pressure samples and deletion references are identical in all versions.

Marker uses a round tip at full diameter. Fully covered pixels have gray values of 192 for Light, 128 for Gray and 96 for Dark on a 0–255 scale. Darker pixels are preserved. Calligraphy ID 6 sweeps an ellipse angled 30° above horizontal. The major diameter is `width × (0.55 + 0.45 × pressure)` and the minor diameter is one quarter of that. The renderer uses the same nib for replay and whole-stroke hit testing.

Calligraphy ID 9 uses the direction of each visible segment and pressure at each endpoint. In page coordinates (y increases downwards), project the unit direction onto `(0.39875, 0.91706)` to obtain `t`. Stationary points use zero. For positive `t`, the maximum diameter fraction is `min(1, 0.23 + 1.77 × pressure)` and the gain is `t^2.5`. For negative `t`, the maximum is `min(0.66, 0.32 + 0.77 × pressure)` and the gain is `−t`. Interpolate from 0.15 to the maximum by the gain clamped to 0–1. Sweep a round tip with linearly interpolated endpoint diameters. See [calibration](manta.md#calligraphy-calibration).

Every non-clear operation has a diameter greater than zero and at most 256, and at least one sample. A deleted pen stroke refers to the **one-based** position of its later whole-stroke eraser in this history. A zero reference means no deletion. The reference cannot span a clear. Every whole-stroke eraser must have a target. A reference only hides the stroke while the eraser is applied. These links preserve exact selection across platforms and undo.

The sample block follows the operation table. Samples are grouped by operation without gaps. Each sample contains x, y and pressure as floats, followed by elapsed milliseconds since pen-down as an integer. Positions must be finite and within ±65536. Pressure is in [0, 1].

The final word is the Adler-32 checksum of all preceding bytes. It detects accidental corruption. A file carries no encryption or authentication. Read files from trusted sources. Editable copies contain erased content, cleared pages and redo data.

### Crossing a writing boundary

A pen or pixel eraser can leave the viewport and return during a single contact. Each visible section is an ordinary operation. The live editor groups those operations for undo. All four file versions omit the grouping, so after reopening the file the sections undo separately. A whole-stroke eraser uses one operation with deletion references to the touched strokes, even after reopening.

## Saving and recovery

The native encoder reads committed history, including when a pen or eraser gesture is in progress. It excludes the current gesture, display overlay, preview hatching, rendered pixels and drawing guides. Drawing bounds and pixels are rebuilt when loading. A malformed record, missing byte, extra data, unsupported version, wrong dimensions or insufficient capacity fails the load.

The sketchpad captures an immutable snapshot on the UI thread, then hands it to a serial writer. In its private directory it writes and syncs `name.superink.tmp`, rotates the last good `name.superink` to `name.superink.bak` and publishes the new file by atomic rename. If interrupted between renames, the reader still finds the backup. It ignores incomplete temporary files. When a backup is recovered the next save preserves it while replacing the damaged primary. External copies use the Android document provider and do not have this two-generation guarantee.

Draft names are local filenames. They accept 1–56 Java string units of letters, combining marks, numbers, spaces, dots, underscores or hyphens, with no leading dot or surrounding whitespace. Apps can use opaque IDs here and keep display names in their own storage.
