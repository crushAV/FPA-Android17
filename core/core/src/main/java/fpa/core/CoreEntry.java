package fpa.core;

import android.content.pm.ApplicationInfo;
import android.os.Process;
import android.util.Log;

import fpa.hook.AppEnv;
import fpa.utils.AppUtils;

/**
 * CoreEntry 入口类，负责初始化或启动流程。
 */
public class CoreEntry {
    private static void bindAppEnv(ClassLoader appClassLoader, ApplicationInfo info) {
        AppEnv.processName = AppUtils.getProcessName();
        AppEnv.appClassLoader = appClassLoader;
        AppEnv.baseApp = info;
        AppEnv.packageName = info.packageName;
        AppEnv.selfApk = info.sourceDir;
    }

    /**
     * 加固壳前最小初始化：只做配置读取、hook_core/core.so 加载和签名绕过，
     * 让壳的 native 自校验读到原包；Context/Instrumentation/模块等仍延后到 loadAppInPack。
     */
    public static void preShellInit(ClassLoader appClassLoader, ApplicationInfo info) {
        bindAppEnv(appClassLoader, info);
        Log.d("FPA", "FPA PreShell InPack: pkg=" + AppEnv.packageName + ",proc=" + AppEnv.processName);
        if (Process.myUid() % 100000 == 0) {
            Log.d("FPA", "do not init isolated process");
            return;
        }
        AppEnv.preShellActive = true;
        FPAInit.startPreShellInit();
    }

    /**
     * 加载AppInPack相关内容。
     */
    public static void loadAppInPack(ClassLoader appClassLoader, ApplicationInfo info){
        bindAppEnv(appClassLoader, info);

        Log.d("FPA", "FPA Load InPack: pkg=" + AppEnv.packageName + ",proc=" + AppEnv.processName);

        if (Process.myUid() % 100000 == 0) {
            Log.d("FPA", "do not init isolated process");
            return;
        }
        AppEnv.preShellActive = false;
        FPAInit.startInit();
    }
}
