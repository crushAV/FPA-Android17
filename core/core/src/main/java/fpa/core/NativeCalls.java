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
     * 联合档：binder 拦 transaction + seccomp/stat 重定向 + GOT/PLT 改写。
     */
    public static native boolean enable_io_redirect_combined(String source, String target);
    /**
     * 设置CookieTrusted相关状态。
     */
    public static native void setCookieTrusted(Object cookie);
}
