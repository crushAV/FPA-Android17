package fun.fpa.scope;

import android.content.ComponentName;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.util.Log;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import fun.fpa.BuildConfig;
import fun.fpa.IRemoteService;
import fun.fpa.helper.ShizukuHelper;
import rikka.shizuku.Shizuku;

/**
 * 负责DaemonServiceController相关逻辑。
 */
public final class DaemonServiceController {
    public static final String ACTION_WARM_UP_MANAGER_PROCESS = BuildConfig.APPLICATION_ID + ".action.WARM_UP_MANAGER_PROCESS";
    private static final String TAG = "FPADaemonController";
    private static final AtomicReference<IRemoteService> CACHED_REMOTE_SERVICE = new AtomicReference<>();

    /**
     * 初始化DaemonServiceController实例。
     */
    private DaemonServiceController() {
    }

    /**
     * 创建UserServiceArgs相关内容。
     */
    public static Shizuku.UserServiceArgs createUserServiceArgs() {
        return new Shizuku.UserServiceArgs(new ComponentName(BuildConfig.APPLICATION_ID, FPADaemonService.class.getName()))
                .daemon(true)
                .processNameSuffix("fpad")
                .debuggable(BuildConfig.DEBUG)
                .version(BuildConfig.BUILD_NONCE.hashCode());
    }

    /** Value passed to Shizuku UserServiceArgs.version(), derived from {@link BuildConfig#BUILD_NONCE}. */
    public static int getUserServiceVersionCode() {
        return BuildConfig.BUILD_NONCE.hashCode();
    }

    /**
     * 获取CachedRemoteService相关信息。
     */
    public static IRemoteService getCachedRemoteService() {
        IRemoteService service = CACHED_REMOTE_SERVICE.get();
        if (service == null) {
            return null;
        }
        IBinder binder = service.asBinder();
        if (binder == null || !binder.pingBinder()) {
            CACHED_REMOTE_SERVICE.compareAndSet(service, null);
            return null;
        }
        return service;
    }

    /**
     * 处理cacheRemoteService相关逻辑。
     */
    public static void cacheRemoteService(IRemoteService service) {
        CACHED_REMOTE_SERVICE.set(service);
        if (service == null || service.asBinder() == null) {
            return;
        }
        try {
            IBinder binder = service.asBinder();
            binder.linkToDeath(() -> CACHED_REMOTE_SERVICE.compareAndSet(service, null), 0);
        } catch (Throwable e) {
            Log.w(TAG, "Failed to observe daemon binder death", e);
        }
    }

    /**
     * 处理peekRunningRemoteService相关逻辑。
     */
    public static IRemoteService peekRunningRemoteService(int timeoutSeconds) {
        IRemoteService cached = getCachedRemoteService();
        if (cached != null) {
            return cached;
        }
        if (!ShizukuHelper.isEnabled() || !ShizukuHelper.hasPermission()) {
            return null;
        }
        try {
            return bindRemoteService(createUserServiceArgs(), timeoutSeconds, false);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    /**
     * 处理connectDaemonInBackground相关逻辑。
     */
    public static void connectDaemonInBackground() {
        new Thread(() -> {
            if (!ShizukuHelper.isEnabled() || !ShizukuHelper.hasPermission()) {
                return;
            }
            try {
                bindRemoteService(createUserServiceArgs(), 10, true);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Throwable e) {
                Log.w(TAG, "Failed to connect daemon in background", e);
            }
        }, "fpa-daemon-connect").start();
    }

    /**
     * 绑定RemoteService相关对象或状态。
     */
    public static IRemoteService bindRemoteService(Shizuku.UserServiceArgs args, int timeoutSeconds) throws InterruptedException {
        return bindRemoteService(args, timeoutSeconds, true);
    }

    /**
     * 绑定RemoteService相关对象或状态。
     */
    private static IRemoteService bindRemoteService(Shizuku.UserServiceArgs args, int timeoutSeconds, boolean startIfNeeded) throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<IRemoteService> serviceRef = new AtomicReference<>();
        ServiceConnection connection = new ServiceConnection() {
            /**
             * 处理onServiceConnected相关回调。
             */
            @Override
            public void onServiceConnected(ComponentName name, IBinder service) {
                if (service != null && service.pingBinder()) {
                    IRemoteService remoteService = IRemoteService.Stub.asInterface(service);
                    cacheRemoteService(remoteService);
                    serviceRef.set(remoteService);
                }
                latch.countDown();
            }

            /**
             * 处理onServiceDisconnected相关回调。
             */
            @Override
            public void onServiceDisconnected(ComponentName name) {
                latch.countDown();
            }
        };
        try {
            if (startIfNeeded) {
                Shizuku.bindUserService(args, connection);
            } else {
                if (Shizuku.getVersion() < 12 || Shizuku.peekUserService(args, connection) == -1) {
                    return null;
                }
            }
            if (!latch.await(timeoutSeconds, TimeUnit.SECONDS)) {
                return null;
            }
            return serviceRef.get();
        } finally {
            try {
                Shizuku.unbindUserService(args, connection, false);
            } catch (Throwable ignored) {
            }
        }
    }
}

