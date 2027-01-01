// IRemoteService.aidl
package fun.fpa;

import fun.fpa.RemoteInstallResult;
import fun.fpa.RemoteUserInfo;

// Declare any non-default types here with import statements

interface IRemoteService {
     void destroy() = 16777114;

     void exit() = 1;

     RemoteInstallResult installApk(String path) = 16;

     void uninstallApk(String packageName) = 17;

     String doDexOpt(String pkgName) = 18;

     RemoteInstallResult installApks(in String[] paths) = 20;

     void refreshXposedServices() = 21;

     String getBuildNonce() = 22;

     IBinder getRemoteAccessBinder() = 23;

     List<RemoteUserInfo> getUsers() = 24;

     int[] getPackageInstalledUsers(String packageName) = 25;

     RemoteInstallResult installExistingPackageAsUser(String packageName, int userId) = 26;

     void forceStopPackage(String pkgName) = 27;
}