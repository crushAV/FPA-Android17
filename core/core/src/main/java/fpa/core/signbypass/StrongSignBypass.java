package fpa.core.signbypass;

import fpa.core.NativeCalls;
import fpa.core.diagnostics.DiagnosticEvents;
import fpa.hook.AppEnv;
import fpa.hook.FPAHook;

/**
 * FPA 强档（Android 17 推荐）：mix seccomp 重定向 + 原地 binder 改写 + 完整 Java 覆盖。
 *
 * 与 mix 档的区别是不再安装会替换 data.ptr.buffer 指针的旧 binder 实现，
 * 改为复用 GOTBinder 的原地改写，避免 Android 17 驱动按原指针归还 buffer 时崩溃；
 * Java 层按 auto 策略解析为 FULL 增强，补齐 getPackageInfo / 摘要 / InstallSourceInfo。
 */
class StrongSignBypass extends BaseNativeSignBypass {

    private static final String TAG = "FPAStrong";

    @Override
    public boolean enable() throws Exception {
        // Java 层先装上，保证 PackageInfo 反序列化时签名已被替换。
        PMSignBypass.enableSignBypassByHook();
        try {
            // 补丁清单把 appComponentFactory 改成了 fpa.AppEntry；系统缓存里的
            // ApplicationInfo 在我们的工厂被实例化前仍是补丁值。爱加密企业版等壳会
            // 主动查询 ApplicationInfo / 反序列化结果做重打包检测，这里统一恢复为原壳类名。
            AppInfoCompatHooks.installFactoryHooks();
        } catch (Throwable t) {
            FPAHook.log0(TAG, "hide appComponentFactory failed: " + t);
        }

        String target = getRedirectTarget();
        if (!hasUsableRedirect(target)) {
            FPAHook.log0(TAG, "skip: no usable redirect target");
            return true;
        }

        boolean seccompOk;
        try {
            // mix seccomp 重定向，但不装会换指针的旧 binder 实现。
            seccompOk = NativeCalls.enable_binder_engine(AppEnv.selfApk, target);
        } catch (UnsatisfiedLinkError e) {
            FPAHook.log0(TAG, "seccomp entry missing: " + e);
            return false;
        }
        DiagnosticEvents.record("bypass", "native_redirect", seccompOk ? "ok" : "failed",
                "engine=fpa type=" + AppEnv.BYPASS_SIGN_STRONG
                        + " method=mix_seccomp_strong source=" + AppEnv.selfApk + " target=" + target);
        FPAHook.log0(TAG, "strong seccomp redirect=" + seccompOk + " " + AppEnv.selfApk + " -> " + target);
        if (!seccompOk) {
            DiagnosticEvents.record("bypass", "native_redirect_fallback", "degraded",
                    "engine=fpa type=" + AppEnv.BYPASS_SIGN_STRONG
                            + " fallback=java_got_binder reason=seccomp_install_failed");
            FPAHook.log0(TAG, "seccomp unavailable, continue with java + got binder fallback");
        }

        PackageTransactionCodes codes = PackageTransactionCodes.resolve();
        String codeStatus = codes.allResolved() ? "ok" : "degraded";
        DiagnosticEvents.record("bypass", "transaction_codes", codeStatus, codes.describe());
        boolean binderOk = false;
        try {
            binderOk = NativeCalls.enable_got_binder(AppEnv.packageName,
                    codes.hasSigningCertificate, codes.checkSignatures,
                    codes.getPackageInfo, codes.getPackageInfoVersioned,
                    codes.checkUidSignatures, codes.hasUidSigningCertificate,
                    AppEnv.BYPASS_SIGN_STRONG);
            String hookStatus = binderOk && codes.allResolved() ? "ok"
                    : (binderOk ? "degraded" : "failed");
            DiagnosticEvents.record("bypass", "got_binder_hook", hookStatus,
                    "engine=fpa type=" + AppEnv.BYPASS_SIGN_STRONG
                            + " " + codes.describe());
            FPAHook.log0(TAG, "binder=" + binderOk
                    + " " + codes.describe());
        } catch (UnsatisfiedLinkError e) {
            FPAHook.log0(TAG, "binder entry missing: " + e);
        }
        return seccompOk || binderOk;
    }
}
