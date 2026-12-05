package cc.hicore.xp102;

import fpa.hook.AppEnv;
import io.github.libxposed.api.XposedModuleInterface;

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
