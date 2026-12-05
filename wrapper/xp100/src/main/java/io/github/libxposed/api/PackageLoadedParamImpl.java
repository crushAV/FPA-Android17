package io.github.libxposed.api;

import android.content.pm.ApplicationInfo;

import fpa.hook.AppEnv;

public class PackageLoadedParamImpl implements XposedModuleInterface.PackageLoadedParam {
    @Override
    public String getPackageName() {
        return AppEnv.packageName;
    }

    @Override
    public ApplicationInfo getApplicationInfo() {
        return AppEnv.baseApp;
    }

    @Override
    public ClassLoader getDefaultClassLoader() {
        return ClassLoader.getSystemClassLoader();
    }

    @Override
    public ClassLoader getClassLoader() {
        return AppEnv.appClassLoader;
    }

    @Override
    public boolean isFirstPackage() {
        return true;
    }
}
