package fun.fpa.wrapper;

import cc.hicore.xp102.ModuleLoaderV2;

public class WrapperBase {
    public static void postInit() {
    }

    public static void loadModule(String apkPath, ClassLoader moduleClassLoader) {
        ModuleLoaderV2.doLoadApk(apkPath, moduleClassLoader);
    }
}
