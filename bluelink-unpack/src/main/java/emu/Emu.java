package emu;

import com.github.unidbg.Emulator;
import com.github.unidbg.arm.backend.BackendFactory;
import com.github.unidbg.file.linux.AndroidFileIO;
import com.github.unidbg.linux.ARM64SyscallHandler;
import com.github.unidbg.linux.android.AndroidARM64Emulator;
import com.github.unidbg.memory.SvcMemory;
import com.github.unidbg.pointer.UnidbgPointer;
import com.github.unidbg.unix.UnixSyscallHandler;
import unicorn.Arm64Const;
import java.util.Collection;

public class Emu extends AndroidARM64Emulator {
    public Emu(String name, Collection<BackendFactory> f) { super(name, null, f); }

    static int reg(Emulator<?> e, int r) { return e.getBackend().reg_read(r).intValue(); }

    @Override
    protected UnixSyscallHandler<AndroidFileIO> createSyscallHandler(SvcMemory svcMemory) {
        return new ARM64SyscallHandler(svcMemory) {
            @Override
            public void hook(com.github.unidbg.arm.backend.Backend backend, int intno, int swi, Object user) {
                if (intno == 2) {
                    int nr = backend.reg_read(Arm64Const.UC_ARM64_REG_X8).intValue();
                    if (nr == 79) { // newfstatat(dirfd, path, buf, flags)
                        Emulator<?> emu = (Emulator<?>) user;
                        int dirfd = backend.reg_read(Arm64Const.UC_ARM64_REG_X0).intValue();
                        UnidbgPointer pathp = UnidbgPointer.register(emu, Arm64Const.UC_ARM64_REG_X1);
                        String path = pathp == null ? "" : pathp.getString(0);
                        int flags = backend.reg_read(Arm64Const.UC_ARM64_REG_X3).intValue();
                        if (dirfd >= 0 && path.isEmpty() && (flags & 0x1000) != 0) {
                            int r = fstat(emu, dirfd, UnidbgPointer.register(emu, Arm64Const.UC_ARM64_REG_X2));
                            System.out.println("[SYS] newfstatat(fd=" + dirfd + ", AT_EMPTY_PATH) -> " + r);
                            backend.reg_write(Arm64Const.UC_ARM64_REG_X0, r);
                            return;
                        }
                    }
                }
                super.hook(backend, intno, swi, user);
            }

            @Override
            protected boolean handleUnknownSyscall(Emulator<?> emu, int NR) {
                switch (NR) {
                    case 43: // statfs(path, buf)
                    case 44: { // fstatfs(fd, buf)
                        UnidbgPointer buf = UnidbgPointer.register(emu, Arm64Const.UC_ARM64_REG_X1);
                        byte[] z = new byte[120];
                        buf.write(0, z, 0, z.length);
                        buf.setLong(0, 0x9fa0);   // f_type = PROC_SUPER_MAGIC
                        buf.setLong(8, 4096);     // f_bsize
                        buf.setLong(64, 255);     // f_namelen
                        buf.setLong(72, 4096);    // f_frsize
                        buf.setLong(80, 0x26);    // f_flags: nosuid|nodev|noexec
                        System.out.println("[SYS] " + (NR == 43 ? "statfs" : "fstatfs") + " fd/path=0x" + Long.toHexString(emu.getBackend().reg_read(Arm64Const.UC_ARM64_REG_X0).longValue()) + " -> procfs");
                        emu.getBackend().reg_write(Arm64Const.UC_ARM64_REG_X0, 0);
                        return true;
                    }
                }
                System.out.println("[SYS] UNKNOWN syscall NR=" + NR);
                return super.handleUnknownSyscall(emu, NR);
            }
        };
    }
}
