#!/usr/bin/env python3
"""OBD-95: build the bundled EGM96 geoid-undulation asset (app/src/main/assets/geoid/egm96-15.bin).

SOURCE (real NGA EGM96 data, public domain; nothing here is hand-written or fitted):
  GeographicLib's repackaging of the NGA/NGS EGM96 15' geoid-height grid (WW15MGH), file
  geoids/egm96-15.pgm inside
  https://sourceforge.net/projects/geographiclib/files/geoids-distrib/egm96-15.zip/download
  zip SHA-256 c905dbac7dcf2715059afb64cf0865e1072b6640b2399c942ff681c556de5629
  PGM: 1440 x 721, 16-bit big-endian, N_m = -108 + 0.003 * pixel, origin 90N 0E, rows run
  north -> south, columns run east from 0E, 'Point' registration (node centres on the grid lines).
  Its own header records the source's bilinear error vs the 1' data: max 1.152 m, RMS 0.040 m.

DECIMATION: --factor (default 1 = none; the shipped asset is the full 0.25 deg grid). Factor 2
  (0.5 deg, ~520 KB) was measured at 3.9 m worst / 0.13 m RMS vs source (81 of 1.04M nodes > 2 m, none
  in CONUS, where max is 1.3 m); full resolution keeps interpolation error vs source at 0 for ~2 MB.

OUTPUT ENCODING (all big-endian):
  bytes 0-3   ASCII magic "GEO1"
  bytes 4-5   uint16 ROWS  (latitude nodes; 721 at 0.25 deg)
  bytes 6-7   uint16 COLS  (longitude nodes, NO duplicated 360E column; 1440 at 0.25 deg)
  bytes 8..   ROWS*COLS int16, row-major, N in whole CENTIMETRES (source 3 mm rounded to nearest cm)
  row 0 = 90N, last row = 90S (step = 180/(ROWS-1) deg); col 0 = 0E, step = 360/COLS deg, east
  positive, and the last column wraps to column 0 (longitudes are taken mod 360).
  N is geoid height above the WGS84 ellipsoid; MSL height H = h_ellipsoidal - N.

Usage: tools/make-geoid-asset.py [--src egm96-15.zip|egm96-15.pgm] [--factor 1] [--out PATH]
Deterministic: same source + factor => byte-identical output.
"""
import argparse
import hashlib
import io
import os
import struct
import sys
import urllib.request
import zipfile

URL = "https://sourceforge.net/projects/geographiclib/files/geoids-distrib/egm96-15.zip/download"
ZIP_SHA256 = "c905dbac7dcf2715059afb64cf0865e1072b6640b2399c942ff681c556de5629"
PGM_NAME = "geoids/egm96-15.pgm"
OFFSET_M = -108.0
SCALE_M = 0.003
SRC_ROWS, SRC_COLS = 721, 1440
DEFAULT_OUT = os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "assets", "geoid", "egm96-15.bin")


def load_pgm(src):
    if src is None:
        raw = urllib.request.urlopen(URL, timeout=120).read()
    else:
        raw = open(src, "rb").read()
    if raw[:2] == b"PK":
        if hashlib.sha256(raw).hexdigest() != ZIP_SHA256:
            sys.exit("zip SHA-256 mismatch: not the expected GeographicLib egm96-15.zip")
        raw = zipfile.ZipFile(io.BytesIO(raw)).read(PGM_NAME)
    marker = b"65535\n"
    start = raw.index(marker) + len(marker)
    body = raw[start:]
    if len(body) != SRC_ROWS * SRC_COLS * 2:
        sys.exit("unexpected PGM size")
    header = raw[:start].decode("ascii")
    for needle in ("Offset -108", "Scale 0.003", "Origin 90N 0E", "1440 721"):
        if needle not in header:
            sys.exit("PGM header lacks %r" % needle)
    return struct.unpack(">%dH" % (SRC_ROWS * SRC_COLS), body)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--src")
    ap.add_argument("--factor", type=int, default=1)
    ap.add_argument("--out", default=DEFAULT_OUT)
    args = ap.parse_args()
    f = args.factor
    if f < 1 or 720 % f or 1440 % f:
        sys.exit("factor must divide 720")
    px = load_pgm(args.src)
    rows = list(range(0, SRC_ROWS, f))
    cols = list(range(0, SRC_COLS, f))
    out = [round((OFFSET_M + SCALE_M * px[r * SRC_COLS + c]) * 100) for r in rows for c in cols]
    assert all(-32768 <= v <= 32767 for v in out)
    blob = b"GEO1" + struct.pack(">HH", len(rows), len(cols)) + struct.pack(">%dh" % len(out), *out)
    os.makedirs(os.path.dirname(os.path.abspath(args.out)), exist_ok=True)
    open(args.out, "wb").write(blob)
    print("wrote %s: %dx%d, %d bytes, sha256 %s" % (args.out, len(rows), len(cols), len(blob), hashlib.sha256(blob).hexdigest()))


if __name__ == "__main__":
    main()
