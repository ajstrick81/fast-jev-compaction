#!/bin/bash
# Build <work>/fakelib/libart.so (AArch64) with clang + lld. The libc stub is only
# a link-time import source and lives in stub/ so unidbg never loads it.
set -euo pipefail
OUT="${1:-work/fakelib}"
HERE="$(cd "$(dirname "$0")" && pwd)"
python3 -I "$HERE/gen_fakelibs.py" "$OUT"
cd "$OUT"
T=--target=aarch64-linux-android21
clang $T -shared -nostdlib -fuse-ld=lld -Wl,-soname,libc.so -o stub/libc.so stub/libc_stub.S
clang $T -shared -nostdlib -fuse-ld=lld -Wl,-soname,libart.so -Wl,--hash-style=both -Wl,-z,now \
      -Wl,--pack-dyn-relocs=none -Lstub -o libart.so libart.S -lc
readelf -d libart.so | grep -E 'RELA|JMPREL|PLTREL'
