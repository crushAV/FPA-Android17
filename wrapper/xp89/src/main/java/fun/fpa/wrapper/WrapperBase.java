package fun.fpa.wrapper;

import de.robv.android.xposed.LegacyXposedModuleLoader;
import fpa.core.wrapper.WrapperBridge;

public class WrapperBase {
    public static WrapperBridge postInit() {
        return new WrapperBridgeImpl();
    }

    public static void loadModule(String apkPath, ClassLoader moduleClassLoader) {
        LegacyXposedModuleLoader.loadForApk(apkPath, moduleClassLoader);
    }
}
