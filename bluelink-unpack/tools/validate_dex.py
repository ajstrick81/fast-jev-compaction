#!/usr/bin/env python3
"""Validate captured DEX buffers (header file_size + Adler-32) and rename to classesN.dex."""
import os, struct, sys, zlib

d = sys.argv[1]
for f in sorted(os.listdir(d)):
    if not f.startswith('buffer') or not f.endswith('.bin'):
        continue
    b = open(os.path.join(d, f), 'rb').read()
    chk, = struct.unpack_from('<I', b, 8)
    size, = struct.unpack_from('<I', b, 32)
    ncls, = struct.unpack_from('<I', b, 96)
    ok = b[:4] == b'dex\n' and size == len(b) and zlib.adler32(b[12:size]) == chk
    print(f"{f}: {len(b)} bytes classes={ncls} {'OK' if ok else 'BAD'}")
    if ok:
        os.rename(os.path.join(d, f), os.path.join(d, f.replace('buffer', 'classes').replace('.bin', '.dex')))
