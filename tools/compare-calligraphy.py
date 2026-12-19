"""Offline comparison of two SuperInk tools with the public Manta fixtures in docs/manta.md.

Requires Python 3, NumPy, SciPy and a host C compiler. No files are downloaded.
The fixture reader handles only the pinned 1920 × 2560 samples. The field layout
comes from philips/supernote-typescript, plans/vector-format-spec.md.
"""
import ctypes as ct
import hashlib
from pathlib import Path
import re
import struct
import subprocess
import sys
import tempfile

import numpy as np
from scipy.ndimage import map_coordinates


FIXTURES = {
    "a54a367c77c17365d1635711ceb5bfac311caefa6889c647042d131351e62772": 8110,
    "cb4e8764120d2dfb0e4287f4d3287d6530a897b8e2f8664532ec6dcd7b3a73ff": 188,
}


def strokes(data):
    def word(at):
        return struct.unpack_from("<I", data, at)[0]

    def array(fmt):
        nonlocal cursor
        count = word(cursor)
        cursor += 4
        field = np.frombuffer(data, dtype=fmt, count=count, offset=cursor)
        cursor += field.nbytes
        return field

    seen = set()
    for address in re.findall(rb"<TOTALPATH:([0-9]+)>", data):
        if int(address) == 0:
            continue
        block = int(address) + 4
        pos = block + 4
        for _ in range(word(block)):
            start = pos + 4
            pos = start + word(pos)
            if word(start) != 15 or word(start+4) != 0:
                continue
            width = word(start+8) / 100
            scale = word(start+128) / 2560
            cursor = start + 208
            array("V24")
            raw = array("2<u4")
            pressure = array("<u2")
            for fmt in ("V4", "V1", "V8", "V4"):
                array(fmt)
            cursor += 52
            array("V4")
            cursor += 10
            count = word(cursor)
            cursor += 4
            rings = [array("2<f4") for _ in range(count)]
            key = raw.tobytes()
            if key in seen or len(raw) < 8 or not rings:
                continue
            seen.add(key)
            xy = np.column_stack((1920-raw[:, 1]/scale, raw[:, 0]/scale))
            yield width, xy, pressure/4095, rings


def sections(width, xy, rings):
    # Intersect the normal at each centerline sample with the recorded outline.
    # Skip stationary samples and ambiguous intersections at turns or crossings.
    edges = np.concatenate([np.stack((r, np.roll(r, -1, axis=0)), axis=1)
                            for r in rings if len(r) > 2])
    for i in range(2, len(xy)-2):
        tangent = xy[i+2] - xy[i-2]
        length = np.linalg.norm(tangent)
        if length < 2.8:
            continue
        tangent /= length
        normal = np.array([-tangent[1], tangent[0]])
        e = edges - xy[i]
        a, b = (e @ tangent).T
        hits = (a > 0) != (b > 0)
        if not hits.any():
            continue
        f = e[hits] @ normal
        x = f[:, 0] + a[hits]/(a[hits]-b[hits]) * (f[:, 1]-f[:, 0])
        if x.min() > 0 or x.max() < 0:
            continue
        lo, hi = x[x <= 0].max(), x[x >= 0].min()
        if hi-lo <= 1.25*width and abs(lo+hi) <= min(width*.3, 3):
            yield i, normal, hi-lo


class Point(ct.Structure):
    _fields_ = [("x", ct.c_float), ("y", ct.c_float), ("pressure", ct.c_float),
                ("time_ms", ct.c_uint32)]


def renderer(path):
    lib = ct.CDLL(str(path))
    ptr, size, integer = ct.c_void_p, ct.c_size_t, ct.c_int
    for name, result, args in [
        ("ink_bytes", size, [integer, integer, size, size]),
        ("ink_init", ptr, [ptr, size, integer, integer, size, size]),
        ("ink_begin", ct.c_bool, [ptr, integer, ct.c_float, Point]),
        ("ink_append", ct.c_bool, [ptr, Point]),
        ("ink_commit", ct.c_bool, [ptr]),
        ("ink_pixels", ct.POINTER(ct.c_uint8), [ptr]),
    ]:
        fn = getattr(lib, name)
        fn.restype, fn.argtypes = result, args
    return lib


def coverage(lib, tool, width, xy, pressure, locations):
    origin = np.floor(xy.min(axis=0)-width/2-3)
    w, h = np.ceil(xy.max(axis=0)+width/2+3-origin).astype(int)
    dims = (w, h, len(pressure), 1)
    n = lib.ink_bytes(*dims)
    storage = ct.create_string_buffer(n)
    sheet = lib.ink_init(storage, n, *dims)
    if not sheet:
        raise RuntimeError("Could not allocate test sheet")
    for i, ((x, y), p) in enumerate(zip(xy-origin, pressure)):
        point = Point(x, y, p, i*6)
        ok = lib.ink_append(sheet, point) if i else lib.ink_begin(sheet, tool, width, point)
        if not ok:
            raise RuntimeError("Failed to render sample")
    if not lib.ink_commit(sheet):
        raise RuntimeError("Failed to commit stroke")
    pixels = np.ctypeslib.as_array(lib.ink_pixels(sheet), shape=(h, w))
    loc = locations-origin-.5
    values = map_coordinates(1-pixels/255., [loc[:, :, 1], loc[:, :, 0]], order=1)
    return values.sum(axis=1)/8


def compare(lib, path):
    data = path.read_bytes()
    expected = FIXTURES.get(hashlib.sha256(data).hexdigest())
    if not expected:
        raise ValueError(f"{path} is not a pinned calibration fixture")
    errors = {6: [], 9: []}
    for width, xy, pressure, rings in strokes(data):
        cuts = list(sections(width, xy, rings))
        if not cuts:
            continue
        indices, normals, reference = zip(*cuts)
        offsets = np.arange(-width*.73, width*.73, .125)
        loc = xy[list(indices), None, :] + np.array(normals)[:, None, :]*offsets[None, :, None]
        for tool, values in errors.items():
            values.extend(abs(coverage(lib, tool, width, xy, pressure, loc)-reference))
    if len(errors[6]) != expected or np.mean(errors[9]) >= np.mean(errors[6]):
        raise AssertionError(f"Unexpected comparison on {path}")
    print(f"{path.name} ({expected} sections)  Mean absolute width error in px")
    for tool, label in ((6, "Ellipse"), (9, "Directional")):
        print(f"  {label}  {np.mean(errors[tool]):.3f}")


if __name__ == "__main__":
    if len(sys.argv) < 2:
        sys.exit("Pass one or both .note paths listed in docs/manta.md")
    with tempfile.TemporaryDirectory() as work:
        library = Path(work)/"ink.so"
        subprocess.run(["cc", "-O2", "-std=c11", "-shared", "-fPIC", "-Iinclude",
                        "core/superink.c", "-lm", "-o", str(library)], check=True,
                       cwd=Path(__file__).resolve().parents[1])
        engine = renderer(library)
        for arg in sys.argv[1:]:
            compare(engine, Path(arg))
