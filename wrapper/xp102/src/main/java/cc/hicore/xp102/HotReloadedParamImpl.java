package cc.hicore.xp102;

import java.util.List;
import java.util.Collections;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModuleInterface;

public class HotReloadedParamImpl implements XposedModuleInterface.HotReloadedParam {
    private final String processName;
    private final android.os.Bundle extras;
    private final Object savedState;
    private final List<XposedInterface.HookHandle> oldHookHandles;

    public HotReloadedParamImpl(String processName, android.os.Bundle extras,
                                 Object savedState, List<XposedInterface.HookHandle> oldHookHandles) {
        this.processName = processName;
        this.extras = extras;
        this.savedState = savedState;
        this.oldHookHandles = oldHookHandles != null ? oldHookHandles : Collections.emptyList();
    }

    @Override
    public boolean isSystemServer() {
        return false;
    }

    @Override
    public String getProcessName() {
        return processName;
    }

    @Override
    public android.os.Bundle getExtras() {
        return extras;
    }

    @Override
    public Object getSavedInstanceState() {
        return savedState;
    }

    @Override
    public List<XposedInterface.HookHandle> getOldHookHandles() {
        return oldHookHandles;
    }
}
