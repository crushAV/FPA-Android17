package fpa.core.signbypass;

import fpa.core.NativeCalls;
import fpa.core.diagnostics.DiagnosticEvents;
import fpa.hook.AppEnv;
import fpa.hook.FPAHook;

/**
 * Binder 层过签引擎：mix 档的修复版。
 *
 * 与 mix 档能力一致（seccomp syscall 重定向 + Java 层签名替换），
 * 但 binder 部分换成原地改写：只改应答缓冲区的内容，
 * 不替换 data.ptr.buffer 指针，因而不破坏驱动侧的 buffer 归属。
 *
 * 与其它引擎互斥。
 */
class GotBinderSignBypass extends BaseNativeSignBypass {

    private static final String TAG = "FPAGotBinder";

    private final int level;

    GotBinderSignBypass(int level) {
        this.level = level;
    }

    @Override
    public void enable() throws Exception {
        // Java 层先装上，保证 PackageInfo 反序列化时签名已被替换。
        PMSignBypass.enableSignBypassByHook();

        String target = getRedirectTarget();
        if (!hasUsableRedirect(target)) {
            FPAHook.log0(TAG, "skip: no usable redirect target");
            return;
        }

        // seccomp 是过签主力：拦 openat 等 syscall，把补丁包路径换成原包。
        // 与 mix 档同一套实现，只是不装它会换指针的旧 binder 改写。
        boolean seccompOk;
        try {
            seccompOk = NativeCalls.enable_binder_engine(AppEnv.selfApk, target);
        } catch (UnsatisfiedLinkError e) {
            FPAHook.log0(TAG, "seccomp entry missing: " + e);
            return;
        }
        DiagnosticEvents.record("bypass", "native_redirect", seccompOk ? "ok" : "failed",
                "engine=gotbinder type=" + level + " method=mix_seccomp");
        FPAHook.log0(TAG, "seccomp redirect=" + seccompOk + " " + AppEnv.selfApk + " -> " + target);

        // binder 层：按 cookie 配对，原地改写固定长度的 PM 查询应答。
        int hasCertCode = transactionCode("hasSigningCertificate");
        int checkSigsCode = transactionCode("checkSignatures");
        int getInfoCode = transactionCode("getPackageInfo");

        try {
            boolean binderOk = NativeCalls.enable_got_binder(AppEnv.packageName,
                    hasCertCode, checkSigsCode, getInfoCode, level);
            DiagnosticEvents.record("bypass", "got_binder_hook", binderOk ? "ok" : "failed",
                    "level=" + level + " hasCert=" + hasCertCode + " checkSigs=" + checkSigsCode
                            + " getInfo=" + getInfoCode);
            FPAHook.log0(TAG, "binder=" + binderOk
                    + " level=" + level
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
