package fpa.core;

/**
 * 负责NativeCalls相关逻辑。
 */
public class NativeCalls {
    /** JNI_OnLoad 阶段生成的能力自检字符串，格式 key=value;... */
    public static native String self_check();
    /** 设置 native 侧直接落盘的 FPA 日志文件路径（避免进程被强杀时诊断丢失）。 */
    public static native void set_log_path(String path);
    /** 仅对已知加固壳启用自杀链接管与 seccomp 状态隐藏，普通应用不启用。 */
    public static native void set_shell_guard(boolean enable);
    /** XPatch PLT 档非阻塞 raw svc 观察器；成功返回 true。 */
    public static native boolean install_svc_observer(String source, String target);
    //seccomp
    public static native boolean enable_io_redirect(String source, String target);
    // mix
    public static native boolean enable_io_redirect_mix(String source, String target);
    /**
     * dobby 档完整 IO 重定向（openat/open/fopen/openat2 + stat 伪装 + maps 过滤）。
     */
    public static native boolean enable_io_redirect_dobby(String source, String target);
    /**
     * XPatch mix 档：dobby 完整重定向 + GOT/PLT 兜底（与上游最新一致）。
     */
    public static native boolean enable_io_redirect_xp_mix(String source, String target);
    /**
     * XPatch 引擎的 GOT/PLT 重定向。
     */
    public static native boolean enable_io_redirect_plt(String source, String target);
    /**
     * NPatch 引擎的 libc open/stat 重定向。
     */
    public static native boolean enable_io_redirect_np(String source, String target);
    /** NPatch 360 类加固壳的 minimal 路径：只挂 open/openat/fopen，不碰 stat/maps。 */
    public static native boolean enable_io_redirect_np_minimal(String source, String target);
    /** NPatch Seccomp 档在模块原生库延迟加载后刷新受信任模块范围。 */
    public static native boolean refresh_seccomp_module_ranges();
    /**
     * NPatch 4 档（Seccomp）：纯 Seccomp-BPF + SIGSYS 信号处理的文件重定向，
     * 不 inline hook 任何 libc 函数。
     */
    public static native boolean enable_io_redirect_seccomp_np(String source, String target);
    /**
     * Binder 层过签：拦截 libbinder 的 ioctl，原地改写 PM 查询应答。
     *
     * @param target              目标应用包名
     * @param hasCertCode         IPackageManager.hasSigningCertificate 的 transaction code，未知传 -1
     * @param checkSigsCode       checkSignatures 的 transaction code，未知传 -1
     * @param getInfoCode         getPackageInfo 的 transaction code，未知传 -1
     * @param getInfoVersionedCode getPackageInfoVersioned 的 transaction code，未知传 -1
     * @param checkUidSigsCode    checkUidSignatures 的 transaction code，未知传 -1
     * @param hasUidCertCode      hasUidSigningCertificate 的 transaction code，未知传 -1
     * @param level               档位
     */
    public static native boolean enable_got_binder(String target, int hasCertCode,
                                                   int checkSigsCode, int getInfoCode,
                                                   int getInfoVersionedCode,
                                                   int checkUidSigsCode,
                                                   int hasUidCertCode, int level);
    /**
     * 从 IPackageManager$Stub 读取 TRANSACTION_* 静态字段，供 Java 反射失败时兜底。
     */
    public static native int read_pm_transaction_code(String fieldName);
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
