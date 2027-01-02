package fpa.core.signbypass;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.Signature;
import android.os.Parcel;

import java.io.File;
import java.io.FileInputStream;
import java.util.zip.ZipFile;

import fpa.core.NativeCalls;
import fpa.core.reflect.XClass;
import fpa.core.reflect.XMethod;
import fpa.hook.AppEnv;
import fpa.hook.FPAHook;

/**
 * NPatch 引擎的签名绕过，档位语义与 NPatch 一致并逐级叠加：
 *
 * 0 关闭
 * 1 basic   —— Java IO 重定向（ZipFile/FileInputStream）+ 原生 open 重定向
 * 2 high    —— 在 basic 之上补齐 getPackageArchiveInfo / hasSigningCertificate / getApplicationInfo
 * 3 extreme —— 在 high 之上 hook ApplicationInfo(Parcel)，覆盖 binder 反序列化路径
 * 4 seccomp —— 与 extreme 同级的 Java 覆盖，native 侧换用纯 Seccomp-BPF + SIGSYS 重定向
 *              （NPatch 上游 624973e3 的 SeccompV 移植；失败时回退到 open/stat 伪装实现）
 *
 * 与 FPA 引擎的差别在于：NPatch 从 Java 侧读写自己 APK 时也要拿到原始包，
 * 因此除 PM 层外还需要处理 java.io / java.util.zip 的路径。
 */
class NpSignBypass extends BaseNativeSignBypass {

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

    @Override
    public boolean enable() throws Exception {
        String target = getRedirectTarget();

        PMSignBypass.enableSignBypassByHook();

        // 与 NPatch 源码一致：没有原包时 native 重定向无法生效，只保留 Java 层。
        if (AppEnv.selfApk == null || target == null || target.isEmpty()
                || !new java.io.File(target).isFile()) {
            FPAHook.log0("FPA", "np native redirect skipped: no usable origin apk, java layer only");
            return true;
        }

        if (atLeast(type, AppEnv.BYPASS_SIGN_SECCOMP)) {
            hookJavaIo(target);
        }
        if (atLeast(type, AppEnv.BYPASS_SIGN_HOOK)) {
            hookApplicationInfo(target);
            // NPatch 的 high 档还会把读 APK 的入口一起补上。
            hookPackageArchiveInfo();
        }
        if (atLeast(type, AppEnv.BYPASS_SIGN_MIX)) {
            hookPackageInfoParcel();
        }

        boolean active;
        if (type == AppEnv.BYPASS_SIGN_PLT) {
            // 上游最新 4 档：纯 Seccomp-BPF（SIGSYS 信号处理，不 inline hook libc）
            boolean ok = NativeCalls.enable_io_redirect_seccomp_np(AppEnv.selfApk, target);
            if (ok) {
                // 再叠一层 open/stat/maps/dl_iterate 过滤（seccompV 本身不处理 maps 与 phdr 枚举）
                boolean extra = NativeCalls.enable_io_redirect_np(AppEnv.selfApk, target);
                FPAHook.log0("FPA", "np seccomp-v redirect ok (io supplement=" + extra + ") "
                        + AppEnv.selfApk + " -> " + target);
            } else {
                ok = NativeCalls.enable_io_redirect_np(AppEnv.selfApk, target);
                FPAHook.log0("FPA", "np seccomp-v unavailable, fallback io redirect ok=" + ok);
            }
            active = ok;
        } else {
            boolean ok = NativeCalls.enable_io_redirect_dobby(AppEnv.selfApk, target);
            if (!ok) {
                boolean fallback = NativeCalls.enable_io_redirect_seccomp_np(AppEnv.selfApk, target);
                if (fallback) {
                    NativeCalls.enable_io_redirect_np(AppEnv.selfApk, target);
                }
                FPAHook.log0("FPA", "np dobby failed, fallback seccomp-v ok=" + fallback);
                ok = fallback;
            }
            active = ok;
        }
        FPAHook.log0("FPA", "np bypass enabled level=" + type + " active=" + active);
        return active;
    }

    /**
     * basic：让 Java 侧读本包 APK 时拿到原始包，覆盖 ZipFile 与 FileInputStream 的构造。
     */
    void hookJavaIo(String target) {
        try {
            if (FPAHook.doHook(XClass.getInit(ZipFile.class, File.class), 0, param -> {
                // 必须先改参数再 proceed：proceed 之后再改 args 不会影响已执行的构造器。
                redirectArg(param, target);
                param.proceed();
            }) == null) {
                FPAHook.log0("FPA", "np hook ZipFile failed: doHook returned null");
            }
        } catch (Throwable t) {
            FPAHook.log0("FPA", "np hook ZipFile failed: " + t);
        }
        try {
            if (FPAHook.doHook(XClass.getInit(FileInputStream.class, File.class), 0, param -> {
                redirectArg(param, target);
                param.proceed();
            }) == null) {
                FPAHook.log0("FPA", "np hook FileInputStream failed: doHook returned null");
            }
        } catch (Throwable t) {
            FPAHook.log0("FPA", "np hook FileInputStream failed: " + t);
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
        if (path == null || !path.equals(AppEnv.selfApk)) {
            return;
        }
        param.args[0] = arg0 instanceof File ? new File(target) : target;
    }

    /**
     * high：补 getApplicationInfo 与 APK 路径访问器，让读取自身信息的路径也指向原包。
     */
    void hookApplicationInfo(String target) {
        try {
            Class<?> apm = XClass.loadEx("android.app.ApplicationPackageManager");
            if (apm == null) {
                return;
            }
            // getApplicationInfo 重载：包名匹配本应用时，把 sourceDir 指回原包。
            for (java.lang.reflect.Method m : apm.getDeclaredMethods()) {
                if (!"getApplicationInfo".equals(m.getName())) {
                    continue;
                }
                if (FPAHook.doHook(m, 0, param -> {
                    param.proceed();
                    if (param.getResult() instanceof ApplicationInfo info
                            && AppEnv.packageName.equals(info.packageName)
                            && AppEnv.selfApk != null
                            && AppEnv.selfApk.equals(info.sourceDir)) {
                        info.sourceDir = target;
                        info.publicSourceDir = target;
                    }
                }) == null) {
                    FPAHook.log0("FPA", "np hook getApplicationInfo failed: doHook returned null " + m);
                }
            }
        } catch (Throwable t) {
            FPAHook.log0("FPA", "np hook getApplicationInfo failed: " + t);
        }
        try {
            if (FPAHook.doHook(XMethod.clz("android.content.pm.PackageParser")
                    .ignoreParam().name("generatePackageInfo").get(), 0, param -> {
                param.proceed();
                if (param.getResult() instanceof PackageInfo info) {
                    hidePatchedPath(info);
                }
            }) == null) {
                FPAHook.log0("FPA", "np hook generatePackageInfo failed: doHook returned null");
            }
        } catch (Throwable t) {
            FPAHook.log0("FPA", "np hook generatePackageInfo failed: " + t);
        }
    }

    /**
     * high：getPackageArchiveInfo 读 APK 时要拿到原包内容与官方签名。
     *
     * 参考 XPatch 的做法：先把入参路径换成原包再 proceed，
     * 结果再补一次签名，覆盖应用自己拿 key 校验的场景。
     */
    void hookPackageArchiveInfo() {
        try {
            Class<?> apm = XClass.loadEx("android.app.ApplicationPackageManager");
            if (apm == null) {
                return;
            }
            for (java.lang.reflect.Method m : apm.getDeclaredMethods()) {
                if (!"getPackageArchiveInfo".equals(m.getName())) {
                    continue;
                }
                if (FPAHook.doHook(m, 0, param -> {
                    Object[] args = param.args;
                    String requested = null;
                    if (args != null && args.length > 0 && args[0] instanceof String path
                            && AppEnv.selfApk != null && AppEnv.selfApk.equals(path)
                            && AppEnv.source_apk_path != null) {
                        requested = path;
                        args[0] = AppEnv.source_apk_path;
                    }
                    param.proceed();
                    if (param.getResult() instanceof PackageInfo info) {
                        replaceArchiveSignature(info);
                    }
                    if (requested != null) {
                        FPAHook.log0("FPA", "np archive redirect " + requested + " -> " + AppEnv.source_apk_path);
                    }
                }) == null) {
                    FPAHook.log0("FPA", "np hook getPackageArchiveInfo failed: doHook returned null " + m);
                }
            }
        } catch (Throwable t) {
            FPAHook.log0("FPA", "np hook getPackageArchiveInfo failed: " + t);
        }
    }

    /**
     * 把读到的签名换成本包的官方签名；只处理本应用。
     */
    private static void replaceArchiveSignature(PackageInfo info) {
        if (info == null || !AppEnv.packageName.equals(info.packageName)) {
            return;
        }
        SignatureSnapshot snapshot = AppEnv.signatureSnapshot;
        if (snapshot == null || snapshot.isEmpty()) {
            snapshot = SignatureSnapshot.capture(AppEnv.signatures);
            AppEnv.signatureSnapshot = snapshot;
        }
        if (snapshot == null || snapshot.isEmpty()) {
            return;
        }
        if (info.signatures != null && info.signatures.length > 0) {
            info.signatures = snapshot.cloneCurrent();
        }
    }

    /**
     * extreme：覆盖 binder 反序列化得到的 PackageInfo，签名与路径一起替换。
     */
    void hookPackageInfoParcel() {
        try {
            if (FPAHook.doHook(XClass.getInit(PackageInfo.class, Parcel.class), 0, param -> {
                param.proceed();
                if (param.this0 instanceof PackageInfo info) {
                    hidePatchedPath(info);
                }
            }) == null) {
                FPAHook.log0("FPA", "np hook PackageInfo(Parcel) failed: doHook returned null");
            }
        } catch (Throwable t) {
            FPAHook.log0("FPA", "np hook PackageInfo(Parcel) failed: " + t);
        }
    }

    /**
     * 把与本包相关的 sourceDir 恢复成原始 APK 路径，供调用方读取原包内容。
     */
    private static void hidePatchedPath(PackageInfo info) {
        if (info == null || info.applicationInfo == null || AppEnv.source_apk_path == null) {
            return;
        }
        if (AppEnv.packageName.equals(info.packageName)
                && AppEnv.selfApk != null
                && AppEnv.selfApk.equals(info.applicationInfo.sourceDir)) {
            info.applicationInfo.sourceDir = AppEnv.source_apk_path;
            info.applicationInfo.publicSourceDir = AppEnv.source_apk_path;
        }
    }
}
