# bluelink-unpack

Static unpacker for **MyHyundai with Bluelink** (`com.stationdm.bluelink`, tested on 5.4.5 / build 50116).
It recovers the app's real Java code without a phone, by emulating the packer's native loader
(`libstationdm_bluelink.so`) under [unidbg](https://github.com/zhkl0228/unidbg) and capturing the
decrypted DEX images at the moment they are handed to `InMemoryDexClassLoader`.

This directory is independent of the rest of the repository. It contains only analysis tooling:
no APK, no decrypted code, no credentials. Its `.gitignore` keeps all of those out of git.

## Usage

```bash
./unpack.sh path/to/com.stationdm.bluelink_5.4.5.apkm [workdir]
# -> workdir/dex/classes0.dex … classes6.dex  (each header + Adler-32 validated)
jadx -d out workdir/dex/classes*.dex
```

Requirements: Java 21, Maven, clang + lld (AArch64 target), Python 3, jadx. Maven pulls
`unidbg-android 0.9.9` + `unidbg-unicorn2` (the Unicorn 1 backend crashes on the loader's
self-modifying code; dynarmic hangs on it).

## What the protector does, and how the harness gets past each layer

The protector is consistent with **Inside Secure / Verimatrix Code Protection**: the decrypted
code carries `com.insidesecure.core.annotations.DontTranslate` / `DontWipe`.

| # | Protector behaviour | Harness response (file) |
|---|---|---|
| 1 | `.text` of the loader is encrypted and self-decrypts during `JNI_OnLoad` | Unicorn 2 backend (`Main`) |
| 2 | Reads `/proc/self/status` (`TracerPid`) | Clean status file (`Main.resolve`) |
| 3 | Copies a position-independent `/proc/self/maps` parser into an anonymous RWX page and runs it with raw `svc` syscalls; checks `fstatfs` says procfs | Android-style maps + `fstatfs`/`statfs` → `PROC_SUPER_MAGIC` (`Emu`) |
| 4 | Finds modules by CRC-32 of basename, parses their ELF/dynamic sections itself (private linker), resolves libc functions without the PLT | Correct `l_ld`/phdrs for every module (`FakeExe`) |
| 5 | `getauxval(AT_PHDR…)` → executable PHDRs → `PT_DYNAMIC` → `DT_DEBUG` → `r_debug` → walks the linker's `link_map` | Fake `app_process64` image with a real `r_debug`/`link_map` chain (`FakeExe`) |
| 6 | Looks for `/system/bin/linker64` or `/apex/com.android.runtime/bin/linker64` (64-bit path hash), opens it from disk, `mmap`s it and reads `.symtab` | Fake `linker64` ELF with candidate linker symbols (`tools/mkelf.py`, `tools/linker_syms.txt`) |
| 7 | Finds `libart.so` and builds a symbol/relocation context from its `DT_JMPREL`/`DT_RELA` (to GOT-hook ART's libc imports) | Stub AArch64 `libart.so` with real PLT/GOT + `.rela.dyn` (`tools/gen_fakelibs.py`, `tools/build_fakelibs.sh`) |
| 8 | Detects inline hooks (`ldr x16,#8; br x16`) on libc functions → `exit(-123)` | `getauxval` answered by a 1-instruction Unicorn code hook, no code patch (`Main`) |
| 9 | Opens `base.apk`, `newfstatat(fd,"",AT_EMPTY_PATH)`, reads the APK Signing Block | Serves the genuine APK; implements the `newfstatat` form (`Emu`) |
| 10 | Starts worker threads, `pthread_join`s them | unidbg thread dispatcher enabled |
| 11 | JNI probes: `ActivityThread.currentApplication`, `getPackagesForUid`, `Debug.isDebuggerConnected`, `Class.getPackage`… | Fake Android framework surface (`Fw`) |
| 12 | `b.r.a()` loads `b.d0…b.d3632` via `Class.forName(String.format("%s.d%d"))`, reads each `BYTES` field until `ClassNotFoundException`, decrypts, then `NewDirectByteBuffer` per DEX | Chunks served from `payload/`; JNI #229–231 implemented by patching the JNIEnv table; **each buffer is written to `dex/`** (`Main.installDirectBufferJni`) |

Anything left unimplemented fails loudly (`<<UNHANDLED>>` in the log), so new app versions
can be brought up the same way.

## Limits

* About 2,000 app-layer classes (`com.stationdm.bluelink.*`: UI, view-models, widgets, MQTT
  manager) have their method bodies translated to native code and registered by
  `b.r.onInitialize(Class)`. Those methods decompile as `native`. The network layer
  (`com.stationdm.netlib`, `com.station.servermodule`) is not translated.
* The emulated runtime is a stand-in. It is good enough for the loader, not for running the app.

## Files

* `src/main/java/emu/Main.java`: harness entry, file-system fakes, JNI dispatch, DEX capture
* `Emu.java`: emulator subclass with extra syscalls (`statfs`, `fstatfs`, `newfstatat` on fds)
* `FakeExe.java`: fake executable image, auxv, `r_debug` + `link_map`
* `Fw.java`: fake Android framework answers for the loader's JNI calls
* `HashProbe.java`: runs the loader's own path-hash function on candidate strings
* `tools/`: chunk extraction, fake ELF builders, capstone disassembler helper, DEX validator
