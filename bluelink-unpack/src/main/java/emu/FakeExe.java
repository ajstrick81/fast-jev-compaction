package emu;

import com.github.unidbg.Emulator;
import com.github.unidbg.Module;
import com.github.unidbg.memory.MemoryBlock;
import com.github.unidbg.pointer.UnidbgPointer;
import java.util.*;

/** A fake /system/bin/app_process64 image: ELF header + PHDRs + PT_DYNAMIC{DT_DEBUG} + r_debug + link_map chain. */
public class FakeExe {
    public final long base;
    public final long phdr, rdebug, auxRandom, execfn, platform;
    public final int phnum = 3;

    public FakeExe(Emulator<?> emu, List<Module> modules, Map<String,String> paths) {
        MemoryBlock blk = emu.getMemory().malloc(0x10000, true);
        UnidbgPointer p = blk.getPointer();
        long b = p.peer; // page aligned by malloc(runtime=true)
        base = b;
        p.write(0, new byte[0x10000], 0, 0x10000);
        // ELF header
        p.write(0, new byte[]{0x7f,'E','L','F',2,1,1,0}, 0, 8);
        p.setShort(0x10, (short)3);      // ET_DYN
        p.setShort(0x12, (short)0xb7);   // EM_AARCH64
        p.setInt(0x14, 1);
        p.setLong(0x18, 0x1000);          // e_entry
        p.setLong(0x20, 0x40);            // e_phoff
        p.setShort(0x34, (short)64);
        p.setShort(0x36, (short)56);
        p.setShort(0x38, (short)phnum);
        phdr = b + 0x40;
        // PT_PHDR
        ph(p, 0, 6, 4, 0x40, 0x40, 56L*phnum);
        // PT_LOAD r-x covering image
        ph(p, 1, 1, 5, 0, 0, 0x10000);
        // PT_DYNAMIC at 0x200
        ph(p, 2, 2, 6, 0x200, 0x200, 0x40);
        // dynamic: DT_DEBUG -> r_debug, DT_NULL
        rdebug = b + 0x400;
        p.setLong(0x200, 21); p.setLong(0x208, rdebug);
        p.setLong(0x210, 0);  p.setLong(0x218, 0);
        // link_map chain starting with the executable itself, then each module
        long lm = b + 0x800, names = b + 0x4000;
        List<long[]> entries = new ArrayList<>();
        List<String> nm = new ArrayList<>();
        entries.add(new long[]{b, b + 0x200}); nm.add("/system/bin/app_process64");
        for (Module m : modules) {
            long ld = dynOf(emu, m.base);
            if (m.name.equals("libdl.so")) { entries.add(new long[]{m.base, ld}); nm.add("/apex/com.android.runtime/bin/linker64"); }
            entries.add(new long[]{m.base, ld}); nm.add(paths.getOrDefault(m.name, m.name));
        }
        long namePtr = names;
        for (int i = 0; i < entries.size(); i++) {
            long cur = lm + i * 40L;
            byte[] s = (nm.get(i) + "\0").getBytes();
            p.write(namePtr - b, s, 0, s.length);
            p.setLong(cur - b,      i == 0 ? 0 : entries.get(i)[0]); // l_addr (load bias)
            p.setLong(cur - b + 8,  namePtr);                          // l_name
            p.setLong(cur - b + 16, entries.get(i)[1]);                // l_ld
            p.setLong(cur - b + 24, i + 1 < entries.size() ? cur + 40 : 0); // l_next
            p.setLong(cur - b + 32, i > 0 ? cur - 40 : 0);             // l_prev
            namePtr += s.length;
        }
        // r_debug {int r_version; link_map* r_map; Addr r_brk; int r_state; Addr r_ldbase}
        p.setInt(0x400, 1); p.setLong(0x408, lm); p.setLong(0x410, b + 0x1000); p.setInt(0x418, 0); p.setLong(0x420, 0);
        // AT_RANDOM bytes, AT_EXECFN, AT_PLATFORM strings
        auxRandom = b + 0x3000; p.write(0x3000, new byte[]{1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16}, 0, 16);
        execfn = b + 0x3100; p.setString(0x3100, "/system/bin/app_process64");
        platform = b + 0x3200; p.setString(0x3200, "aarch64");
        // a 'ret' at entry
        p.setInt(0x1000, 0xd65f03c0);
    }

    static long dynOf(Emulator<?> emu, long base) {
        try { return dynOf0(emu, base); } catch (Exception e) { System.out.printf("[FAKE] no phdrs readable at %x%n", base); return 0; }
    }
    static long dynOf0(Emulator<?> emu, long base) {
        java.nio.ByteBuffer h = java.nio.ByteBuffer.wrap(emu.getBackend().mem_read(base, 64)).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        long phoff = h.getLong(0x20); int n = h.getShort(0x38) & 0xffff;
        java.nio.ByteBuffer ph = java.nio.ByteBuffer.wrap(emu.getBackend().mem_read(base + phoff, 56L * n)).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < n; i++) if (ph.getInt(i * 56) == 2) return base + ph.getLong(i * 56 + 16);
        return 0;
    }

    private static void ph(UnidbgPointer p, int i, int type, int flags, long off, long vaddr, long sz) {
        long o = 0x40 + 56L * i;
        p.setInt(o, type); p.setInt(o + 4, flags); p.setLong(o + 8, off); p.setLong(o + 16, vaddr);
        p.setLong(o + 24, vaddr); p.setLong(o + 32, sz); p.setLong(o + 40, sz); p.setLong(o + 48, 8);
    }

    public long auxval(long type) {
        switch ((int) type) {
            case 3: return phdr;          // AT_PHDR
            case 4: return 56;            // AT_PHENT
            case 5: return phnum;         // AT_PHNUM
            case 6: return 4096;          // AT_PAGESZ
            case 7: return 0;             // AT_BASE (linker) - unknown
            case 9: return base + 0x1000; // AT_ENTRY
            case 11: case 12: return 10234; // AT_UID/EUID
            case 13: case 14: return 10234; // AT_GID/EGID
            case 16: return 0x3;          // AT_HWCAP: FP|ASIMD only (software crypto paths)
            case 23: return 0;            // AT_SECURE
            case 25: return auxRandom;    // AT_RANDOM
            case 26: return 0;            // AT_HWCAP2
            case 15: return platform;     // AT_PLATFORM
            case 31: return execfn;       // AT_EXECFN
            default: return 0;
        }
    }
}
