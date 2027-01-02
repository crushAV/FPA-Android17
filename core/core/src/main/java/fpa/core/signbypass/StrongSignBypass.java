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
    public void enable() throws Exception {
        // Java 层先装上，保证 PackageInfo 反序列化时签名已被替换。
        PMSignBypass.enableSignBypassByHook();

        String target = getRedirectTarget();
        if (!hasUsableRedirect(target)) {
            FPAHook.log0(TAG, "skip: no usable redirect target");
            return;
        }

        boolean seccompOk;
        try {
            // mix seccomp 重定向，但不装会换指针的旧 binder 实现。
            seccompOk = NativeCalls.enable_binder_engine(AppEnv.selfApk, target);
        } catch (UnsatisfiedLinkError e) {
            FPAHook.log0(TAG, "seccomp entry missing: " + e);
            return;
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

        int hasCertCode = transactionCode("hasSigningCertificate");
        int checkSigsCode = transactionCode("checkSignatures");
        int getInfoCode = transactionCode("getPackageInfo");
        try {
            boolean binderOk = NativeCalls.enable_got_binder(AppEnv.packageName,
                    hasCertCode, checkSigsCode, getInfoCode, AppEnv.BYPASS_SIGN_STRONG);
            DiagnosticEvents.record("bypass", "got_binder_hook", binderOk ? "ok" : "failed",
                    "engine=fpa type=" + AppEnv.BYPASS_SIGN_STRONG
                            + " hasCert=" + hasCertCode + " checkSigs=" + checkSigsCode
                            + " getInfo=" + getInfoCode);
            FPAHook.log0(TAG, "binder=" + binderOk
                    + " hasCert=" + hasCertCode
                    + " checkSigs=" + checkSigsCode
                    + " getInfo=" + getInfoCode);
        } catch (UnsatisfiedLinkError e) {
            FPAHook.log0(TAG, "binder entry missing: " + e);
        }
    }

    /**
     * 读 IPackageManager$Stub 的 TRANSACTION_ 常量；取不到返回 -1。
     */
    private static int transactionCode(String method) {
        String field = "TRANSACTION_" + method;
        try {
            Class<?> stub = Class.forName("android.content.pm.IPackageManager$Stub");
            return stub.getDeclaredField(field).getInt(null);
        } catch (Throwable t) {
            FPAHook.log0(TAG, "read " + field + " failed: " + t);
            return -1;
        }
    }
}
