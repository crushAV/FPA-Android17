package android.content.pm;

import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;

public interface IPackageInstaller extends IInterface {
    void abandonSession(int sessionId);
    int createSession(PackageInstaller.SessionParams params, String installerPackageName,
                      String installerAttributionTag, int userId);
    IPackageInstallerSession openSession(int sessionId);
    ParceledListSlice getAllSessions(int userId);
    ParceledListSlice getMySessions(String installerPackageName, int userId);

    abstract class Stub extends Binder implements IPackageInstaller {
        public static IPackageInstaller asInterface(IBinder obj) {
            throw new UnsupportedOperationException();
        }
    }
}