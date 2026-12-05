package cc.hicore.xp102;

import android.os.Bundle;

import io.github.libxposed.api.XposedModuleInterface;

public class HotReloadingParamImpl implements XposedModuleInterface.HotReloadingParam {
    private final Bundle extras;
    private Object savedState;

    public HotReloadingParamImpl(Bundle extras) {
        this.extras = extras;
    }

    @Override
    public Bundle getExtras() {
        return extras;
    }

    @Override
    public void setSavedInstanceState(Object outState) {
        this.savedState = outState;
    }

    public Object getSavedInstanceState() {
        return savedState;
    }
}
