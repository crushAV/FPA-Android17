package android.content.pm;

import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;

public interface IPackageManager extends IInterface {
    ApplicationInfo getApplicationInfo(String packageName, long flags, int userId);
    ParceledListSlice<PackageInfo> getInstalledPackages(long flags, int userId);
    PackageInfo getPackageInfo(String packageName, long flags, int userId);
    String[] getPackagesForUid(int uid);
    boolean performDexOptMode(String packageName, boolean checkProfiles,
                              String targetCompilerFilter, boolean force, boolean bootComplete, String splitName);
    IPackageInstaller getPackageInstaller();


    abstract class Stub extends Binder implements IPackageManager {
        public static IPackageManager asInterface(IBinder obj) {
            throw new UnsupportedOperationException();
        }
    }
}
