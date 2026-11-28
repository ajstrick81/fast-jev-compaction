#!/bin/bash
# End-to-end: .apkm bundle -> decrypted classesN.dex, by emulating the packer's native loader.
#   ./unpack.sh path/to/app.apkm [workdir]
# Requires: java 21, maven, clang + lld, python3, jadx on PATH (or JADX=/path/to/jadx).
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
APKM="$(realpath "$1")"; WORK="$(realpath -m "${2:-$HERE/work}")"
JADX="${JADX:-jadx}"
mkdir -p "$WORK"/{apk/bundle,native,payload,fakefs,dex,emu}

echo "[1/6] unpack bundle"
unzip -q -o "$APKM" -d "$WORK/apk/bundle"
unzip -q -o "$WORK/apk/bundle/split_config.arm64_v8a.apk" 'lib/*' -d "$WORK/native"

echo "[2/6] extract encrypted payload chunks from the stub classes.dex"
"$JADX" -q --no-res -d "$WORK/stub_jadx" "$WORK/apk/bundle/base.apk" >/dev/null 2>&1 || true
python3 -I "$HERE/tools/extract_chunks.py" "$WORK/stub_jadx/sources/b" "$WORK/payload"

echo "[3/6] build fake libart.so and fake linker64"
"$HERE/tools/build_fakelibs.sh" "$WORK/fakelib"
python3 -I "$HERE/tools/mkelf.py" "$WORK/fakefs/linker64" "$HERE/tools/linker_syms.txt"

echo "[4/6] build harness"
cd "$HERE"
mvn -q -B compile dependency:build-classpath -Dmdep.outputFile=cp.txt

echo "[5/6] emulate JNI_OnLoad + b.r.a()  (takes ~1 minute)"
java -Dwork="$WORK" -cp "target/classes:$(cat cp.txt)" emu.Main > "$WORK/emu/run.log" 2>&1 < /dev/null || true
grep -E '^\[(DEX|\*)\]' "$WORK/emu/run.log" || { tail -30 "$WORK/emu/run.log"; exit 1; }

echo "[6/6] validate captured DEX"
python3 -I "$HERE/tools/validate_dex.py" "$WORK/dex"
echo "done -> $WORK/dex"
