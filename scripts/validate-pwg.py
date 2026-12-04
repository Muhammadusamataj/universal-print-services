#!/usr/bin/env python3
"""Independent libcups PWG decoder compared with the PostScript source raster.
Run after ./gradlew :core:generateSamples. Uses system libcups, no pip packages.
"""
import base64
import ctypes as c
import os
import re
from pathlib import Path

root = Path(__file__).resolve().parents[1]
samples = root / 'core/build/generated-samples'
text = (samples / 'test-2pages.ps').read_text('latin1')
rasters = []
for m in re.finditer(r'/Width (\d+) /Height (\d+).*?>> image\n(.*?)~>', text, re.S):
    w, h = int(m[1]), int(m[2])
    compressed = base64.a85decode(re.sub(r'\s+', '', m[3]).encode(), adobe=False)
    data, i = bytearray(), 0
    while i < len(compressed):
        n = compressed[i]; i += 1
        if n == 128:
            break
        if n < 128:
            data.extend(compressed[i:i+n+1]); i += n+1
        else:
            data.extend([compressed[i]] * (257-n)); i += 1
    assert len(data) == ((w+7)//8)*h
    rasters.append((w, h, data))
assert len(rasters) == 2
cups = c.CDLL('libcups.so.2')
cups.cupsRasterOpen.argtypes = [c.c_int, c.c_int]; cups.cupsRasterOpen.restype = c.c_void_p
cups.cupsRasterReadHeader2.argtypes = [c.c_void_p, c.c_void_p]; cups.cupsRasterReadHeader2.restype = c.c_uint
cups.cupsRasterReadPixels.argtypes = [c.c_void_p, c.c_void_p, c.c_uint]; cups.cupsRasterReadPixels.restype = c.c_uint
cups.cupsRasterClose.argtypes = [c.c_void_p]
fd = os.open(samples/'test-2pages.pwg', os.O_RDONLY)
raster = cups.cupsRasterOpen(fd, 0)
assert raster
try:
    for page, (w, h, mono) in enumerate(rasters, 1):
        header = c.create_string_buffer(1796)
        assert cups.cupsRasterReadHeader2(raster, header)
        width = c.c_uint.from_buffer(header, 372).value
        height = c.c_uint.from_buffer(header, 376).value
        bpp = c.c_uint.from_buffer(header, 388).value
        assert (width, height, bpp) == (w, h, 8)
        row = c.create_string_buffer(w)
        rb = (w+7)//8
        for y in range(h):
            assert cups.cupsRasterReadPixels(raster, row, w) == w
            expected = bytes(0 if mono[y*rb+x//8] & (128 >> (x%8)) else 255 for x in range(w))
            assert row.raw == expected, (page, y)
        print(f'libcups decoded PWG page {page}: {w}x{h}; every pixel matches PostScript source')
    assert cups.cupsRasterReadHeader2(raster, c.create_string_buffer(1796)) == 0
finally:
    cups.cupsRasterClose(raster); os.close(fd)
