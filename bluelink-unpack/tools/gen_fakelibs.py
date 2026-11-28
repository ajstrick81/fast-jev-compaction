#!/usr/bin/env python3
"""Generate the stub libart.so the protector needs to find in the link_map.

It must look like a real shared object: PLT/GOT (DT_JMPREL/DT_PLTREL) and
.rela.dyn (DT_RELA/DT_RELAENT) importing the libc calls packers GOT-hook,
plus a table of trap functions. Writes libart.S and stub/libc_stub.S;
build with build_fakelibs.sh."""
import os, sys

out = sys.argv[1] if len(sys.argv) > 1 else "fakelib"
os.makedirs(os.path.join(out, "stub"), exist_ok=True)
imports = """open open64 openat __open_2 __openat_2 read __read_chk pread pread64 write close mmap mmap64 munmap mprotect
fstat fstat64 stat stat64 lstat fstatat lseek lseek64 fopen fdopen fread fgets fclose access faccessat readlink readlinkat ftruncate msync madvise
dlopen dlsym dlclose dlerror dladdr dl_iterate_phdr android_dlopen_ext __system_property_get __system_property_find __system_property_read
strstr memcpy memmove memcmp memset strcmp strncmp strlen strdup posix_fadvise fcntl ioctl sysconf getauxval pthread_create pthread_once
execve fork kill ptrace getenv syscall __errno abort exit _exit malloc free calloc realloc mremap memfd_create sendfile copy_file_range
inotify_init inotify_add_watch prctl getpid gettid tgkill signal sigaction raise unlink rename mkdir rmdir opendir readdir closedir""".split()

open(os.path.join(out, "stub", "libc_stub.S"), "w").write(
    ".text\n" + "".join(f".globl {n}\n.type {n},%function\n{n}: ret\n" for n in imports))

s = [".text", ".balign 4096", ".globl __trap_base", "__trap_base:"]
for i in range(1024):
    s += [f".globl __trap_{i}", f".type __trap_{i},%function", f"__trap_{i}:", "  mov x0, #0", "  ret", "  nop", "  nop"]
for n in ["JNI_GetCreatedJavaVMs", "JNI_CreateJavaVM", "JNI_GetDefaultJavaVMInitArgs"]:
    s += [f".globl {n}", f".type {n},%function", f"{n}:", "  mov x0, #0", "  ret"]
s += [".globl __art_uses_imports", ".type __art_uses_imports,%function", "__art_uses_imports:"]
s += [f"  bl {n}" for n in imports] + ["  ret"]
s += [".data", ".balign 8", ".globl __art_ptrs", "__art_ptrs:"] + [f"  .quad {n}" for n in imports]
s += ["  .quad __trap_0", "  .quad __art_data", ".globl __art_data", "__art_data: .zero 65536"]
open(os.path.join(out, "libart.S"), "w").write("\n".join(s) + "\n")
print("wrote", out)
