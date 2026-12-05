package fun.fpa.scope;

import android.os.Binder;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;

import fpa.remote.IRemoteAccessService;

/**
 * RemoteAccessService 服务，负责后台处理或进程通信逻辑。
 */
final class RemoteAccessService extends IRemoteAccessService.Stub {
    private final ModuleXposedServiceSupport moduleXposedServiceSupport;

    /**
     * 初始化RemoteAccessService实例。
     */
    RemoteAccessService(ModuleXposedServiceSupport moduleXposedServiceSupport) {
        this.moduleXposedServiceSupport = moduleXposedServiceSupport;
    }

    /**
     * 处理enforceCallerAllowed相关逻辑。
     */
    private void enforceCallerAllowed(String modulePackageName) throws RemoteException {
        moduleXposedServiceSupport.enforceRemoteAccessAllowed(Binder.getCallingUid(), modulePackageName);
    }

    /**
     * 处理requestRemotePreferences相关逻辑。
     */
    @Override
    public Bundle requestRemotePreferences(String modulePackageName, String group) throws RemoteException {
        enforceCallerAllowed(modulePackageName);
        return moduleXposedServiceSupport.requestRemotePreferencesForBridge(modulePackageName, group);
    }

    /**
     * 更新RemotePreferences相关状态。
     */
    @Override
    public void updateRemotePreferences(String modulePackageName, String group, Bundle diff) throws RemoteException {
        enforceCallerAllowed(modulePackageName);
        moduleXposedServiceSupport.updateRemotePreferencesForBridge(modulePackageName, group, diff);
    }

    /**
     * 移除RemotePreferences相关内容。
     */
    @Override
    public void deleteRemotePreferences(String modulePackageName, String group) throws RemoteException {
        enforceCallerAllowed(modulePackageName);
        moduleXposedServiceSupport.deleteRemotePreferencesForBridge(modulePackageName, group);
    }

    /**
     * 处理listRemoteFiles相关逻辑。
     */
    @Override
    public String[] listRemoteFiles(String modulePackageName) throws RemoteException {
        enforceCallerAllowed(modulePackageName);
        return moduleXposedServiceSupport.listRemoteFilesForBridge(modulePackageName);
    }

    /**
     * 打开RemoteFile相关内容。
     */
    @Override
    public ParcelFileDescriptor openRemoteFile(String modulePackageName, String name) throws RemoteException {
        enforceCallerAllowed(modulePackageName);
        return moduleXposedServiceSupport.openRemoteFileForBridge(modulePackageName, name);
    }

    /**
     * 移除RemoteFile相关内容。
     */
    @Override
    public boolean deleteRemoteFile(String modulePackageName, String name) throws RemoteException {
        enforceCallerAllowed(modulePackageName);
        return moduleXposedServiceSupport.deleteRemoteFileForBridge(modulePackageName, name);
    }
}

