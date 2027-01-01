package fpa.hook;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.Signature;

import java.util.List;

import fpa.core.module.RemoteModule;

/**
 * 运行时环境容器，用于保存 Hook 核心与模块加载流程共享的进程级状态。
 */
public class AppEnv {
    public static String packageName;
    public static String processName;

    public static ApplicationInfo baseApp;
    public static String selfApk;
    public static String source_apk_path;
    public static String o_apk_path;

    public static ClassLoader appClassLoader;

    public static Context appContext;

    public static Signature[] signatures;
    /** 官方签名的一次性不可变快照；启动时由 FPAInit 捕获，后续签名替换统一读取。 */
    public static fpa.core.signbypass.SignatureSnapshot signatureSnapshot;

    /** 过签引擎：FPA / NPatch / XPatch。 */
    public static final int BYPASS_ENGINE_FPA = 0;
    public static final int BYPASS_ENGINE_NPATCH = 1;
    public static final int BYPASS_ENGINE_XPATCH = 2;
    /** Binder 层过签：拦截 libbinder ioctl，原地改写 PM 查询应答。 */
    public static final int BYPASS_ENGINE_GOTBINDER = 3;

    public static final int BYPASS_SIGN_DISABLE = 0;
    public static final int BYPASS_SIGN_SECCOMP = 1;
    public static final int BYPASS_SIGN_HOOK = 2;
    public static final int BYPASS_SIGN_MIX = 3;
    public static final int BYPASS_SIGN_PLT = 4;

    public static int sign_bypass_engine;
    public static int sign_bypass_type;
    public static ClassLoader hook_core_cl;

    public static List<RemoteModule> modules; // <packageName, apkPath>
    public static int core_ver = 1;
    public static boolean dynamicMode;
    /** 独立模式：补丁包不依赖 FPA 管理器，模块只从包内读取。 */
    public static boolean standalone;
    public static boolean fp;
    /**
     * 过签增强层：把应用自算的签名指纹也统一成官方值。
     *
     * 默认关闭。它 hook 的 MessageDigest.digest 是启动期高频调用，
     * 无条件开启会让部分应用（如 com.snda.wifilocating）启动卡死。
     */
    public static boolean sign_bypass_enhance;

    /**
     * 该档位是否需要原包副本（fpa/source.apk）。
     *
     * 原包副本只用于 native IO 重定向和动态加载，none 档两者都不用。
     */
    public static boolean needsOriginApk() {
        if (dynamicMode) {
            return true;
        }
        return sign_bypass_type > BYPASS_SIGN_DISABLE;
    }
    public static long read_version_code = -1;
    public static String buildNonce;


    /**
     * 判断当前进程是否为目标应用主进程。
     */
    public static boolean isInMainProc(){
        return packageName != null && packageName.equals(processName);
    }

}
