package io.github.libxposed.api;

import fpa.hook.AppEnv;

public class ModuleLoadedParamImpl implements XposedModuleInterface.ModuleLoadedParam {
    @Override
    public boolean isSystemServer() {
        return false;
    }

    @Override
    public String getProcessName() {
        return AppEnv.processName;
    }
}
