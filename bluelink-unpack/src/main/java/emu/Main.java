package emu;

import com.github.unidbg.*;
import com.github.unidbg.file.*;
import com.github.unidbg.file.linux.AndroidFileIO;
import com.github.unidbg.linux.android.*;
import com.github.unidbg.linux.android.dvm.*;
import com.github.unidbg.memory.Memory;
import java.io.File;

public class Main extends AbstractJni implements IOResolver<AndroidFileIO> {
    /** Work directory (see README): apk/bundle, native/lib/arm64-v8a, payload, fakefs, fakelib, dex, emu. */
    static final String S = new java.io.File(System.getProperty("work", System.getenv().getOrDefault("BLUELINK_WORK", "work"))).getAbsolutePath();
    final AndroidEmulator emu;
    final VM vm;

    Main() {
        emu = new Emu("com.stationdm.bluelink", java.util.List.of(new com.github.unidbg.arm.backend.Unicorn2Factory(false)));
        emu.getSyscallHandler().addIOResolver(this);
        Memory mem = emu.getMemory();
        mem.setLibraryResolver(new AndroidResolver(23));
        vm = emu.createDalvikVM(new File(S + "/apk/bundle/base.apk"));
        vm.setJni(this);
        fw = new Fw(vm, S);
        vm.setVerbose(true);
        emu.getSyscallHandler().setVerbose(true);
        emu.getSyscallHandler().setEnableThreadDispatcher(true);
    }

    @Override
    public FileResult<AndroidFileIO> resolve(Emulator<AndroidFileIO> e, String path, int oflags) {
        System.out.println("[IO] open " + path + " flags=" + Integer.toHexString(oflags));
        String content = null;
        if (path.equals("/proc/self/status") || path.matches("/proc/\\d+/status")) {
            content = "Name:\tationdm.bluelink\nUmask:\t0077\nState:\tS (sleeping)\nTgid:\t" + emu.getPid()
                    + "\nNgid:\t0\nPid:\t" + emu.getPid() + "\nPPid:\t700\nTracerPid:\t0\nUid:\t10234\t10234\t10234\t10234\nGid:\t10234\t10234\t10234\t10234\n"
                    + "FDSize:\t128\nThreads:\t20\nSigQ:\t0/22000\nSeccomp:\t2\nSeccomp_filters:\t1\n";
        }
        if (path.equals("/proc/self/maps") || path.matches("/proc/\\d+/maps")) {
            StringBuilder sb = new StringBuilder();
            java.util.List<com.github.unidbg.Module> ms = new java.util.ArrayList<>(emu.getMemory().getLoadedModules());
            ms.sort(java.util.Comparator.comparingLong(m -> m.base));
            int inode = 1000;
            for (com.github.unidbg.Module m : ms) {
                String p = sysPath(m.name);
                sb.append(String.format("%08x-%08x r-xp 00000000 fd:05 %d %s%n", m.base, m.base + m.size, inode++, p));
            }
            sb.append("7ffff0000-800000000 rw-p 00000000 00:00 0 [stack]\n");
            content = sb.toString();
            System.out.print("[MAPS]\n" + content);
        }
        if (path.startsWith(Fw.APKDIR + "/") && path.endsWith(".apk")) {
            File f = new File(S + "/apk/bundle/" + path.substring(path.lastIndexOf('/') + 1));
            if (f.exists()) return FileResult.success(new com.github.unidbg.linux.file.SimpleFileIO(oflags, f, path));
        }
        if (path.endsWith("/linker64")) {
            try {
                byte[] b = java.nio.file.Files.readAllBytes(java.nio.file.Path.of(S, "fakefs", "linker64"));
                return FileResult.success(new com.github.unidbg.linux.file.ByteArrayFileIO(oflags, path, b));
            } catch (java.io.IOException ex) { throw new RuntimeException(ex); }
        }
        if (content != null) {
            return FileResult.success(new com.github.unidbg.linux.file.ByteArrayFileIO(oflags, path, content.getBytes()));
        }
        return null;
    }

    // ---------------- JNI framework fakes ----------------
    Fw fw;
    Fw fw() { if (fw == null) fw = new Fw(vm, S); return fw; }
    Object h(String kind, String sig, DvmObject<?> self, VarArg a) {
        Object r = fw().handle(kind, sig, self, a);
        System.out.println("[JNI] " + kind + " " + sig + (r == Fw.NO ? "  <<UNHANDLED>>" : " -> " + r));
        return r;
    }
    @Override public DvmObject<?> callStaticObjectMethodV(BaseVM vm, DvmClass c, String sig, VaList a) { Object r = h("callStaticObjectMethodV", sig, null, a); return r != Fw.NO ? (DvmObject<?>) r : super.callStaticObjectMethodV(vm, c, sig, a); }
    @Override public DvmObject<?> callStaticObjectMethod(BaseVM vm, DvmClass c, String sig, VarArg a) { Object r = h("callStaticObjectMethod", sig, null, a); return r != Fw.NO ? (DvmObject<?>) r : super.callStaticObjectMethod(vm, c, sig, a); }
    @Override public DvmObject<?> callObjectMethodV(BaseVM vm, DvmObject<?> o, String sig, VaList a) { Object r = h("callObjectMethodV", sig, o, a); return r != Fw.NO ? (DvmObject<?>) r : super.callObjectMethodV(vm, o, sig, a); }
    @Override public DvmObject<?> callObjectMethod(BaseVM vm, DvmObject<?> o, String sig, VarArg a) { Object r = h("callObjectMethod", sig, o, a); return r != Fw.NO ? (DvmObject<?>) r : super.callObjectMethod(vm, o, sig, a); }
    @Override public DvmObject<?> getObjectField(BaseVM vm, DvmObject<?> o, String sig) { Object r = h("getObjectField", sig, o, null); return r != Fw.NO ? (DvmObject<?>) r : super.getObjectField(vm, o, sig); }
    @Override public DvmObject<?> getStaticObjectField(BaseVM vm, DvmClass c, String sig) { Object r = h("getStaticObjectField", sig, null, null); return r != Fw.NO ? (DvmObject<?>) r : super.getStaticObjectField(vm, c, sig); }
    @Override public int getStaticIntField(BaseVM vm, DvmClass c, String sig) { Object r = h("getStaticIntField", sig, null, null); return r != Fw.NO ? (Integer) r : super.getStaticIntField(vm, c, sig); }
    @Override public int getIntField(BaseVM vm, DvmObject<?> o, String sig) { Object r = h("getIntField", sig, o, null); return r != Fw.NO ? (Integer) r : super.getIntField(vm, o, sig); }
    @Override public int callIntMethodV(BaseVM vm, DvmObject<?> o, String sig, VaList a) { Object r = h("callIntMethodV", sig, o, a); return r != Fw.NO ? (Integer) r : super.callIntMethodV(vm, o, sig, a); }
    @Override public int callStaticIntMethodV(BaseVM vm, DvmClass c, String sig, VaList a) { Object r = h("callStaticIntMethodV", sig, null, a); return r != Fw.NO ? (Integer) r : super.callStaticIntMethodV(vm, c, sig, a); }
    @Override public boolean callBooleanMethodV(BaseVM vm, DvmObject<?> o, String sig, VaList a) { Object r = h("callBooleanMethodV", sig, o, a); return r != Fw.NO ? (Boolean) r : super.callBooleanMethodV(vm, o, sig, a); }
    @Override public boolean callBooleanMethod(BaseVM vm, DvmObject<?> o, String sig, VarArg a) { Object r = h("callBooleanMethod", sig, o, a); return r != Fw.NO ? (Boolean) r : super.callBooleanMethod(vm, o, sig, a); }
    @Override public boolean callStaticBooleanMethodV(BaseVM vm, DvmClass c, String sig, VaList a) { Object r = h("callStaticBooleanMethodV", sig, null, a); return r != Fw.NO ? (Boolean) r : super.callStaticBooleanMethodV(vm, c, sig, a); }
    @Override public boolean getBooleanField(BaseVM vm, DvmObject<?> o, String sig) { Object r = h("getBooleanField", sig, o, null); return r != Fw.NO ? (Boolean) r : super.getBooleanField(vm, o, sig); }
    @Override public long callLongMethodV(BaseVM vm, DvmObject<?> o, String sig, VaList a) { Object r = h("callLongMethodV", sig, o, a); return r != Fw.NO ? (Long) r : super.callLongMethodV(vm, o, sig, a); }
    @Override public long getLongField(BaseVM vm, DvmObject<?> o, String sig) { Object r = h("getLongField", sig, o, null); return r != Fw.NO ? (Long) r : super.getLongField(vm, o, sig); }
    @Override public void callVoidMethodV(BaseVM vm, DvmObject<?> o, String sig, VaList a) { Object r = h("callVoidMethodV", sig, o, a); if (r == Fw.NO) super.callVoidMethodV(vm, o, sig, a); }
    @Override public void callStaticVoidMethodV(BaseVM vm, DvmClass c, String sig, VaList a) { Object r = h("callStaticVoidMethodV", sig, null, a); if (r == Fw.NO) super.callStaticVoidMethodV(vm, c, sig, a); }
    @Override public void callStaticVoidMethod(BaseVM vm, DvmClass c, String sig, VarArg a) { Object r = h("callStaticVoidMethod", sig, null, a); if (r == Fw.NO) super.callStaticVoidMethod(vm, c, sig, a); }
    @Override public void callVoidMethod(BaseVM vm, DvmObject<?> o, String sig, VarArg a) { Object r = h("callVoidMethod", sig, o, a); if (r == Fw.NO) super.callVoidMethod(vm, o, sig, a); }
    @Override public boolean callStaticBooleanMethod(BaseVM vm, DvmClass c, String sig, VarArg a) { Object r = h("callStaticBooleanMethod", sig, null, a); return r != Fw.NO ? (Boolean) r : super.callStaticBooleanMethod(vm, c, sig, a); }
    @Override public int callIntMethod(BaseVM vm, DvmObject<?> o, String sig, VarArg a) { Object r = h("callIntMethod", sig, o, a); return r != Fw.NO ? (Integer) r : super.callIntMethod(vm, o, sig, a); }
    @Override public int callStaticIntMethod(BaseVM vm, DvmClass c, String sig, VarArg a) { Object r = h("callStaticIntMethod", sig, null, a); return r != Fw.NO ? (Integer) r : super.callStaticIntMethod(vm, c, sig, a); }
    @Override public long callStaticLongMethod(BaseVM vm, DvmClass c, String sig, VarArg a) { Object r = h("callStaticLongMethod", sig, null, a); return r != Fw.NO ? (Long) r : super.callStaticLongMethod(vm, c, sig, a); }
    @Override public long callLongMethod(BaseVM vm, DvmObject<?> o, String sig, VarArg a) { Object r = h("callLongMethod", sig, o, a); return r != Fw.NO ? (Long) r : super.callLongMethod(vm, o, sig, a); }
    @Override public void setStaticObjectField(BaseVM vm, DvmClass c, String sig, DvmObject<?> v) { if (!sig.endsWith("BYTES:[B")) System.out.println("[JNI] setStaticObjectField " + sig + " = " + v); }
    @Override public void setObjectField(BaseVM vm, DvmObject<?> o, String sig, DvmObject<?> v) { System.out.println("[JNI] setObjectField " + sig + " = " + v); }
    @Override public void setIntField(BaseVM vm, DvmObject<?> o, String sig, int v) { System.out.println("[JNI] setIntField " + sig + " = " + v); }
    @Override public void setBooleanField(BaseVM vm, DvmObject<?> o, String sig, boolean v) { System.out.println("[JNI] setBooleanField " + sig + " = " + v); }
    @Override public DvmObject<?> newObjectV(BaseVM vm, DvmClass c, String sig, VaList a) { Object r = h("newObjectV", sig, null, a); return r != Fw.NO ? (DvmObject<?>) r : super.newObjectV(vm, c, sig, a); }
    @Override public DvmObject<?> newObject(BaseVM vm, DvmClass c, String sig, VarArg a) { Object r = h("newObject", sig, null, a); return r != Fw.NO ? (DvmObject<?>) r : super.newObject(vm, c, sig, a); }

    com.github.unidbg.Module mod;
    FakeExe fake;
    com.github.unidbg.Module artMod;
    static final String APPLIB = "/data/app/~~Qx7aA1bZ==/com.stationdm.bluelink-k3J9Lq==/lib/arm64/";
    void dump(String name) {
        try {
            byte[] b = new byte[(int) mod.size];
            int chunk = 0x1000;
            for (long off = 0; off < mod.size; off += chunk) {
                try {
                    byte[] c = emu.getBackend().mem_read(mod.base + off, Math.min(chunk, mod.size - off));
                    System.arraycopy(c, 0, b, (int) off, c.length);
                } catch (Exception ignored) {}
            }
            java.nio.file.Files.write(java.nio.file.Path.of(S, "emu", name), b);
            System.out.println("[*] dumped module 0x" + Long.toHexString(mod.base) + " size 0x" + Long.toHexString(mod.size) + " -> " + name);
        } catch (Exception e) { e.printStackTrace(); }
    }

    static String sysPath(String name) {
        if (name.equals("libstationdm_bluelink.so")) return APPLIB + name;
        if (name.equals("libart.so")) return "/apex/com.android.art/lib64/libart.so";
        return "/apex/com.android.runtime/lib64/bionic/" + name;
    }

    final java.util.Map<Integer, long[]> directBuffers = new java.util.HashMap<>();
    int dexCount = 0;

    /** JNI #229 NewDirectByteBuffer, #230 GetDirectBufferAddress, #231 GetDirectBufferCapacity */
    void installDirectBufferJni() {
        com.sun.jna.Pointer env = vm.getJNIEnv();
        com.github.unidbg.pointer.UnidbgPointer table = (com.github.unidbg.pointer.UnidbgPointer) env.getPointer(0);
        com.github.unidbg.pointer.UnidbgPointer newDbb = emu.getSvcMemory().registerSvc(new com.github.unidbg.arm.Arm64Svc("NewDirectByteBuffer") {
            @Override public long handle(Emulator<?> em) {
                long addr = em.getBackend().reg_read(unicorn.Arm64Const.UC_ARM64_REG_X1).longValue();
                long cap = em.getBackend().reg_read(unicorn.Arm64Const.UC_ARM64_REG_X2).longValue();
                byte[] data = em.getBackend().mem_read(addr, cap);
                String magic = new String(data, 0, Math.min(8, data.length), java.nio.charset.StandardCharsets.ISO_8859_1).replace("\n", "\\n").replace("\0", "\\0");
                String out = S + "/dex/buffer" + (dexCount++) + ".bin";
                try { java.nio.file.Files.write(java.nio.file.Path.of(out), data); } catch (Exception e) { throw new RuntimeException(e); }
                System.out.printf("[DEX] NewDirectByteBuffer addr=%x cap=%d magic='%s' -> %s%n", addr, cap, magic, out);
                DvmObject<?> bb = vm.resolveClass("java/nio/DirectByteBuffer").newObject(out);
                int ref = vm.addLocalObject(bb);
                directBuffers.put(ref, new long[]{addr, cap});
                return ref;
            }
        });
        com.github.unidbg.pointer.UnidbgPointer getAddr = emu.getSvcMemory().registerSvc(new com.github.unidbg.arm.Arm64Svc("GetDirectBufferAddress") {
            @Override public long handle(Emulator<?> em) {
                long[] b = directBuffers.get(em.getBackend().reg_read(unicorn.Arm64Const.UC_ARM64_REG_X1).intValue());
                return b == null ? 0 : b[0];
            }
        });
        com.github.unidbg.pointer.UnidbgPointer getCap = emu.getSvcMemory().registerSvc(new com.github.unidbg.arm.Arm64Svc("GetDirectBufferCapacity") {
            @Override public long handle(Emulator<?> em) {
                long[] b = directBuffers.get(em.getBackend().reg_read(unicorn.Arm64Const.UC_ARM64_REG_X1).intValue());
                return b == null ? -1 : b[1];
            }
        });
        table.setPointer(0x728, newDbb);
        table.setPointer(0x730, getAddr);
        table.setPointer(0x738, getCap);
        System.out.printf("[*] patched JNIEnv table %x: NewDirectByteBuffer/GetDirectBufferAddress/GetDirectBufferCapacity%n", table.peer);
    }

    void run() {
        try { artMod = emu.getMemory().load(new File(S + "/fakelib/libart.so")); } catch (Exception e) { throw new RuntimeException(e); }
        System.out.printf("[*] fake libart at %x%n", artMod.base);
        DalvikModule dm = vm.loadLibrary(new File(S + "/native/lib/arm64-v8a/libstationdm_bluelink.so"), true);
        System.out.println("[*] loaded base=0x" + Long.toHexString(dm.getModule().base));
        mod = dm.getModule();
        final long base = mod.base;
        java.util.Map<String,String> paths = new java.util.HashMap<>();
        for (com.github.unidbg.Module m : emu.getMemory().getLoadedModules())
            paths.put(m.name, sysPath(m.name));
        java.util.List<com.github.unidbg.Module> ms = new java.util.ArrayList<>(emu.getMemory().getLoadedModules());
        ms.sort(java.util.Comparator.comparingLong(m -> m.base));
        fake = new FakeExe(emu, ms, paths);
        long getauxval = emu.getMemory().findModule("libc.so").findSymbolByName("getauxval", false).getAddress();
        System.out.printf("[*] getauxval=%x fakeexe=%x%n", getauxval, fake.base);
        // getauxval override: unicorn code hook on exactly one instruction (no code patch, no global hook)
        emu.getBackend().hook_add_new(new com.github.unidbg.arm.backend.CodeHook() {
            @Override public void hook(com.github.unidbg.arm.backend.Backend bk, long address, int size, Object user) {
                long t = bk.reg_read(unicorn.Arm64Const.UC_ARM64_REG_X0).longValue();
                long v = fake.auxval(t);
                long lr = bk.reg_read(unicorn.Arm64Const.UC_ARM64_REG_LR).longValue();
                System.out.printf("[AUX] getauxval(%d) = 0x%x  (from 0x%x)%n", t, v, lr - base);
                if (t == 5 && System.getProperty("trace") != null) {
                    try { emu.traceCode(base, base + mod.size).setRedirect(new java.io.PrintStream(new java.io.FileOutputStream(S + "/emu/trace.txt"))); } catch (Exception ex) { throw new RuntimeException(ex); }
                }
                bk.reg_write(unicorn.Arm64Const.UC_ARM64_REG_X0, v);
                bk.reg_write(unicorn.Arm64Const.UC_ARM64_REG_PC, lr);
            }
            @Override public void onAttach(com.github.unidbg.arm.backend.UnHook u) {}
            @Override public void detach() {}
        }, getauxval, getauxval, null);
        if (System.getProperty("dbg") != null) {
        emu.attach().addBreakPoint(base + 0x2a5ef0, (em, addr) -> {
            com.github.unidbg.Module lc = em.getMemory().findModule("libc.so");
            byte[] h = em.getBackend().mem_read(lc.base, 0x200);
            java.nio.ByteBuffer bb = java.nio.ByteBuffer.wrap(h).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            System.out.printf("[LIBC] base=%x x0=%x magic=%02x%02x%02x%02x class=%d phoff=%x phentsize=%d phnum=%d%n", lc.base,
                em.getBackend().reg_read(unicorn.Arm64Const.UC_ARM64_REG_X0).longValue(), h[0],h[1],h[2],h[3], h[4], bb.getLong(0x20), bb.getShort(0x36), bb.getShort(0x38));
            long phoff = bb.getLong(0x20); int n = bb.getShort(0x38);
            if (phoff + n*56 <= 0x200) for (int i=0;i<n;i++) System.out.printf("   ph[%d] type=%x off=%x vaddr=%x%n", i, bb.getInt((int)phoff+i*56), bb.getLong((int)phoff+i*56+8), bb.getLong((int)phoff+i*56+16));
            System.out.println("[BP] FATAL 0x2a5ef0 from LR=0x" + Long.toHexString(em.getBackend().reg_read(unicorn.Arm64Const.UC_ARM64_REG_LR).longValue() - base));
            return true;
        });
        emu.attach().addBreakPoint(base + 0xd73228, (em, addr) -> {
            com.github.unidbg.pointer.UnidbgPointer e = com.github.unidbg.pointer.UnidbgPointer.register(em, unicorn.Arm64Const.UC_ARM64_REG_X1);
            com.github.unidbg.pointer.UnidbgPointer pathp = e.getPointer(0x28);
            System.out.printf("[CB] start=%x f8=%x flags=%x dev=%x:%x ino=%d path=%s%n", e.getLong(0), e.getLong(8), e.getByte(0x10), e.getInt(0x18), e.getInt(0x1c), e.getLong(0x20), pathp == null ? "null" : pathp.getString(0));
            return true;
        });
        emu.attach().addBreakPoint(base + 0xd73434, (em, addr) -> {
            String name = em.getBackend().reg_read(unicorn.Arm64Const.UC_ARM64_REG_X0).longValue() == 0 ? "null" :
                    com.github.unidbg.pointer.UnidbgPointer.register(em, unicorn.Arm64Const.UC_ARM64_REG_X0).getString(0);
            System.out.println("[BP] findModuleByName(\"" + name + "\") LR=0x" + Long.toHexString(em.getBackend().reg_read(unicorn.Arm64Const.UC_ARM64_REG_LR).longValue() - base));
            return true;
        });
        }
        if (System.getProperty("sample") != null) {
            Thread t = new Thread(() -> {
                try { while (true) { Thread.sleep(15000);
                    long pc = emu.getBackend().reg_read(unicorn.Arm64Const.UC_ARM64_REG_PC).longValue();
                    long lr = emu.getBackend().reg_read(unicorn.Arm64Const.UC_ARM64_REG_LR).longValue();
                    long x0 = emu.getBackend().reg_read(unicorn.Arm64Const.UC_ARM64_REG_X0).longValue();
                    long x19 = emu.getBackend().reg_read(unicorn.Arm64Const.UC_ARM64_REG_X19).longValue();
                    long x20 = emu.getBackend().reg_read(unicorn.Arm64Const.UC_ARM64_REG_X20).longValue();
                    long x21 = emu.getBackend().reg_read(unicorn.Arm64Const.UC_ARM64_REG_X21).longValue();
                    System.out.printf("[SAMPLE] pc=+%x lr=+%x x0=%x x19=%x x20=%x x21=%x%n", pc - base, lr - base, x0, x19, x20, x21);
                } } catch (InterruptedException ie) {}
            });
            t.setDaemon(true); t.start();
        }
        installDirectBufferJni();
        try {
            dm.callJNI_OnLoad(emu);
            System.out.println("[*] JNI_OnLoad done");
            DvmClass r = vm.resolveClass("b/r");
            DvmObject<?> pcl = fw().one("pcl", "dalvik/system/PathClassLoader");
            System.out.println("[*] calling b.r.a(33, PathClassLoader, false)");
            DvmObject<?> res = r.callStaticJniMethodObject(emu, "a(ILjava/lang/Object;Z)Ljava/lang/Object;", 33, pcl, false);
            System.out.println("[*] b.r.a returned " + res + (res != null ? " value=" + res.getValue() : ""));
        } finally {
            dump("dump_onload.bin");
        }
    }

    public static void main(String[] a) throws Exception {
        new File(S, "emu").mkdirs();
        new File(S, "dex").mkdirs();
        new Main().run();
    }
}
