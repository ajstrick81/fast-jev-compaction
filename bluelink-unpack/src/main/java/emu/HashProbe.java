package emu;

import com.github.unidbg.*;
import com.github.unidbg.linux.android.dvm.*;
import com.github.unidbg.memory.MemoryBlock;
import java.io.File;
import java.nio.file.*;
import java.util.*;

public class HashProbe {
    public static void main(String[] a) throws Exception {
        String S = Main.S;
        AndroidEmulator emu = new Emu("com.stationdm.bluelink", List.of(new com.github.unidbg.arm.backend.Unicorn2Factory(false)));
        emu.getMemory().setLibraryResolver(new com.github.unidbg.linux.android.AndroidResolver(23));
        VM vm = emu.createDalvikVM(new File(S + "/apk/bundle/base.apk"));
        DalvikModule dm = vm.loadLibrary(new File(S + "/native/lib/arm64-v8a/libstationdm_bluelink.so"), true);
        com.github.unidbg.Module m = dm.getModule();
        byte[] img = Files.readAllBytes(Path.of(S, "emu", "dump_onload.bin"));
        for (long off = 0; off < m.size; off += 0x1000) {
            try { emu.getBackend().mem_write(m.base + off, Arrays.copyOfRange(img, (int) off, (int) Math.min(off + 0x1000, img.length))); } catch (Exception ignored) {}
        }
        Set<Long> targets = new HashSet<>();
        for (String t : a) targets.add(Long.parseUnsignedLong(t, 16));
        List<String> dirs = List.of("", "/system/bin/", "/system/lib64/", "/apex/com.android.runtime/bin/", "/apex/com.android.runtime/lib64/bionic/",
                "/apex/com.android.runtime/lib64/", "/apex/com.android.art/lib64/", "/system/lib64/bootstrap/", "/apex/com.android.art/bin/",
                "/system/lib64/vndk-sp/", "/vendor/lib64/", "/apex/com.android.i18n/lib64/", "/apex/com.android.conscrypt/lib64/");
        List<String> names = Files.readAllLines(Path.of(S, "names.txt"));
        MemoryBlock blk = emu.getMemory().malloc(512, true);
        for (String d : dirs) for (String n : names) {
            String s = d + n;
            blk.getPointer().setString(0, s);
            long h = m.callFunction(emu, 0x2a6548, blk.getPointer()).longValue();
            if (targets.contains(h)) System.out.printf("MATCH %016x  %s%n", h, s);
            if (s.equals("libc.so") || s.equals("/system/bin/linker64")) System.out.printf("  sample %016x  %s%n", h, s);
        }
        System.out.println("done");
    }
}
