package fun.fpa.provider;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import fun.fpa.BuildConfig;
import fun.fpa.FPAApp;
import fun.fpa.IRemoteService;
import fun.fpa.scope.DaemonServiceController;
import fun.fpa.scope.ModuleScopeProvider;
import fpa.remote.IRemoteAccessService;

/**
 * FrameworkBridgeProvider 提供器，负责封装数据访问或能力分发逻辑。
 */
public class FrameworkBridgeProvider extends ContentProvider {
    public static final String AUTHORITY = BuildConfig.APPLICATION_ID + ".FrameworkBridge";
    public static final String METHOD_GET_REMOTE_ACCESS_BINDER = "getRemoteAccessBinder";
    private static final String KEY_BINDER = "binder";
    private static final String KEY_APP_PACKAGE_NAME = "appPackageName";
    private static final int PER_USER_RANGE = 100000;

    /**
     * 处理onCreate相关回调。
     */
    @Override
    public boolean onCreate() {
        return true;
    }

    /**
     * 处理call相关逻辑。
     */
    @Nullable
    @Override
    public Bundle call(@NonNull String method, @Nullable String arg, @Nullable Bundle extras) {
        if (!TextUtils.equals(METHOD_GET_REMOTE_ACCESS_BINDER, method)) {
            return super.call(method, arg, extras);
        }

        refreshCallerScopeIfNeeded(extras);

        IRemoteService remoteService = FPAApp.service;
        if (remoteService == null || remoteService.asBinder() == null || !remoteService.asBinder().pingBinder()) {
            remoteService = DaemonServiceController.peekRunningRemoteService(2);
        }

        Bundle result = new Bundle();
        try {
            result.putBinder(KEY_BINDER, remoteService != null ? remoteService.getRemoteAccessBinder() : NoOpRemoteAccessService.INSTANCE);
        } catch (Throwable ignored) {
            result.putBinder(KEY_BINDER, NoOpRemoteAccessService.INSTANCE);
        }
        return result;
    }

    /**
     * 刷新CallerScopeIfNeeded相关状态。
     */
    private void refreshCallerScopeIfNeeded(@Nullable Bundle extras) {
        String packageName = extras != null ? extras.getString(KEY_APP_PACKAGE_NAME) : null;
        if (TextUtils.isEmpty(packageName)) {
            return;
        }
        if (!doesCallerOwnPackage(packageName)) {
            Log.w(AUTHORITY, "Skip scope sync for non-caller package " + packageName + " uid=" + Binder.getCallingUid());
            return;
        }
        try {
            ModuleScopeProvider.syncScopeToFile(packageName, resolveCallingUserId());
        } catch (Throwable e) {
            Log.w(AUTHORITY, "Failed to sync scope for " + packageName, e);
        }
    }

    /**
     * 处理doesCallerOwnPackage相关逻辑。
     */
    private boolean doesCallerOwnPackage(@NonNull String packageName) {
        try {
            String[] packages = requireContext().getPackageManager().getPackagesForUid(Binder.getCallingUid());
            if (packages == null) {
                return false;
            }
            for (String candidate : packages) {
                if (TextUtils.equals(packageName, candidate)) {
                    return true;
                }
            }
        } catch (Exception e) {
            Log.w(AUTHORITY, "Failed to resolve caller packages", e);
        }
        return false;
    }

    /**
     * 处理resolveCallingUserId相关逻辑。
     */
    private int resolveCallingUserId() {
        return Binder.getCallingUid() / PER_USER_RANGE;
    }

    /**
     * 处理query相关逻辑。
     */
    @Nullable
    @Override
    public Cursor query(@NonNull Uri uri, @Nullable String[] projection, @Nullable String selection, @Nullable String[] selectionArgs, @Nullable String sortOrder) {
        return null;
    }

    /**
     * 获取Type相关信息。
     */
    @Nullable
    @Override
    public String getType(@NonNull Uri uri) {
        return null;
    }

    /**
     * 处理insert相关逻辑。
     */
    @Nullable
    @Override
    public Uri insert(@NonNull Uri uri, @Nullable ContentValues values) {
        return null;
    }

    /**
     * 处理delete相关逻辑。
     */
    @Override
    public int delete(@NonNull Uri uri, @Nullable String selection, @Nullable String[] selectionArgs) {
        return 0;
    }

    /**
     * 处理update相关逻辑。
     */
    @Override
    public int update(@NonNull Uri uri, @Nullable ContentValues values, @Nullable String selection, @Nullable String[] selectionArgs) {
        return 0;
    }

    /**
     * NoOpRemoteAccessService 服务，负责后台处理或进程通信逻辑。
     */
    private static final class NoOpRemoteAccessService extends IRemoteAccessService.Stub {
        private static final NoOpRemoteAccessService INSTANCE = new NoOpRemoteAccessService();

        /**
         * 处理requestRemotePreferences相关逻辑。
         */
        @Override
        public Bundle requestRemotePreferences(String modulePackageName, String group) {
            return new Bundle();
        }

        /**
         * 更新RemotePreferences相关状态。
         */
        @Override
        public void updateRemotePreferences(String modulePackageName, String group, Bundle diff) {
        }

        /**
         * 移除RemotePreferences相关内容。
         */
        @Override
        public void deleteRemotePreferences(String modulePackageName, String group) {
        }

        /**
         * 处理listRemoteFiles相关逻辑。
         */
        @Override
        public String[] listRemoteFiles(String modulePackageName) {
            return new String[0];
        }

        /**
         * 打开RemoteFile相关内容。
         */
        @Override
        public ParcelFileDescriptor openRemoteFile(String modulePackageName, String name) {
            return null;
        }

        /**
         * 移除RemoteFile相关内容。
         */
        @Override
        public boolean deleteRemoteFile(String modulePackageName, String name) {
            return false;
        }
    }
}

