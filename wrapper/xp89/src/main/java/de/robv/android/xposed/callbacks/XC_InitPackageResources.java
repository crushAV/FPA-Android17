package de.robv.android.xposed.callbacks;

import de.robv.android.xposed.IXposedHookInitPackageResources;

public abstract class XC_InitPackageResources implements IXposedHookInitPackageResources {
    @SuppressWarnings("deprecation")
    public XC_InitPackageResources() {
        super();
    }
    public XC_InitPackageResources(int priority) {

    }

    public static final class InitPackageResourcesParam{
        public String packageName;
    }
}
