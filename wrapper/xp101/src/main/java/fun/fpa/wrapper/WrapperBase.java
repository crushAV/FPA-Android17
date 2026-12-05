package fun.fpa.wrapper;

import io.github.libxposed.api.LSPModernModuleLoader;

public class WrapperBase {
    public static void postInit() {

    }

    public static void loadModule(String apkPath, ClassLoader moduleClassLoader) {
        LSPModernModuleLoader.doLoadApk(apkPath, moduleClassLoader);
    }
}
