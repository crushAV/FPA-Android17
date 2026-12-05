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
    /**
     * 加载AppInPack相关内容。
     */
    public static void loadAppInPack(ClassLoader appClassLoader, ApplicationInfo info){
        AppEnv.processName = AppUtils.getProcessName();
        AppEnv.appClassLoader = appClassLoader;
        AppEnv.baseApp = info;
        AppEnv.packageName = info.packageName;
        AppEnv.selfApk = info.sourceDir;

        Log.d("FPA", "FPA Load InPack: pkg=" + AppEnv.packageName + ",proc=" + AppEnv.processName);

        if (Process.myUid() % 100000 == 0) {
            Log.d("FPA", "do not init isolated process");
            return;
        }
        FPAInit.startInit();
    }
}
