package cc.hicore.xp102;

import android.app.AppComponentFactory;
import android.content.pm.ApplicationInfo;

import fpa.hook.AppEnv;
import io.github.libxposed.api.XposedModuleInterface;

public class PackageLoadedParamImpl implements XposedModuleInterface.PackageReadyParam {
    @Override
    public String getPackageName() {
        return AppEnv.packageName;
    }

    @Override
    public ApplicationInfo getApplicationInfo() {
        return AppEnv.baseApp;
    }

    @Override
    public boolean isFirstPackage() {
        return true;
    }

    @Override
    public ClassLoader getDefaultClassLoader() {
        return AppEnv.appClassLoader;
    }

    @Override
    public ClassLoader getClassLoader() {
        return AppEnv.appClassLoader;
    }

    @Override
    public AppComponentFactory getAppComponentFactory() {
        return null;
    }
}
