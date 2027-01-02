package fun.fpa.provider;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.Process;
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

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * FrameworkBridgeProvider 提供器，负责封装数据访问或能力分发逻辑。
 */
public class FrameworkBridgeProvider extends ContentProvider {
    public static final String AUTHORITY = BuildConfig.APPLICATION_ID + ".FrameworkBridge";
    public static final String METHOD_GET_REMOTE_ACCESS_BINDER = "getRemoteAccessBinder";
    private static final String KEY_BINDER = "binder";
    private static final String KEY_APP_PACKAGE_NAME = "appPackageName";
    private static final int PER_USER_RANGE = 100000;
    private static final int MAX_CONFIG_BYTES = 64 * 1024;
    private static final int MAX_PKG_BYTES = 512;
    private static final int VERIFIED_CACHE_SIZE = 32;

    /** 已验证过的调用方 APK 缓存：key 包含版本/更新时间/路径/大小/mtime，更新后自动失效。 */
    private static final Map<String, Boolean> VERIFIED_CALLERS =
            new LinkedHashMap<String, Boolean>(VERIFIED_CACHE_SIZE + 1, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
                    return size() > VERIFIED_CACHE_SIZE;
                }
            };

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

        if (!isCallerPatchedTarget()) {
            Log.w(AUTHORITY, "Reject bridge request from non-patched caller uid=" + Binder.getCallingUid());
            return noOpResult();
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

    private Bundle noOpResult() {
        Bundle result = new Bundle();
        result.putBinder(KEY_BINDER, NoOpRemoteAccessService.INSTANCE);
        return result;
    }

    /**
     * 只允许已打补丁的目标应用获取真实 Binder。
     *
     * 不能使用 signature 权限：FPA 支持自定义签名打补丁，而且管理器签名证书随包公开，
     * 签名权限既会误伤正常用户，也提供不了真正的身份边界。这里改为校验调用方当前安装的
     * base APK 内 fpa/config.json 结构完整且 fpa/pkg 与调用方包名一致，
     * 未打补丁的普通应用一律只拿到 NoOp。
     */
    private boolean isCallerPatchedTarget() {
        int uid = Binder.getCallingUid();
        if (uid == Process.myUid()) {
            return true;
        }
        try {
            String[] packages = requireContext().getPackageManager().getPackagesForUid(uid);
            if (packages == null) {
                return false;
            }
            for (String packageName : packages) {
                if (isPatchedPackage(packageName)) {
                    return true;
                }
            }
        } catch (Throwable t) {
            Log.w(AUTHORITY, "Failed to verify caller patched state", t);
        }
        return false;
    }

    private boolean isPatchedPackage(@NonNull String packageName) {
        try {
            PackageManager packageManager = requireContext().getPackageManager();
            PackageInfo info = packageManager.getPackageInfo(packageName, 0);
            if (info == null || info.applicationInfo == null) {
                return false;
            }
            String sourceDir = info.applicationInfo.sourceDir;
            if (TextUtils.isEmpty(sourceDir)) {
                return false;
            }
            java.io.File apkFile = new java.io.File(sourceDir);
            String cacheKey = packageName + "|" + info.getLongVersionCode() + "|" + info.lastUpdateTime
                    + "|" + sourceDir + "|" + apkFile.length() + "|" + apkFile.lastModified();
            synchronized (VERIFIED_CALLERS) {
                if (Boolean.TRUE.equals(VERIFIED_CALLERS.get(cacheKey))) {
                    return true;
                }
            }
            boolean verified;
            try (ZipFile zipFile = new ZipFile(sourceDir)) {
                verified = verifyPatchedApk(zipFile, packageName);
            }
            if (verified) {
                synchronized (VERIFIED_CALLERS) {
                    VERIFIED_CALLERS.put(cacheKey, Boolean.TRUE);
                }
            }
            return verified;
        } catch (Throwable t) {
            Log.w(AUTHORITY, "Failed to inspect caller APK for " + packageName, t);
            return false;
        }
    }

    /**
     * 校验调用方 APK 确实由 FPA 修补：除了存在 fpa/config.json，还要求
     * fpa/config.json 是结构完整的配置且 fpa/pkg 记录的包名与调用方一致。
     */
    private boolean verifyPatchedApk(@NonNull ZipFile zipFile, @NonNull String packageName) {
        try {
            ZipEntry configEntry = zipFile.getEntry("fpa/config.json");
            ZipEntry pkgEntry = zipFile.getEntry("fpa/pkg");
            if (configEntry == null || pkgEntry == null) {
                return false;
            }
            String pkgText = new String(readEntryLimited(zipFile, pkgEntry, MAX_PKG_BYTES),
                    StandardCharsets.UTF_8).trim();
            if (!packageName.equals(pkgText)) {
                Log.w(AUTHORITY, "Bridge rejected: fpa/pkg mismatch for " + packageName);
                return false;
            }
            String configText = new String(readEntryLimited(zipFile, configEntry, MAX_CONFIG_BYTES),
                    StandardCharsets.UTF_8);
            JSONObject config = new JSONObject(configText);
            if (!config.has("hook_core") || !config.has("ver") || !config.has("real_version_code")) {
                return false;
            }
            if (!(config.opt("ver") instanceof Number) || !(config.opt("real_version_code") instanceof Number)) {
                return false;
            }
            return true;
        } catch (Throwable t) {
            Log.w(AUTHORITY, "Bridge rejected: malformed fpa config for " + packageName, t);
            return false;
        }
    }

    private static byte[] readEntryLimited(@NonNull ZipFile zipFile, @NonNull ZipEntry entry, int maxBytes)
            throws Exception {
        if (entry.getSize() > maxBytes) {
            throw new IllegalArgumentException("entry too large: " + entry.getName());
        }
        try (InputStream input = zipFile.getInputStream(entry);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int total = 0;
            int read;
            while ((read = input.read(buffer)) != -1) {
                total += read;
                if (total > maxBytes) {
                    throw new IllegalArgumentException("entry exceeds limit: " + entry.getName());
                }
                output.write(buffer, 0, read);
            }
            return output.toByteArray();
        }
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

