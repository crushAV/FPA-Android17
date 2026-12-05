package fun.itf;

import android.content.pm.ApplicationInfo;

public interface FPAHelperEntry {
    void onEarlyInit(ApplicationInfo info);
    void onHookFrameworkDone();
    ApplicationInfo onCreateApplicationInfo(ApplicationInfo info);
}
