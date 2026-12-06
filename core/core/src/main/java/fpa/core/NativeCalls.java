package fpa.core;

/**
 * 负责NativeCalls相关逻辑。
 */
public class NativeCalls {
    //seccomp
    public static native boolean enable_io_redirect(String source, String target);
    // mix
    public static native boolean enable_io_redirect_mix(String source, String target);
    /**
     * 处理enable_io_redirect_dobby相关逻辑。
     */
    public static native void enable_io_redirect_dobby(String source, String target);
    /**
     * XPatch 引擎的 GOT/PLT 重定向。
     */
    public static native boolean enable_io_redirect_plt(String source, String target);
    /**
     * NPatch 引擎的 libc open/stat 重定向。
     */
    public static native boolean enable_io_redirect_np(String source, String target);
    /**
     * Binder 层过签：拦截 libbinder 的 ioctl，原地改写 PM 查询应答。
     *
     * @param target          目标应用包名
     * @param hasCertCode     IPackageManager.hasSigningCertificate 的 transaction code，未知传 -1
     * @param checkSigsCode   checkSignatures 的 transaction code，未知传 -1
     * @param getInfoCode     getPackageInfo 的 transaction code，未知传 -1
     * @param level           档位
     */
    public static native boolean enable_got_binder(String target, int hasCertCode,
                                                   int checkSigsCode, int getInfoCode,
                                                   int level);
    /**
     * GOTBinder 引擎的 seccomp 重定向：与 mix 档同一套 syscall 拦截，
     * 但不安装会替换 buffer 指针的旧 binder 实现。
     */
    public static native boolean enable_binder_engine(String source, String target);
    /**
     * 设置CookieTrusted相关状态。
     */
    public static native void setCookieTrusted(Object cookie);
}
