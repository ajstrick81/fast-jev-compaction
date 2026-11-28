package emu;

import com.github.unidbg.linux.android.dvm.*;
import com.github.unidbg.linux.android.dvm.array.*;
import java.nio.file.*;
import java.util.*;

/** Fake Android framework surface for the packer's JNI calls. */
public class Fw {
    public static final Object NO = new Object();
    static final String PKG = "com.stationdm.bluelink";
    static final String APKDIR = "/data/app/~~Qx7aA1bZ==/com.stationdm.bluelink-k3J9Lq==";
    static final String DATA = "/data/user/0/" + PKG;
    final VM vm;
    final String S;
    final Map<String, DvmObject<?>> singletons = new HashMap<>();
    public final List<byte[]> capturedDex = new ArrayList<>();
    public final List<Object[]> posted = new ArrayList<>(); // {int what, DvmObject obj, long delayMs}

    Fw(VM vm, String S) {
        this.vm = vm; this.S = S;
        // class hierarchy (first vararg = superclass)
        DvmClass obj = vm.resolveClass("java/lang/Object");
        DvmClass ctx = vm.resolveClass("android/content/Context", obj);
        DvmClass cw = vm.resolveClass("android/content/ContextWrapper", ctx);
        vm.resolveClass("android/app/Application", cw);
        DvmClass cl = vm.resolveClass("java/lang/ClassLoader", obj);
        DvmClass bdcl = vm.resolveClass("dalvik/system/BaseDexClassLoader", cl);
        vm.resolveClass("dalvik/system/PathClassLoader", bdcl);
        vm.resolveClass("dalvik/system/DexClassLoader", bdcl);
        vm.resolveClass("dalvik/system/InMemoryDexClassLoader", bdcl);
        vm.resolveClass("java/lang/BootClassLoader", cl);
    }

    static Object unwrap(Object o) {
        if (o instanceof DvmObject) return ((DvmObject<?>) o).getValue();
        return o;
    }

    DvmClass cls(String n) { return vm.resolveClass(n); }
    DvmObject<?> one(String key, String cls) { return singletons.computeIfAbsent(key, k -> cls(cls).newObject(key)); }
    StringObject str(String s) { return new StringObject(vm, s); }
    DvmObject<?> file(String path) { return cls("java/io/File").newObject(path); }
    DvmObject<?> app() { return one("app", "android/app/Application"); }

    static String val(DvmObject<?> o) { return o == null ? null : String.valueOf(o.getValue()); }

    byte[] chunk(String cls) {
        try { return Files.readAllBytes(Path.of(S, "payload", cls.substring(cls.lastIndexOf('/') + 1) + ".bin")); }
        catch (Exception e) { return null; }
    }

    /** Return a DvmObject / Integer / Boolean / Long / null(=Java null) or NO if unhandled. */
    public Object handle(String kind, String sig, DvmObject<?> self, VarArg a) {
        String name = sig.contains("->") ? sig.substring(sig.indexOf("->") + 2) : sig;
        String owner = sig.contains("->") ? sig.substring(0, sig.indexOf("->")) : "";

        // ---- encrypted payload chunks: b/dN->BYTES:[B
        if (owner.matches("b/d\\d+") && name.equals("BYTES:[B")) {
            byte[] b = chunk(owner);
            if (b != null) return new ByteArray(vm, b);
        }

        // ---- Context / Application (any subclass)
        switch (name) {
            case "currentApplication()Landroid/app/Application;": return app();
            case "getApplicationContext()Landroid/content/Context;":
            case "getBaseContext()Landroid/content/Context;": return app();
            case "getPackageName()Ljava/lang/String;": return str(PKG);
            case "getOpPackageName()Ljava/lang/String;": return str(PKG);
            case "getClassLoader()Ljava/lang/ClassLoader;": return one("pcl", "dalvik/system/PathClassLoader");
            case "getParent()Ljava/lang/ClassLoader;": return one("bootcl", "java/lang/BootClassLoader");
            case "getApplicationInfo()Landroid/content/pm/ApplicationInfo;": return one("ai", "android/content/pm/ApplicationInfo");
            case "getApplicationInfo(Ljava/lang/String;I)Landroid/content/pm/ApplicationInfo;": return one("ai", "android/content/pm/ApplicationInfo");
            case "getPackageCodePath()Ljava/lang/String;":
            case "getPackageResourcePath()Ljava/lang/String;": return str(APKDIR + "/base.apk");
            case "getFilesDir()Ljava/io/File;": return file(DATA + "/files");
            case "getCacheDir()Ljava/io/File;": return file(DATA + "/cache");
            case "getCodeCacheDir()Ljava/io/File;": return file(DATA + "/code_cache");
            case "getNoBackupFilesDir()Ljava/io/File;": return file(DATA + "/no_backup");
            case "getDataDir()Ljava/io/File;": return file(DATA);
            case "getDir(Ljava/lang/String;I)Ljava/io/File;": return file(DATA + "/app_" + val(a.getObjectArg(0)));
            case "getAbsolutePath()Ljava/lang/String;":
            case "getPath()Ljava/lang/String;":
            case "getCanonicalPath()Ljava/lang/String;": return str(val(self));
            case "exists()Z": return Boolean.TRUE;
            case "mkdirs()Z": case "mkdir()Z": return Boolean.TRUE;
            case "getPackageManager()Landroid/content/pm/PackageManager;": return one("pm", "android/content/pm/PackageManager");
            case "getAssets()Landroid/content/res/AssetManager;": return one("am", "android/content/res/AssetManager");
            case "getContentResolver()Landroid/content/ContentResolver;": return one("cr", "android/content/ContentResolver");
            case "getResources()Landroid/content/res/Resources;": return one("res", "android/content/res/Resources");
        }
        // ---- b.r.p(int,Object,long): Handler(mainLooper).postDelayed(new r(i,obj), delay)
        if (sig.equals("b/r->p(ILjava/lang/Object;J)V")) {
            posted.add(new Object[]{a.getIntArg(0), a.getObjectArg(1), a.getLongArg(2)});
            System.out.println("[POST] main-looper task what=" + a.getIntArg(0) + " obj=" + a.getObjectArg(1) + " delay=" + a.getLongArg(2) + "ms");
            return null;
        }
        // ---- clean-device answers for anti-debug / anti-tamper probes
        switch (name) {
            case "isDebuggerConnected()Z": case "waitingForDebugger()Z": return Boolean.FALSE;
            case "isUserAMonkey()Z": case "isRunningInTestHarness()Z": return Boolean.FALSE;
            case "isDeviceSecure()Z": case "isKeyguardSecure()Z": return Boolean.TRUE;
        }
        // ---- boxing / strings / reflection basics
        switch (name) {
            case "valueOf(I)Ljava/lang/Integer;": return com.github.unidbg.linux.android.dvm.wrapper.DvmInteger.valueOf(vm, a.getIntArg(0));
            case "intValue()I": return (Integer) self.getValue();
            case "format(Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/String;": {
                String fmt = val(a.getObjectArg(0));
                ArrayObject arr = a.getObjectArg(1);
                Object[] args = new Object[arr.getValue().length];
                for (int i = 0; i < args.length; i++) args[i] = unwrap(arr.getValue()[i]);
                return str(String.format(fmt, args));
            }
            case "format(Ljava/util/Locale;Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/String;": {
                String fmt = val(a.getObjectArg(1));
                ArrayObject arr = a.getObjectArg(2);
                Object[] args = new Object[arr.getValue().length];
                for (int i = 0; i < args.length; i++) args[i] = unwrap(arr.getValue()[i]);
                return str(String.format(Locale.ROOT, fmt, args));
            }
            case "ROOT:Ljava/util/Locale;": case "US:Ljava/util/Locale;": case "ENGLISH:Ljava/util/Locale;":
                return cls("java/util/Locale").newObject("en_US");
            case "getDefault()Ljava/util/Locale;": return cls("java/util/Locale").newObject("en_US");
            case "getParent()Ljava/lang/String;": { String v = val(self); return str(v.substring(0, v.lastIndexOf('/'))); }
            case "getParentFile()Ljava/io/File;": { String v = val(self); return file(v.substring(0, v.lastIndexOf('/'))); }
            case "getName()Ljava/lang/String;" :
                if (owner.equals("java/io/File")) { String v = val(self); return str(v.substring(v.lastIndexOf('/') + 1)); }
                break;
            case "<init>(Ljava/lang/String;)V":
                if (owner.equals("java/io/File")) return file(val(a.getObjectArg(0)));
                break;
            case "<init>(Ljava/io/File;Ljava/lang/String;)V":
                if (owner.equals("java/io/File")) return file(val(a.getObjectArg(0)) + "/" + val(a.getObjectArg(1)));
                break;
            case "<init>(Ljava/lang/String;Ljava/lang/String;)V":
                if (owner.equals("java/io/File")) return file(val(a.getObjectArg(0)) + "/" + val(a.getObjectArg(1)));
                break;
            case "loadClass(Ljava/lang/String;)Ljava/lang/Class;":
            case "loadClass(Ljava/lang/String;Z)Ljava/lang/Class;":
            case "forName(Ljava/lang/String;)Ljava/lang/Class;":
            case "forName(Ljava/lang/String;ZLjava/lang/ClassLoader;)Ljava/lang/Class;": {
                String cn = val(a.getObjectArg(0)).replace('.', '/');
                if (cn.matches("b/d\\d+") && chunk(cn) == null) {
                    System.out.println("[JNI] forName(" + cn + ") -> ClassNotFoundException (end of chunk list)");
                    vm.throwException(cls("java/lang/ClassNotFoundException").newObject(cn));
                    return null;
                }
                return cls(cn);
            }
        }
        // ---- PackageManager / package identity
        switch (name) {
            case "getPackagesForUid(I)[Ljava/lang/String;": return new ArrayObject(str(PKG));
            case "getNameForUid(I)Ljava/lang/String;": return str(PKG);
            case "getInstallerPackageName(Ljava/lang/String;)Ljava/lang/String;": return str("com.android.vending");
            case "getInstallSourceInfo(Ljava/lang/String;)Landroid/content/pm/InstallSourceInfo;": return one("isi", "android/content/pm/InstallSourceInfo");
            case "getInstallingPackageName()Ljava/lang/String;": case "getInitiatingPackageName()Ljava/lang/String;": return str("com.android.vending");
            case "myUid()I": return 10234;
            case "myPid()I": return 4321;
            case "getPackage()Ljava/lang/Package;": {
                String cn = self instanceof DvmClass ? ((DvmClass) self).getClassName() : "b/r";
                String pk = cn.contains("/") ? cn.substring(0, cn.lastIndexOf('/')).replace('/', '.') : "";
                return cls("java/lang/Package").newObject(pk);
            }
            case "getName()Ljava/lang/String;":
                if (owner.equals("java/lang/Package")) return str(val(self));
                if (self instanceof DvmClass) return str(((DvmClass) self).getClassName().replace('/', '.'));
                break;
            case "getClassLoader()Ljava/lang/ClassLoader;": return one("pcl", "dalvik/system/PathClassLoader");
        }
        // ---- ApplicationInfo fields
        if (owner.equals("android/content/pm/ApplicationInfo")) {
            switch (name) {
                case "sourceDir:Ljava/lang/String;": case "publicSourceDir:Ljava/lang/String;": return str(APKDIR + "/base.apk");
                case "nativeLibraryDir:Ljava/lang/String;": return str(APKDIR + "/lib/arm64");
                case "dataDir:Ljava/lang/String;": return str(DATA);
                case "packageName:Ljava/lang/String;": case "processName:Ljava/lang/String;": return str(PKG);
                case "className:Ljava/lang/String;": return str("com.stationdm.bluelink.app.SDMApplication");
                case "splitSourceDirs:[Ljava/lang/String;": case "splitPublicSourceDirs:[Ljava/lang/String;":
                    return new ArrayObject(str(APKDIR + "/split_config.arm64_v8a.apk"), str(APKDIR + "/split_config.en.apk"), str(APKDIR + "/split_config.xxhdpi.apk"));
                case "flags:I": return 0x38c8be44 & ~0x2; // not DEBUGGABLE
                case "targetSdkVersion:I": return 35;
                case "minSdkVersion:I": return 31;
                case "uid:I": return 10234;
            }
        }
        // ---- Build
        if (owner.equals("android/os/Build$VERSION")) {
            switch (name) {
                case "SDK_INT:I": return Integer.getInteger("sdk", 33);
                case "RELEASE:Ljava/lang/String;": return str("13");
                case "PREVIEW_SDK_INT:I": return 0;
                case "CODENAME:Ljava/lang/String;": return str("REL");
            }
        }
        return NO;
    }
}
