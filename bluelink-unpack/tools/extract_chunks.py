#!/usr/bin/env python3
"""Extract the packer's encrypted payload chunks (b.dN.BYTES static byte[] fields)
from jadx output of the stub base.apk into <work>/payload/dN.bin."""
import os, re, sys

src, out = sys.argv[1], sys.argv[2]          # <jadx_out>/sources/b   <work>/payload
os.makedirs(out, exist_ok=True)
n = 0
for f in os.listdir(src):
    m = re.match(r'(d\d+)\.java$', f)
    if not m:
        continue
    t = open(os.path.join(src, f)).read().replace('Byte.MAX_VALUE', '127').replace('Byte.MIN_VALUE', '-128')
    arr = re.search(r'BYTES = \{([^}]*)\}', t)
    data = bytes(int(x) & 0xff for x in arr.group(1).split(',') if x.strip())
    open(os.path.join(out, m.group(1) + '.bin'), 'wb').write(data)
    n += 1
print(n, "chunks ->", out)
