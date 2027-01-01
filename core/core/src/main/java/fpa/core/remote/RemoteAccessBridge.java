package fpa.core.remote;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;

import java.io.FileNotFoundException;

import fpa.core.BuildConfig;
import fpa.remote.IRemoteAccessService;

/**
 * RemoteAccessBridge 桥接类，负责连接不同层级的调用逻辑。
 */
public final class RemoteAccessBridge {
    private static final String TAG = "FPARemoteAccess";
    private static final String AUTHORITY = BuildConfig.FPA_MANAGER_PACKAGE_NAME + ".FrameworkBridge";
    private static final Uri CONTENT_URI = Uri.parse("content://" + AUTHORITY);
    private static final String METHOD_GET_REMOTE_ACCESS_BINDER = "getRemoteAccessBinder";
    private static final String KEY_BINDER = "binder";
    private static final String KEY_APP_PACKAGE_NAME = "appPackageName";

    static final String KEY_PREF_MAP = "map";
    static final String KEY_PREF_BUNDLE = "bundle";
    static final String KEY_PREF_DIFF_CLEAR = "clear";
    static final String KEY_PREF_DIFF_DELETE = "delete";
    static final String KEY_PREF_DIFF_PUT = "put";

    private static final long FALLBACK_RETRY_INTERVAL_MS = 3_000L;

    private static volatile IRemoteAccessService remoteService = NoOpRemoteAccessService.INSTANCE;
    private static volatile boolean lastResolvedFallback = true;
    private static volatile long lastResolveTime;

    /**
     * 初始化RemoteAccessBridge实例。
     */
    private RemoteAccessBridge() {
    }

    /**
     * 初始化ialize相关内容。
     */
    public static void initialize(Context context) {
        if (context != null) {
            resolveRemoteService(context, true);
        }
    }

    /**
     * 获取RemotePreferences相关信息。
     */
    public static SharedPreferences getRemotePreferences(Context context, String modulePackageName, String group) {
        return new RemotePreferences(context != null ? context.getApplicationContext() : null, modulePackageName, group);
    }

    /**
     * 处理listRemoteFiles相关逻辑。
     */
    public static String[] listRemoteFiles(Context context, String modulePackageName) {
        try {
            String[] result = requireService(context).listRemoteFiles(modulePackageName);
            return result != null ? result : new String[0];
        } catch (RemoteException e) {
            onRemoteFailure(e);
            return new String[0];
        }
    }

    /**
     * 打开RemoteFile相关内容。
     */
    public static ParcelFileDescriptor openRemoteFile(Context context, String modulePackageName, String name) throws FileNotFoundException {
        try {
            IRemoteAccessService service = requireService(context);
            if (service == NoOpRemoteAccessService.INSTANCE) {
                throw new FileNotFoundException("FPA manager unavailable");
            }
            return service.openRemoteFile(modulePackageName, name);
        } catch (RemoteException e) {
            onRemoteFailure(e);
            throw new FileNotFoundException(String.valueOf(e.getMessage()));
        }
    }

    /**
     * 移除RemoteFile相关内容。
     */
    public static boolean deleteRemoteFile(Context context, String modulePackageName, String name) {
        try {
            return requireService(context).deleteRemoteFile(modulePackageName, name);
        } catch (RemoteException e) {
            onRemoteFailure(e);
            return false;
        }
    }

    /**
     * 处理requestRemotePreferences相关逻辑。
     */
    static Bundle requestRemotePreferences(Context context, String modulePackageName, String group) {
        try {
            return requireService(context).requestRemotePreferences(modulePackageName, group);
        } catch (RemoteException e) {
            onRemoteFailure(e);
            return new Bundle();
        }
    }

    /**
     * 更新RemotePreferences相关状态。
     */
    static boolean updateRemotePreferences(Context context, String modulePackageName, String group, Bundle diff) {
        try {
            IRemoteAccessService service = requireService(context);
            if (service == NoOpRemoteAccessService.INSTANCE) {
                return false;
            }
            service.updateRemotePreferences(modulePackageName, group, diff);
            return true;
        } catch (RemoteException e) {
            onRemoteFailure(e);
            return false;
        }
    }

    /**
     * 处理requireService相关逻辑。
     */
    private static IRemoteAccessService requireService(Context context) {
        Context appContext = context != null ? context.getApplicationContext() : null;
        resolveRemoteService(appContext, false);
        return remoteService;
    }

    /**
     * 处理shouldRetryResolve相关逻辑。
     */
    private static boolean shouldRetryResolve() {
        return lastResolvedFallback && SystemClock.uptimeMillis() - lastResolveTime >= FALLBACK_RETRY_INTERVAL_MS;
    }

    /**
     * 处理resolveRemoteService相关逻辑。
     */
    private static synchronized void resolveRemoteService(Context context, boolean force) {
        IRemoteAccessService current = remoteService;
        if (!force && current != null && current.asBinder().pingBinder() && !shouldRetryResolve()) {
            return;
        }
        lastResolveTime = SystemClock.uptimeMillis();
        if (context == null) {
            remoteService = NoOpRemoteAccessService.INSTANCE;
            lastResolvedFallback = true;
            return;
        }
        try {
            Bundle extras = new Bundle();
            extras.putString(KEY_APP_PACKAGE_NAME, context.getPackageName());
            Bundle reply = context.getContentResolver().call(CONTENT_URI, METHOD_GET_REMOTE_ACCESS_BINDER, null, extras);
            IBinder binder = reply != null ? reply.getBinder(KEY_BINDER) : null;
            IRemoteAccessService service = binder != null ? IRemoteAccessService.Stub.asInterface(binder) : null;
            if (service == null) {
                remoteService = NoOpRemoteAccessService.INSTANCE;
                lastResolvedFallback = true;
                return;
            }
            linkDeathRecipient(binder);
            remoteService = service;
            lastResolvedFallback = false;
        } catch (Throwable e) {
            remoteService = NoOpRemoteAccessService.INSTANCE;
            lastResolvedFallback = true;
            Log.w(TAG, "Failed to resolve remote access binder", e);
        }
    }

    /**
     * 处理linkDeathRecipient相关逻辑。
     */
    private static void linkDeathRecipient(IBinder binder) {
        try {
            binder.linkToDeath(() -> {
                remoteService = NoOpRemoteAccessService.INSTANCE;
                lastResolvedFallback = true;
            }, 0);
        } catch (Throwable e) {
            Log.w(TAG, "Failed to watch remote binder death", e);
        }
    }

    /**
     * 处理onRemoteFailure相关回调。
     */
    private static void onRemoteFailure(RemoteException e) {
        remoteService = NoOpRemoteAccessService.INSTANCE;
        lastResolvedFallback = true;
        Log.w(TAG, "Remote access call failed", e);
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
            Bundle bundle = new Bundle();
            bundle.putBundle(KEY_PREF_BUNDLE, new Bundle());
            return bundle;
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


