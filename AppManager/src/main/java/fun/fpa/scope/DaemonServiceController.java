package fun.fpa.scope;

import android.content.ComponentName;
import android.content.ServiceConnection;
import android.os.DeadObjectException;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;

import java.util.WeakHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import fun.fpa.BuildConfig;
import fun.fpa.FPAApp;
import fun.fpa.IRemoteService;
import fun.fpa.helper.ShizukuHelper;
import rikka.shizuku.Shizuku;

/**
 * Shizuku UserService（FPA daemon）的连接与生命周期管理。
 *
 * 统一负责：持久绑定、断线自动重连、死 binder 清理、重连后重试一次远程调用。
 * 所有连接状态的变更都在主线程执行，CACHED_REMOTE_SERVICE 可在任意线程读取。
 */
public final class DaemonServiceController {
    public static final String ACTION_WARM_UP_MANAGER_PROCESS = BuildConfig.APPLICATION_ID + ".action.WARM_UP_MANAGER_PROCESS";
    private static final String TAG = "FPADaemonController";
    private static final AtomicReference<IRemoteService> CACHED_REMOTE_SERVICE = new AtomicReference<>();
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    /** 每个 binder 只注册一次死亡监听，避免重复缓存造成监听器泄漏。 */
    private static final WeakHashMap<IBinder, IBinder.DeathRecipient> DEATH_RECIPIENTS = new WeakHashMap<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final long BIND_TIMEOUT_MS = 8000L;
    private static final int MAX_RETRY = 5;

    /** 连接状态变化回调，始终在主线程触发。 */
    public interface Listener {
        void onServiceStateChanged(boolean connected);
    }

    /** 可重试的远程调用。 */
    public interface RemoteCall<T> {
        T call(IRemoteService service) throws Exception;
    }

    private static DaemonConnection activeConnection;
    private static boolean bindPending;
    private static int retryCount;
    private static boolean retryScheduled;

    private static final Runnable BIND_TIMEOUT_RUNNABLE = new Runnable() {
        @Override
        public void run() {
            if (!bindPending) {
                return;
            }
            Log.w(TAG, "bindUserService timed out");
            bindPending = false;
            dropConnectionOnMain(false);
            scheduleRetryOnMain();
        }
    };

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

    public static void addListener(Listener listener) {
        if (listener == null || LISTENERS.contains(listener)) {
            return;
        }
        LISTENERS.add(listener);
        final boolean connected = isConnected();
        MAIN.post(() -> {
            try {
                listener.onServiceStateChanged(connected);
            } catch (Throwable e) {
                Log.w(TAG, "Listener failed", e);
            }
        });
    }

    public static void removeListener(Listener listener) {
        LISTENERS.remove(listener);
    }

    private static void notifyStateChanged() {
        final boolean connected = CACHED_REMOTE_SERVICE.get() != null;
        MAIN.post(() -> {
            for (Listener listener : LISTENERS) {
                try {
                    listener.onServiceStateChanged(connected);
                } catch (Throwable e) {
                    Log.w(TAG, "Listener failed", e);
                }
            }
        });
    }

    private static boolean isServiceAlive(IRemoteService service) {
        if (service == null) {
            return false;
        }
        try {
            IBinder binder = service.asBinder();
            return binder != null && binder.pingBinder();
        } catch (Throwable e) {
            return false;
        }
    }

    /**
     * 获取仍存活的缓存服务；binder 已死亡时立即清理并触发重连。
     */
    public static IRemoteService getCachedRemoteService() {
        IRemoteService service = CACHED_REMOTE_SERVICE.get();
        if (service == null) {
            return null;
        }
        if (!isServiceAlive(service)) {
            invalidateService(service);
            return null;
        }
        if (FPAApp.service != service) {
            FPAApp.service = service;
        }
        return service;
    }

    /**
     * 当前是否已连接到存活的 daemon 服务。
     */
    public static boolean isConnected() {
        return getCachedRemoteService() != null;
    }

    /**
     * 缓存可用的远程服务，并监听 binder 死亡。
     */
    public static void cacheRemoteService(IRemoteService service) {
        if (service == null) {
            clearCachedOnMain(null);
            return;
        }
        IRemoteService previous = CACHED_REMOTE_SERVICE.getAndSet(service);
        if (previous != null && previous != service) {
            unlinkDeath(previous);
        }
        FPAApp.service = service;
        try {
            IBinder binder = service.asBinder();
            if (binder != null) {
                synchronized (DEATH_RECIPIENTS) {
                    if (!DEATH_RECIPIENTS.containsKey(binder)) {
                        IBinder.DeathRecipient recipient = () -> handleBinderDeath(service);
                        binder.linkToDeath(recipient, 0);
                        DEATH_RECIPIENTS.put(binder, recipient);
                    }
                }
            }
        } catch (Throwable e) {
            Log.w(TAG, "Failed to observe daemon binder death", e);
        }
        notifyStateChanged();
    }

    private static void unlinkDeath(IRemoteService service) {
        if (service == null) {
            return;
        }
        try {
            IBinder binder = service.asBinder();
            if (binder == null) {
                return;
            }
            IBinder.DeathRecipient recipient;
            synchronized (DEATH_RECIPIENTS) {
                recipient = DEATH_RECIPIENTS.remove(binder);
            }
            if (recipient != null) {
                binder.unlinkToDeath(recipient, 0);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void handleBinderDeath(IRemoteService service) {
        unlinkDeath(service);
        if (CACHED_REMOTE_SERVICE.compareAndSet(service, null)) {
            if (FPAApp.service == service) {
                FPAApp.service = null;
            }
            notifyStateChanged();
            MAIN.post(DaemonServiceController::handleConnectionLostOnMain);
        }
    }

    /**
     * 主动废弃一个失效的服务对象（例如调用时抛出 DeadObjectException）。
     */
    public static void invalidateService(IRemoteService service) {
        if (service == null) {
            clearCachedOnMain(null);
            return;
        }
        if (CACHED_REMOTE_SERVICE.compareAndSet(service, null)) {
            unlinkDeath(service);
            if (FPAApp.service == service) {
                FPAApp.service = null;
            }
            notifyStateChanged();
            MAIN.post(DaemonServiceController::handleConnectionLostOnMain);
        }
    }

    private static void clearCachedOnMain(IRemoteService expected) {
        IRemoteService current = CACHED_REMOTE_SERVICE.get();
        if (expected == null ? current != null : current == expected) {
            if (CACHED_REMOTE_SERVICE.compareAndSet(current, null)) {
                unlinkDeath(current);
                if (expected == null || FPAApp.service == expected) {
                    FPAApp.service = null;
                }
                notifyStateChanged();
            }
        }
    }

    private static void handleConnectionLostOnMain() {
        if (!bindPending) {
            dropConnectionOnMain(false);
            scheduleRetryOnMain();
        }
    }

    /**
     * 确保已连接（非阻塞）：未连接时在主线程发起绑定，失败自动重试。
     */
    public static void ensureConnected() {
        runOnMain(() -> {
            retryCount = 0;
            ensureConnectedOnMain();
        });
    }

    private static void ensureConnectedOnMain() {
        if (isServiceAlive(CACHED_REMOTE_SERVICE.get())) {
            return;
        }
        if (!ShizukuHelper.isEnabled() || !ShizukuHelper.hasPermission()) {
            return;
        }
        if (bindPending) {
            return;
        }
        if (activeConnection != null) {
            dropConnectionOnMain(false);
        }
        bindPending = true;
        retryScheduled = false;
        DaemonConnection connection = new DaemonConnection();
        activeConnection = connection;
        try {
            Shizuku.bindUserService(createUserServiceArgs(), connection);
        } catch (Throwable e) {
            Log.w(TAG, "bindUserService failed", e);
            bindPending = false;
            if (activeConnection == connection) {
                activeConnection = null;
            }
            scheduleRetryOnMain();
            return;
        }
        MAIN.removeCallbacks(BIND_TIMEOUT_RUNNABLE);
        MAIN.postDelayed(BIND_TIMEOUT_RUNNABLE, BIND_TIMEOUT_MS);
    }

    private static void scheduleRetryOnMain() {
        if (retryScheduled || retryCount >= MAX_RETRY) {
            return;
        }
        if (!ShizukuHelper.isEnabled() || !ShizukuHelper.hasPermission()) {
            return;
        }
        long delay = 500L << Math.min(retryCount, 4);
        retryCount++;
        retryScheduled = true;
        MAIN.postDelayed(() -> {
            retryScheduled = false;
            ensureConnectedOnMain();
        }, delay);
    }

    private static void dropConnectionOnMain(boolean removeService) {
        DaemonConnection connection = activeConnection;
        activeConnection = null;
        bindPending = false;
        MAIN.removeCallbacks(BIND_TIMEOUT_RUNNABLE);
        if (connection != null) {
            try {
                Shizuku.unbindUserService(createUserServiceArgs(), connection, removeService);
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * 重启 UserService：解除绑定并强制销毁旧 daemon，稍后重新绑定。
     */
    public static void restartUserService() {
        runOnMain(() -> {
            retryScheduled = false;
            retryCount = 0;
            dropConnectionOnMain(true);
            clearCachedOnMain(null);
            notifyStateChanged();
            MAIN.postDelayed(() -> ensureConnectedOnMain(), 400L);
        });
    }

    private static void runOnMain(Runnable runnable) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runnable.run();
        } else {
            MAIN.post(runnable);
        }
    }

    /**
     * 在后台线程阻塞等待连接就绪；成功返回存活的远程服务，超时或未授权返回 null。
     */
    public static IRemoteService getOrConnectBlocking(int timeoutSeconds) {
        IRemoteService cached = getCachedRemoteService();
        if (cached != null) {
            return cached;
        }
        if (!ShizukuHelper.isEnabled() || !ShizukuHelper.hasPermission()) {
            return null;
        }
        ensureConnected();
        long deadline = SystemClock.elapsedRealtime() + Math.max(1, timeoutSeconds) * 1000L;
        long lastBindRequest = SystemClock.elapsedRealtime();
        while (SystemClock.elapsedRealtime() < deadline) {
            cached = getCachedRemoteService();
            if (cached != null) {
                return cached;
            }
            long now = SystemClock.elapsedRealtime();
            if (now - lastBindRequest >= 1000L) {
                lastBindRequest = now;
                MAIN.post(DaemonServiceController::ensureConnectedOnMain);
            }
            try {
                Thread.sleep(100L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
        return getCachedRemoteService();
    }

    /**
     * 执行远程调用；遇到 DeadObjectException 或 binder 死亡时自动重连并重试一次。
     */
    public static <T> T callWithReconnect(int connectTimeoutSeconds, RemoteCall<T> call) throws Exception {
        IRemoteService service = getOrConnectBlocking(connectTimeoutSeconds);
        if (service == null) {
            throw new IllegalStateException("Shizuku UserService unavailable");
        }
        try {
            return call.call(service);
        } catch (Exception first) {
            boolean dead = first instanceof DeadObjectException || !isServiceAlive(service);
            if (!dead) {
                throw first;
            }
            Log.w(TAG, "Remote call hit dead binder, reconnecting once", first);
            invalidateService(service);
            IRemoteService retry = getOrConnectBlocking(connectTimeoutSeconds);
            if (retry == null) {
                throw first;
            }
            return call.call(retry);
        }
    }

    /**
     * 处理peekRunningRemoteService相关逻辑（只在需要时启动服务）。
     */
    public static IRemoteService peekRunningRemoteService(int timeoutSeconds) {
        IRemoteService cached = getCachedRemoteService();
        if (cached != null) {
            return cached;
        }
        if (!ShizukuHelper.isEnabled() || !ShizukuHelper.hasPermission()) {
            return null;
        }
        return getOrConnectBlocking(timeoutSeconds);
    }

    /**
     * 处理connectDaemonInBackground相关逻辑。
     */
    public static void connectDaemonInBackground() {
        ensureConnected();
    }

    /**
     * 兼容旧接口：在后台线程同步获取远程服务。
     */
    public static IRemoteService bindRemoteService(Shizuku.UserServiceArgs args, int timeoutSeconds) throws InterruptedException {
        return getOrConnectBlocking(timeoutSeconds);
    }

    private static final class DaemonConnection implements ServiceConnection {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            if (activeConnection != this) {
                try {
                    Shizuku.unbindUserService(createUserServiceArgs(), this, false);
                } catch (Throwable ignored) {
                }
                return;
            }
            bindPending = false;
            retryCount = 0;
            MAIN.removeCallbacks(BIND_TIMEOUT_RUNNABLE);
            if (binder == null || !binder.pingBinder()) {
                Log.w(TAG, "onServiceConnected with dead binder");
                activeConnection = null;
                try {
                    Shizuku.unbindUserService(createUserServiceArgs(), this, false);
                } catch (Throwable ignored) {
                }
                scheduleRetryOnMain();
                return;
            }
            IRemoteService remoteService = IRemoteService.Stub.asInterface(binder);
            cacheRemoteService(remoteService);
            refreshXposedServicesAsync(remoteService);
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            handleLost(this);
        }

        @Override
        public void onBindingDied(ComponentName name) {
            handleLost(this);
        }

        @Override
        public void onNullBinding(ComponentName name) {
            handleLost(this);
        }

        private void handleLost(DaemonConnection connection) {
            if (activeConnection != connection) {
                return;
            }
            activeConnection = null;
            bindPending = false;
            MAIN.removeCallbacks(BIND_TIMEOUT_RUNNABLE);
            try {
                Shizuku.unbindUserService(createUserServiceArgs(), connection, false);
            } catch (Throwable ignored) {
            }
            IRemoteService cached = CACHED_REMOTE_SERVICE.get();
            if (cached != null && !isServiceAlive(cached)) {
                if (CACHED_REMOTE_SERVICE.compareAndSet(cached, null)) {
                    unlinkDeath(cached);
                    if (FPAApp.service == cached) {
                        FPAApp.service = null;
                    }
                    notifyStateChanged();
                }
            }
            scheduleRetryOnMain();
        }
    }

    private static void refreshXposedServicesAsync(IRemoteService service) {
        fun.fpa.utils.async.Async.runCommon("fpa-refresh-xposed", () -> {
            try {
                service.refreshXposedServices();
            } catch (Throwable e) {
                Log.w(TAG, "refreshXposedServices failed", e);
                if (e instanceof RemoteException && !isServiceAlive(service)) {
                    invalidateService(service);
                }
            }
        });
    }
}
