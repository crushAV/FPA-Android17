package fpa.core.signbypass;

import android.os.Build;

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.zip.ZipFile;

import fpa.core.NativeCalls;
import fpa.core.diagnostics.DiagnosticEvents;
import fpa.core.reflect.XClass;
import fpa.hook.AppEnv;
import fpa.hook.FPAHook;

/**
 * NPatch 引擎的签名绕过，档位语义对齐 NPatch 上游并逐级叠加：
 *
 * 0 关闭
 * 1 basic   —— Java IO（ZipFile / FileInputStream / File 路径访问器）+ 原生 open/openat/fopen 重定向
 * 2 high    —— 在 basic 之上补齐原 AppComponentFactory 恢复、getPackageArchiveInfo /
 *              getPackageInfo / getApplicationInfo / hasSigningCertificate / checkSignatures
 *              与 APK 路径访问器
 * 3 extreme —— 在 high 之上补齐 PackageInfo(Parcel/Creator)（由 PMSignBypass 安装）、
 *              ApplicationInfo(Parcel) 工厂还原；native 侧追加 raw svc 观察器，360 类壳走 minimal hook
 * 4 seccomp —— 与 extreme 同级的 Java 覆盖，native 侧使用纯 Seccomp-BPF + SIGSYS 的 SeccompV，
 *              失败时回退到 extreme；模块后加载的原生库会刷新 Seccomp 受信任范围
 *
 * Java PM 层（Parcel、hasSigningCertificate、checkSignatures、getPackageArchiveInfo、
 * 摘要与安装来源）复用 FPA 已验证的 PMSignBypass；本类只补 NPatch 特有的文件 IO、
 * ApplicationInfo 外观、工厂还原与 native 分档。
 */
class NpSignBypass extends BaseNativeSignBypass {

    private static final String TAG = "FPANp";
    private static volatile boolean runtimeLoadHookInstalled;
    private static volatile Boolean cached360Protected;

    private final int type;

    private NpSignBypass(int type) {
        this.type = type;
    }

    static SignBypassLevel create(int type) {
        if (type == AppEnv.BYPASS_SIGN_DISABLE) {
            return null;
        }
        return new NpSignBypass(type);
    }

    private static boolean atLeast(int type, int level) {
        // seccomp 档与 extreme 同级，额外换 native 实现
        if (type == AppEnv.BYPASS_SIGN_PLT) {
            return level <= AppEnv.BYPASS_SIGN_MIX;
        }
        return type >= level;
    }

    private static String redirectPath() {
        if (AppEnv.o_apk_path != null && !AppEnv.o_apk_path.isEmpty()) {
            return AppEnv.o_apk_path;
        }
        return AppEnv.source_apk_path;
    }

    @Override
    public boolean enable() throws Exception {
        String target = redirectPath();
        boolean usable = hasUsableRedirect(target);

        // 全档位共用 FPA 的 Java PM 签名覆盖（Parcel / hasSigningCertificate /
        // checkSignatures / getPackageArchiveInfo / 摘要 / 安装来源）。
        PMSignBypass.enableSignBypassByHook();

        if (atLeast(type, AppEnv.BYPASS_SIGN_SECCOMP)) {
            if (usable) {
                hookJavaIo(target);
            }
            AppInfoCompatHooks.installFileAccessorHooks();
        }
        if (atLeast(type, AppEnv.BYPASS_SIGN_HOOK)) {
            // High 档补齐 NPatch 上游的严格校验入口：原工厂恢复、PM 严格查询、
            // 安装来源/摘要外观与 APK 路径访问器。
            AppInfoCompatHooks.installFactoryHooks();
            AppInfoCompatHooks.installApplicationInfoHooks();
            AppInfoCompatHooks.installApkPathHooks();
            PMSignBypass.ensureGetPackageInfoHook();
            PMSignBypass.ensureStandardEnhanceHooks();
        }

        if (!usable) {
            // 与 NPatch 上游一致：没有原包时 native 重定向无法生效，只保留 Java 层。
            FPAHook.log0(TAG, "native redirect skipped: no usable origin apk, java layer only");
            DiagnosticEvents.record("bypass", "np_engine_start", "degraded",
                    "type=" + type + " reason=origin_apk_missing");
            return true;
        }

        DiagnosticEvents.record("bypass", "np_engine_start", "running",
                "type=" + type + " source=" + AppEnv.selfApk + " target=" + target);

        boolean active;
        if (type == AppEnv.BYPASS_SIGN_PLT) {
            active = enableSeccompNative(target);
            if (!active) {
                FPAHook.log0(TAG, "np seccomp-v unavailable, fallback extreme native");
                active = enableExtremeNative(target, true);
                DiagnosticEvents.record("bypass", "np_seccomp_fallback", "degraded",
                        "to=extreme");
            }
        } else {
            active = enableExtremeNative(target, false);
        }

        DiagnosticEvents.record("bypass", "np_engine_ready", active ? "ok" : "failed",
                "type=" + type + " active=" + active + " minimal=" + is360Protected());
        FPAHook.log0(TAG, "np bypass enabled level=" + type + " active=" + active
                + " minimal=" + is360Protected());
        return active;
    }

    private static boolean isArm64RuntimeSupported() {
        if (Build.SUPPORTED_ABIS == null) {
            return false;
        }
        for (String abi : Build.SUPPORTED_ABIS) {
            if ("arm64-v8a".equals(abi)) {
                return true;
            }
        }
        return false;
    }

    /** NPatch 4 档：纯 Seccomp-BPF + SIGSYS；仅 arm64 可用。 */
    private boolean enableSeccompNative(String target) {
        if (!isArm64RuntimeSupported()) {
            FPAHook.log0(TAG, "seccomp-v skipped on non-arm64 runtime");
            return false;
        }
        boolean ok = NativeCalls.enable_io_redirect_seccomp_np(AppEnv.selfApk, target);
        if (ok) {
            // SeccompV 本身不处理 maps 与 phdr 枚举，补一层 libc 过滤。
            boolean extra = false;
            try {
                extra = NativeCalls.enable_io_redirect_np(AppEnv.selfApk, target);
            } catch (Throwable t) {
                FPAHook.log0(TAG, "seccomp-v supplement failed: " + t);
            }
            hookRuntimeLibraryLoadForSeccomp();
            DiagnosticEvents.record("bypass", "native_redirect", "ok",
                    "engine=npatch type=4 method=seccomp_v supplement=" + extra);
            FPAHook.log0(TAG, "np seccomp-v redirect ok (io supplement=" + extra + ") "
                    + AppEnv.selfApk + " -> " + target);
        }
        return ok;
    }

    private boolean enableExtremeNative(String target, boolean fallback) {
        boolean minimal = is360Protected();
        boolean ok;
        try {
            ok = minimal
                    ? NativeCalls.enable_io_redirect_np_minimal(AppEnv.selfApk, target)
                    : NativeCalls.enable_io_redirect_np(AppEnv.selfApk, target);
        } catch (Throwable t) {
            FPAHook.log0(TAG, "np native redirect failed: " + t);
            ok = false;
        }
        DiagnosticEvents.record("bypass", "native_redirect", ok ? "ok" : "failed",
                "engine=npatch type=" + type + " method=" + (minimal ? "open_minimal" : "open_full")
                        + " fallback=" + fallback);
        if (ok && atLeast(type, AppEnv.BYPASS_SIGN_MIX)) {
            // Extreme 的 raw svc 路径：当前 libfpacore 提供只读观察器，至少能把绕过
            // libc/PLT 的访问记录到诊断事件；真正的 seccomp 重定向请使用 4 档。
            try {
                boolean observer = NativeCalls.install_svc_observer(AppEnv.selfApk, target);
                DiagnosticEvents.record("bypass", "svc_observer_install",
                        observer ? "ok" : "degraded", "engine=npatch type=" + type);
            } catch (Throwable t) {
                DiagnosticEvents.record("bypass", "svc_observer_install", "degraded",
                        "engine=npatch error=" + t.getClass().getSimpleName());
            }
        }
        return ok;
    }

    /**
     * 360 类加固壳检测（对齐 NPatch is360ProtectedApk）：命中后改用 minimal native hook，
     * 避免完整 stat / maps 过滤干扰壳的完整性检查。
     */
    private static boolean is360Protected() {
        Boolean cached = cached360Protected;
        if (cached != null) {
            return cached;
        }
        boolean result = false;
        String apkPath = redirectPath();
        if (apkPath != null && !apkPath.isEmpty()) {
            try (ZipFile apk = new ZipFile(apkPath)) {
                java.util.Enumeration<? extends java.util.zip.ZipEntry> entries = apk.entries();
                while (entries.hasMoreElements()) {
                    String fullPath = entries.nextElement().getName();
                    String lower = fullPath.toLowerCase(java.util.Locale.ROOT);
                    int slash = lower.lastIndexOf('/');
                    String name = slash >= 0 ? lower.substring(slash + 1) : lower;
                    if (lower.equals("assets/libjiagu.so") || lower.startsWith("assets/qihoo/")
                            || lower.contains("/qihoo/") || name.equals(".appkey")) {
                        result = true;
                        break;
                    }
                    if (name.endsWith(".so") && (name.startsWith("libjiagu")
                            || name.equals("libprotectclass.so") || name.startsWith("libjgdtc"))) {
                        result = true;
                        break;
                    }
                }
            } catch (Throwable t) {
                FPAHook.log0(TAG, "inspect protector marker failed: " + t);
            }
        }
        if (AppEnv.baseApp != null && AppEnv.baseApp.className != null) {
            String appClass = AppEnv.baseApp.className;
            if ("com.stub.StubApp".equals(appClass) || appClass.startsWith("com.qihoo.util.StubApp")) {
                result = true;
            }
        }
        cached360Protected = result;
        return result;
    }

    /**
     * basic：让 Java 侧读本包 APK 时拿到原始包，覆盖 ZipFile 与 FileInputStream
     * 的 File/String 构造；FileDescriptor 等不相关构造保持不动。
     */
    void hookJavaIo(String target) {
        hookArchiveConstructors(ZipFile.class, target);
        hookArchiveConstructors(java.io.FileInputStream.class, target);
    }

    private static void hookArchiveConstructors(Class<?> clazz, String target) {
        for (Constructor<?> ctor : clazz.getDeclaredConstructors()) {
            Class<?>[] params = ctor.getParameterTypes();
            if (params.length == 0 || (params[0] != File.class && params[0] != String.class)) {
                continue;
            }
            try {
                if (FPAHook.doHook(ctor, 0, param -> {
                    // 必须先改参数再 proceed：proceed 之后再改 args 不会影响已执行的构造器。
                    redirectArg(param, target);
                    param.proceed();
                }) == null) {
                    FPAHook.log0(TAG, "np hook " + clazz.getSimpleName() + " failed: doHook null");
                }
            } catch (Throwable t) {
                FPAHook.log0(TAG, "np hook " + clazz.getSimpleName() + " failed: " + t);
            }
        }
    }

    /**
     * 把构造参数里的本包路径替换成原始 APK；只处理指向 selfApk 的入参，避免误伤。
     */
    private static void redirectArg(FPAHook.FPAParam param, String target) {
        if (param.args == null || param.args.length == 0) {
            return;
        }
        Object arg0 = param.args[0];
        String path = arg0 instanceof File f ? f.getPath() : arg0 instanceof String s ? s : null;
        if (path == null || AppEnv.selfApk == null) {
            return;
        }
        String normalized = path.endsWith(" (deleted)")
                ? path.substring(0, path.length() - " (deleted)".length()) : path;
        if (!normalized.equals(AppEnv.selfApk)) {
            return;
        }
        param.args[0] = arg0 instanceof File ? new File(target) : target;
    }

    /** seccomp 档：模块原生库可能在启动后才加载，加载完成后刷新 SeccompV 的模块范围。 */
    private static void hookRuntimeLibraryLoadForSeccomp() {
        if (runtimeLoadHookInstalled) {
            return;
        }
        runtimeLoadHookInstalled = true;
        try {
            Class<?> runtime = XClass.loadEx("java.lang.Runtime");
            if (runtime == null) {
                return;
            }
            boolean hookedAny = false;
            for (Method method : runtime.getDeclaredMethods()) {
                if (!"loadLibrary0".equals(method.getName()) && !"load0".equals(method.getName())) {
                    continue;
                }
                try {
                    if (FPAHook.doHook(method, 0, param -> {
                        param.proceed();
                        try {
                            NativeCalls.refresh_seccomp_module_ranges();
                        } catch (Throwable ignored) {
                        }
                    }) != null) {
                        hookedAny = true;
                    }
                } catch (Throwable ignored) {
                }
            }
            FPAHook.log0(TAG, "seccomp module refresh hook installed=" + hookedAny);
        } catch (Throwable t) {
            FPAHook.log0(TAG, "hook Runtime library load failed: " + t);
        }
    }
}
