package fun.fpa.scope;

import android.app.ContentProviderHolder;
import android.app.ActivityManagerHidden;
import android.app.IActivityManager;
import android.app.IProcessObserver;
import android.app.IUidObserver;
import android.content.AttributionSource;
import android.content.IContentProvider;
import android.content.pm.ApplicationInfo;
import android.content.pm.IPackageManager;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.os.ServiceManager;
import android.text.TextUtils;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import fun.fpa.BuildConfig;
import fun.fpa.utils.DataUtils;
import io.github.libxposed.service.IXposedScopeCallback;
import io.github.libxposed.service.IXposedService;
import moe.shizuku.api.BinderContainer;

/**
 * 负责向模块分发 IXposedService Binder，并维护远程偏好与共享文件访问能力。
 */
final class ModuleXposedServiceSupport {
    private static final String TAG = "FPAXposedService";
    private static final String REMOTE_ROOT = "/data/local/tmp/fpa";
    private final Object prefLock = new Object();
    private static final int PER_USER_RANGE = 100000;
    private static final String ACTIVITY_SERVICE = "activity";
    private static final String PACKAGE_SERVICE = "package";
    private static final String BINDER_CONTAINER_KEY = "moe.shizuku.privileged.api.intent.extra.BINDER";

    private static final String PREF_KEY_MAP = "map";
    private static final String PREF_KEY_BUNDLE = "bundle";
    private static final String PREF_KEY_ENTRIES = "entries";
    private static final String PREF_KEY_TYPE = "type";
    private static final String PREF_KEY_VALUE = "value";
    private static final String PREF_DIFF_CLEAR = "clear";
    private static final String PREF_DIFF_DELETE = "delete";
    private static final String PREF_DIFF_PUT = "put";

    private static final String TYPE_STRING = "string";
    private static final String TYPE_BOOLEAN = "boolean";
    private static final String TYPE_INT = "int";
    private static final String TYPE_LONG = "long";
    private static final String TYPE_FLOAT = "float";
    private static final String TYPE_DOUBLE = "double";
    private static final String TYPE_STRING_SET = "string_set";

    private static final String[] BINDER_EXTRA_KEYS = new String[]{
            BINDER_CONTAINER_KEY,
            "binder",
            "BINDER",
            "service",
            "IXposedService",
            "io.github.libxposed.service.BINDER"
    };

    private final IPackageManager packageManager;
    private final IActivityManager activityManager;
    private final ConcurrentHashMap<ModuleServiceKey, IXposedService> moduleServices = new ConcurrentHashMap<>();
    private final Set<Integer> observedPids = ConcurrentHashMap.newKeySet();
    private final Set<Integer> observedUids = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean observersRegistered = new AtomicBoolean(false);
    private final IProcessObserver processObserver = new ProcessObserver();
    private final IUidObserver uidObserver = new UidObserver();

    /**
     * 初始化系统服务连接，并注册进程与 UID 观察器。
     */
    ModuleXposedServiceSupport() {
        this.packageManager = IPackageManager.Stub.asInterface(waitSystemService(PACKAGE_SERVICE));
        this.activityManager = IActivityManager.Stub.asInterface(waitSystemService(ACTIVITY_SERVICE));
        registerObservers();
    }

    /**
     * 等待指定系统服务就绪，并返回对应的 Binder 接口。
     */
    private IBinder waitSystemService(String name) {
        IBinder binder;
        while ((binder = ServiceManager.getService(name)) == null) {
            try {
                Thread.sleep(200L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while waiting for service " + name, e);
            }
        }
        return binder;
    }

    /**
     * 重新扫描当前用户下的模块，并补发对应的 IXposedService Binder。
     */
    void refreshModuleServices() {
        try {
            for (ModuleDescriptor module : queryInstalledModules(resolveSelfUserId())) {
                Log.d(TAG, "Sending IXposedService binder to module " + module.packageName + " user=" + module.userId);
                sendBinderToModule(module.packageName, module.userId);
            }
        } catch (Throwable e) {
            Log.e(TAG, "Failed to refresh module Xposed services", e);
        }
    }

    /**
     * 返回当前进程所属的 Android 用户 id。
     */
    private int resolveSelfUserId() {
        return android.os.Process.myUid() / PER_USER_RANGE;
    }

    /**
     * 扫描指定用户下已安装的模块，并解析出可用的模块描述信息。
     */
    private List<ModuleDescriptor> queryInstalledModules(int userId) throws RemoteException {
        if (packageManager == null) {
            throw new RemoteException("package service unavailable");
        }
        var slice = packageManager.getInstalledPackages((long) PackageManager.GET_META_DATA, userId);
        if (slice == null || slice.getList() == null) {
            return Collections.emptyList();
        }
        ArrayList<ModuleDescriptor> result = new ArrayList<>();
        for (PackageInfo packageInfo : slice.getList()) {
            ModuleDescriptor descriptor = resolveModuleDescriptor(packageInfo, userId);
            if (descriptor != null) {
                result.add(descriptor);
            }
        }
        return result;
    }

    /**
     * 从安装包信息中解析模块描述，优先读取现代模块声明，必要时回退到旧格式。
     */
    private ModuleDescriptor resolveModuleDescriptor(PackageInfo packageInfo, int userId) {
        if (packageInfo == null || packageInfo.applicationInfo == null || TextUtils.isEmpty(packageInfo.packageName)) {
            return null;
        }
        String apkPath = packageInfo.applicationInfo.sourceDir;
        if (TextUtils.isEmpty(apkPath) || !apkPath.startsWith("/data/app")) {
            return null;
        }

        ModuleDescriptor descriptor = readModernModuleDescriptor(packageInfo.packageName, apkPath, userId);
        if (descriptor != null) {
            return descriptor;
        }
        return readLegacyModuleDescriptor(packageInfo.packageName, apkPath, userId);
    }

    /**
     * 读取现代模块的 module.prop，并推导默认启用的 API level。
     */
    private ModuleDescriptor readModernModuleDescriptor(String packageName, String apkPath, int userId) {
        try (ZipFile zipFile = new ZipFile(apkPath)) {
            ZipEntry entry = zipFile.getEntry("META-INF/xposed/module.prop");
            if (entry == null) {
                return null;
            }
            Properties properties = new Properties();
            try (java.io.InputStream in = zipFile.getInputStream(entry);
                 java.io.InputStreamReader reader = new java.io.InputStreamReader(in, StandardCharsets.UTF_8)) {
                properties.load(reader);
            }
            int minApiVersion = parseInt(properties.getProperty("minApiVersion"));
            int targetApiVersion = parseInt(properties.getProperty("targetApiVersion"));
            if (targetApiVersion > 0 && (minApiVersion < 100 || minApiVersion > targetApiVersion)) {
                minApiVersion = targetApiVersion;
            }
            ModuleDescriptor descriptor = new ModuleDescriptor();
            descriptor.packageName = packageName;
            descriptor.apkPath = apkPath;
            descriptor.userId = userId;
            descriptor.defaultUseApiLevel = resolveDefaultUseApiLevel(minApiVersion, targetApiVersion, 0);
            return descriptor;
        } catch (Throwable e) {
            Log.w(TAG, "Failed to read modern module descriptor for " + packageName, e);
            return null;
        }
    }

    /**
     * 从旧版 xposed 元数据中构造模块描述信息。
     */
    private ModuleDescriptor readLegacyModuleDescriptor(String packageName, String apkPath, int userId) {
        try {
            ApplicationInfo appInfo = packageManager.getApplicationInfo(packageName, PackageManager.GET_META_DATA, userId);
            if (appInfo == null || appInfo.metaData == null) {
                return null;
            }
            int legacyApi = appInfo.metaData.getInt("xposedminversion");
            if (legacyApi <= 0) {
                return null;
            }
            ModuleDescriptor descriptor = new ModuleDescriptor();
            descriptor.packageName = packageName;
            descriptor.apkPath = apkPath;
            descriptor.userId = userId;
            descriptor.defaultUseApiLevel = legacyApi;
            return descriptor;
        } catch (Throwable e) {
            Log.w(TAG, "Failed to read legacy module descriptor for " + packageName, e);
            return null;
        }
    }

    /**
     * 根据包名查询安装信息，并解析对应的模块描述。
     */
    private ModuleDescriptor resolveModuleDescriptor(String packageName, int userId) throws RemoteException {
        if (packageManager == null || TextUtils.isEmpty(packageName)) {
            return null;
        }
        PackageInfo packageInfo = packageManager.getPackageInfo(packageName, PackageManager.GET_META_DATA, userId);
        return resolveModuleDescriptor(packageInfo, userId);
    }

    /**
     * 综合现代与旧版声明信息，计算模块默认启用的 API level。
     */
    private int resolveDefaultUseApiLevel(int modernMinApi, int modernTargetApi, int legacyApi) {
        LinkedHashSet<Integer> apiLevels = new LinkedHashSet<>();
        if (legacyApi > 0) {
            apiLevels.add(legacyApi);
        }
        int minApi = modernMinApi;
        int targetApi = modernTargetApi;
        if (targetApi > 0 && (minApi < 100 || minApi > targetApi)) {
            minApi = targetApi;
        }
        if (targetApi >= 100) {
            int firstApi = Math.max(minApi >= 100 ? minApi : targetApi, 100);
            int lastApi = Math.min(targetApi, 200);
            for (int api = firstApi; api <= lastApi; api++) {
                apiLevels.add(api);
            }
            if (minApi > 200) {
                apiLevels.add(minApi);
            }
            if (targetApi > 200) {
                apiLevels.add(targetApi);
            }
        } else if (minApi >= 100) {
            apiLevels.add(minApi);
        }
        if (apiLevels.isEmpty()) {
            return legacyApi > 0 ? legacyApi : modernTargetApi;
        }
        if (modernTargetApi > 0 && apiLevels.contains(modernTargetApi)) {
            return modernTargetApi;
        }
        if (modernMinApi > 0 && apiLevels.contains(modernMinApi)) {
            return modernMinApi;
        }
        if (legacyApi > 0 && apiLevels.contains(legacyApi)) {
            return legacyApi;
        }
        int last = 0;
        for (int api : apiLevels) {
            last = api;
        }
        return last;
    }

    /**
     * 安全解析字符串整数，解析失败时返回 0。
     */
    private int parseInt(String value) {
        if (TextUtils.isEmpty(value)) {
            return 0;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    /**
     * 注册进程与 UID 观察器，用于在模块进程启动后补发 Binder。
     */
    private void registerObservers() {
        if (activityManager == null || !observersRegistered.compareAndSet(false, true)) {
            return;
        }
        try {
            activityManager.registerProcessObserver(processObserver);
        } catch (Throwable e) {
            Log.e(TAG, "registerProcessObserver failed", e);
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            int flags = ActivityManagerHidden.UID_OBSERVER_GONE
                    | ActivityManagerHidden.UID_OBSERVER_IDLE
                    | ActivityManagerHidden.UID_OBSERVER_ACTIVE;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                flags |= ActivityManagerHidden.UID_OBSERVER_CACHED;
            }
            try {
                activityManager.registerUidObserver(uidObserver, flags, ActivityManagerHidden.PROCESS_STATE_UNKNOWN, null);
            } catch (Throwable e) {
                Log.e(TAG, "registerUidObserver failed", e);
            }
        }
    }

    /**
     * 在指定 UID 的进程启动后，重新向其中的模块包发送 IXposedService Binder。
     */
    private void sendBinderForUid(int uid) {
        try {
            if (packageManager == null) {
                return;
            }
            String[] packages = packageManager.getPackagesForUid(uid);
            if (packages == null || packages.length == 0) {
                return;
            }
            int userId = uid / PER_USER_RANGE;
            for (String packageName : packages) {
                if (TextUtils.isEmpty(packageName)) {
                    continue;
                }
                PackageInfo packageInfo = packageManager.getPackageInfo(packageName, PackageManager.GET_META_DATA, userId);
                ModuleDescriptor descriptor = resolveModuleDescriptor(packageInfo, userId);
                if (descriptor != null) {
                    Log.d(TAG, "Resending IXposedService binder for restarted module process " + descriptor.packageName + " uid=" + uid + " user=" + userId);
                    sendBinderToModule(descriptor.packageName, descriptor.userId);
                }
            }
        } catch (Throwable e) {
            Log.e(TAG, "Failed to resend IXposedService binder for uid=" + uid, e);
        }
    }

    /**
     * 通过模块暴露的 Provider 向目标模块进程投递 IXposedService Binder。
     */
    private boolean sendBinderToModule(String modulePackageName, int userId) {
        String authority = modulePackageName + IXposedService.AUTHORITY_SUFFIX;
        IContentProvider provider = null;
        IBinder token = new Binder();
        try {
            provider = acquireProvider(authority, userId, token);
            if (provider == null) {
                Log.w(TAG, "Module provider not found for authority " + authority + " user=" + userId);
                return false;
            }
            if (!provider.asBinder().pingBinder()) {
                Log.w(TAG, "Module provider binder is dead for authority " + authority + " user=" + userId);
                return false;
            }

            Bundle extras = new Bundle();
            IBinder binder = getModuleBinder(modulePackageName, userId);
            //noinspection RestrictedApi
            extras.putParcelable(BINDER_CONTAINER_KEY, new BinderContainer(binder));
            for (String key : BINDER_EXTRA_KEYS) {
                extras.putBinder(key, binder);
            }
            extras.putString("packageName", modulePackageName);
            callCompat(provider, authority, IXposedService.SEND_BINDER, null, extras);
            return true;
        } catch (Throwable e) {
            Log.e(TAG, "Failed to send IXposedService binder to module " + modulePackageName + " user=" + userId, e);
            return false;
        } finally {
            if (provider != null && activityManager != null) {
                try {
                    activityManager.removeContentProviderExternal(authority, token);
                } catch (Throwable e) {
                    Log.w(TAG, "removeContentProviderExternal failed for " + authority, e);
                }
            }
        }
    }

    /**
     * 获取目标模块对外暴露的 ContentProvider 接口。
     */
    private IContentProvider acquireProvider(String authority, int userId, IBinder token) throws RemoteException {
        if (activityManager == null) {
            throw new RemoteException("activity service unavailable");
        }
        ContentProviderHolder holder = activityManager.getContentProviderExternal(authority, userId, token, authority);
        return holder != null ? holder.provider : null;
    }

    /**
     * 兼容不同 Android 版本的 Provider.call 方法签名。
     */
    private Bundle callCompat(IContentProvider provider, String authority, String method, String arg, Bundle extras) throws RemoteException {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return provider.call(new AttributionSource.Builder(android.os.Process.myUid()).setPackageName(null).build(), authority, method, arg, extras);
        } else if (Build.VERSION.SDK_INT >= 30) {
            return provider.call((String) null, null, authority, method, arg, extras);
        } else if (Build.VERSION.SDK_INT >= 29) {
            return provider.call((String) null, authority, method, arg, extras);
        } else {
            return provider.call((String) null, method, arg, extras);
        }
    }

    /**
     * 按模块包名复用或创建对应的 IXposedService Binder 实例。
     */
    private IBinder getModuleBinder(String modulePackageName, int userId) {
        ModuleServiceKey key = new ModuleServiceKey(modulePackageName, userId);
        return moduleServices.computeIfAbsent(key, ignored -> new ModuleService(modulePackageName, userId)).asBinder();
    }

    /**
     * 确保远程共享数据的根目录存在。
     */
    private File ensureRemoteRoot() throws RemoteException {
        File root = new File(REMOTE_ROOT);
        if (!root.exists() && !root.mkdirs()) {
            throw new RemoteException("Failed to create remote root: " + root.getAbsolutePath());
        }
        return root;
    }

    /**
     * 确保模块专属的远程目录存在。
     */
    private File ensureModuleDir(String modulePackageName) throws RemoteException {
        File dir = new File(ensureRemoteRoot(), requireSafeName(modulePackageName, "module package"));
        if (!dir.exists() && !dir.mkdirs()) {
            throw new RemoteException("Failed to create module dir: " + dir.getAbsolutePath());
        }
        return dir;
    }

    /**
     * 解析模块远程偏好文件的实际路径。
     */
    private File resolveRemotePreferenceFile(String modulePackageName, String group) throws RemoteException {
        return new File(ensureModuleDir(modulePackageName), requireSafeName(group, "group") + "_pref.json");
    }

    /**
     * 解析模块远程共享文件的实际路径。
     */
    private File resolveRemoteFile(String modulePackageName, String name) throws RemoteException {
        return new File(ensureModuleDir(modulePackageName), requireSafeName(name, "file name"));
    }

    /**
     * 校验分组名或文件名，阻止空值与路径穿越。
     */
    private String requireSafeName(String value, String label) throws RemoteException {
        String safeValue = value == null ? "" : value.trim();
        if (TextUtils.isEmpty(safeValue)) {
            throw new RemoteException(label + " is empty");
        }
        if (".".equals(safeValue) || "..".equals(safeValue) || safeValue.contains("/") || safeValue.contains("\\")) {
            throw new RemoteException("Invalid " + label + ": " + value);
        }
        return safeValue;
    }

    /**
     * 校验调用方是否位于模块当前启用的作用域内。
     */
    void enforceRemoteAccessAllowed(int callingUid, String modulePackageName) throws RemoteException {
        if (TextUtils.isEmpty(modulePackageName)) {
            throw new RemoteException("module package is empty");
        }
        if (packageManager == null) {
            throw new RemoteException("package service unavailable");
        }
        String[] packages = packageManager.getPackagesForUid(callingUid);
        if (packages == null || packages.length == 0) {
            throw new RemoteException("Unable to resolve caller package for uid " + callingUid);
        }
        int userId = callingUid / PER_USER_RANGE;
        List<String> enabledTargets = ModuleScopeProvider.getEnabledTargetPackagesForModule(modulePackageName, userId);
        for (String packageName : packages) {
            if (!TextUtils.isEmpty(packageName) && enabledTargets.contains(packageName)) {
                return;
            }
        }
        throw new RemoteException("Caller uid " + callingUid + " has no scope for module " + modulePackageName);
    }

    /**
     * 供桥接服务读取模块的远程偏好数据。
     */
    Bundle requestRemotePreferencesForBridge(String modulePackageName, String group) throws RemoteException {
        return requestRemotePreferencesInternal(modulePackageName, group);
    }

    /**
     * 供桥接服务更新模块的远程偏好数据。
     */
    void updateRemotePreferencesForBridge(String modulePackageName, String group, Bundle diff) throws RemoteException {
        updateRemotePreferencesInternal(modulePackageName, group, diff);
    }

    /**
     * 供桥接服务删除模块的远程偏好数据。
     */
    void deleteRemotePreferencesForBridge(String modulePackageName, String group) throws RemoteException {
        deleteRemotePreferencesInternal(modulePackageName, group);
    }

    /**
     * 供桥接服务列出模块的远程共享文件。
     */
    String[] listRemoteFilesForBridge(String modulePackageName) throws RemoteException {
        return listRemoteFilesInternal(modulePackageName);
    }

    /**
     * 供桥接服务打开模块的远程共享文件。
     */
    ParcelFileDescriptor openRemoteFileForBridge(String modulePackageName, String name) throws RemoteException {
        return openRemoteFileInternal(modulePackageName, name);
    }

    /**
     * 供桥接服务删除模块的远程共享文件。
     */
    boolean deleteRemoteFileForBridge(String modulePackageName, String name) throws RemoteException {
        return deleteRemoteFileInternal(modulePackageName, name);
    }

    /**
     * 读取模块远程偏好，并同时构造 Bundle 与 Serializable 两种返回格式。
     */
    private Bundle requestRemotePreferencesInternal(String modulePackageName, String group) throws RemoteException {
        LinkedHashMap<String, Object> map = readPreferenceMap(resolveRemotePreferenceFile(modulePackageName, group));
        Bundle result = new Bundle();
        result.putSerializable(PREF_KEY_MAP, new HashMap<>(convertToSerializableMap(map)));
        result.putBundle(PREF_KEY_BUNDLE, toBundle(map));
        return result;
    }

    /**
     * 按增量 diff 更新模块远程偏好，并写回持久化文件。
     */
    private void updateRemotePreferencesInternal(String modulePackageName, String group, Bundle diff) throws RemoteException {
        File prefFile = resolveRemotePreferenceFile(modulePackageName, group);
        synchronized (prefLock) {
            LinkedHashMap<String, Object> map = readPreferenceMap(prefFile);
            if (diff != null) {
                if (diff.getBoolean(PREF_DIFF_CLEAR, false)) {
                    map.clear();
                }
                for (String key : extractDeleteKeys(diff)) {
                    map.remove(key);
                }
                map.putAll(extractPutValues(diff));
            }
            writePreferenceMap(prefFile, map);
        }
    }

    /**
     * 删除指定分组的远程偏好文件。
     */
    private void deleteRemotePreferencesInternal(String modulePackageName, String group) throws RemoteException {
        File prefFile = resolveRemotePreferenceFile(modulePackageName, group);
        synchronized (prefLock) {
            if (prefFile.exists() && !prefFile.delete()) {
                throw new RemoteException("Failed to delete remote preferences: " + prefFile.getAbsolutePath());
            }
        }
    }

    /**
     * 列出模块目录下除偏好文件外的共享文件。
     */
    private String[] listRemoteFilesInternal(String modulePackageName) throws RemoteException {
        File moduleDir = ensureModuleDir(modulePackageName);
        File[] children = moduleDir.listFiles();
        if (children == null || children.length == 0) {
            return new String[0];
        }
        ArrayList<String> result = new ArrayList<>();
        for (File child : children) {
            if (child.isFile() && !child.getName().endsWith("_pref.json")) {
                result.add(child.getName());
            }
        }
        Collections.sort(result);
        return result.toArray(new String[0]);
    }

    /**
     * 以可读写方式打开模块共享文件，必要时自动创建。
     */
    private ParcelFileDescriptor openRemoteFileInternal(String modulePackageName, String name) throws RemoteException {
        File file = resolveRemoteFile(modulePackageName, name);
        try {
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_READ_WRITE);
        } catch (IOException e) {
            throw new RemoteException("Failed to open remote file: " + e);
        }
    }

    /**
     * 删除指定的模块共享文件。
     */
    private boolean deleteRemoteFileInternal(String modulePackageName, String name) throws RemoteException {
        File file = resolveRemoteFile(modulePackageName, name);
        return !file.exists() || file.delete();
    }

    /**
     * 从 JSON 偏好文件中恢复键值映射。
     */
    private LinkedHashMap<String, Object> readPreferenceMap(File prefFile) throws RemoteException {
        LinkedHashMap<String, Object> result = new LinkedHashMap<>();
        if (!prefFile.exists()) {
            return result;
        }
        try (FileInputStream fis = new FileInputStream(prefFile)) {
            String content = new String(DataUtils.readAllBytes(fis), StandardCharsets.UTF_8);
            if (TextUtils.isEmpty(content)) {
                return result;
            }
            JSONObject root = new JSONObject(content);
            JSONObject entries = root.optJSONObject(PREF_KEY_ENTRIES);
            if (entries == null) {
                return result;
            }
            Iterator<String> keys = entries.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                JSONObject entry = entries.optJSONObject(key);
                Object value = fromJsonEntry(entry);
                if (value != null) {
                    result.put(key, value);
                }
            }
            return result;
        } catch (Exception e) {
            throw new RemoteException("Failed to read remote preferences: " + e);
        }
    }

    /**
     * 把偏好映射序列化为 JSON 并写回磁盘。
     */
    private void writePreferenceMap(File prefFile, Map<String, Object> map) throws RemoteException {
        File parent = prefFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new RemoteException("Failed to create preference dir: " + parent.getAbsolutePath());
        }
        byte[] data;
        try {
            data = toPreferenceJson(map).toString().getBytes(StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new RemoteException("Failed to serialize remote preferences: " + e);
        }
        File tmp = new File(parent, prefFile.getName() + ".tmp." + System.nanoTime());
        try {
            try (FileOutputStream fos = new FileOutputStream(tmp, false)) {
                fos.write(data);
                fos.flush();
                try {
                    fos.getFD().sync();
                } catch (Throwable ignored) {
                }
            }
            if (!tmp.renameTo(prefFile)) {
                // 某些文件系统上 rename 不能覆盖已有文件，退回到删旧+改名
                if (prefFile.exists() && !prefFile.delete()) {
                    throw new IOException("Failed to replace preference file: " + prefFile.getAbsolutePath());
                }
                if (!tmp.renameTo(prefFile)) {
                    throw new IOException("Failed to rename preference temp file to: " + prefFile.getAbsolutePath());
                }
            }
        } catch (Exception e) {
            throw new RemoteException("Failed to write remote preferences: " + e);
        } finally {
            if (tmp.exists()) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        }
    }

    /**
     * 将偏好映射转换为统一的 JSON 持久化结构。
     */
    private JSONObject toPreferenceJson(Map<String, Object> map) throws Exception {
        JSONObject root = new JSONObject();
        JSONObject entries = new JSONObject();
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            JSONObject value = toJsonEntry(entry.getValue());
            if (value != null) {
                entries.put(entry.getKey(), value);
            }
        }
        root.put(PREF_KEY_ENTRIES, entries);
        return root;
    }

    /**
     * 把单个偏好值编码为带类型信息的 JSON 节点。
     */
    private JSONObject toJsonEntry(Object value) throws Exception {
        Object normalized = normalizePreferenceValue(value);
        if (normalized == null) {
            return null;
        }
        JSONObject entry = new JSONObject();
        if (normalized instanceof String stringValue) {
            entry.put(PREF_KEY_TYPE, TYPE_STRING);
            entry.put(PREF_KEY_VALUE, stringValue);
        } else if (normalized instanceof Boolean booleanValue) {
            entry.put(PREF_KEY_TYPE, TYPE_BOOLEAN);
            entry.put(PREF_KEY_VALUE, booleanValue);
        } else if (normalized instanceof Integer intValue) {
            entry.put(PREF_KEY_TYPE, TYPE_INT);
            entry.put(PREF_KEY_VALUE, intValue);
        } else if (normalized instanceof Long longValue) {
            entry.put(PREF_KEY_TYPE, TYPE_LONG);
            entry.put(PREF_KEY_VALUE, longValue);
        } else if (normalized instanceof Float floatValue) {
            entry.put(PREF_KEY_TYPE, TYPE_FLOAT);
            entry.put(PREF_KEY_VALUE, floatValue.doubleValue());
        } else if (normalized instanceof Double doubleValue) {
            entry.put(PREF_KEY_TYPE, TYPE_DOUBLE);
            entry.put(PREF_KEY_VALUE, doubleValue);
        } else if (normalized instanceof Set<?> stringSet) {
            entry.put(PREF_KEY_TYPE, TYPE_STRING_SET);
            JSONArray array = new JSONArray();
            for (Object item : stringSet) {
                array.put(String.valueOf(item));
            }
            entry.put(PREF_KEY_VALUE, array);
        }
        return entry;
    }

    /**
     * 把 JSON 节点还原为对应的 Java 偏好值。
     */
    private Object fromJsonEntry(JSONObject entry) {
        if (entry == null) {
            return null;
        }
        String type = entry.optString(PREF_KEY_TYPE);
        switch (type) {
            case TYPE_STRING:
                return entry.isNull(PREF_KEY_VALUE) ? null : entry.optString(PREF_KEY_VALUE, "");
            case TYPE_BOOLEAN:
                return entry.optBoolean(PREF_KEY_VALUE);
            case TYPE_INT:
                return entry.optInt(PREF_KEY_VALUE);
            case TYPE_LONG:
                return entry.optLong(PREF_KEY_VALUE);
            case TYPE_FLOAT:
                return (float) entry.optDouble(PREF_KEY_VALUE);
            case TYPE_DOUBLE:
                return entry.optDouble(PREF_KEY_VALUE);
            case TYPE_STRING_SET:
                JSONArray array = entry.optJSONArray(PREF_KEY_VALUE);
                LinkedHashSet<String> set = new LinkedHashSet<>();
                if (array != null) {
                    for (int i = 0; i < array.length(); i++) {
                        set.add(array.optString(i));
                    }
                }
                return set;
            default:
                return null;
        }
    }

    /**
     * 从增量 Bundle 中提取需要写入的键值对。
     */
    private LinkedHashMap<String, Object> extractPutValues(Bundle diff) {
        LinkedHashMap<String, Object> result = new LinkedHashMap<>();
        if (diff == null) {
            return result;
        }
        Bundle putBundle = diff.getBundle(PREF_DIFF_PUT);
        if (putBundle != null) {
            for (String key : putBundle.keySet()) {
                Object value = normalizePreferenceValue(putBundle.get(key));
                if (value != null) {
                    result.put(key, value);
                }
            }
        }
        Object putSerializable = diff.getSerializable(PREF_DIFF_PUT);
        if (putSerializable instanceof Map<?, ?> putMap) {
            for (Map.Entry<?, ?> entry : putMap.entrySet()) {
                if (!(entry.getKey() instanceof String key)) {
                    continue;
                }
                Object value = normalizePreferenceValue(entry.getValue());
                if (value != null) {
                    result.put(key, value);
                }
            }
        }
        return result;
    }

    /**
     * 从增量 Bundle 中提取需要删除的键集合。
     */
    private ArrayList<String> extractDeleteKeys(Bundle diff) {
        if (diff == null) {
            return new ArrayList<>();
        }
        ArrayList<String> delete = diff.getStringArrayList(PREF_DIFF_DELETE);
        if (delete != null) {
            return new ArrayList<>(delete);
        }
        String[] deleteArray = diff.getStringArray(PREF_DIFF_DELETE);
        if (deleteArray == null || deleteArray.length == 0) {
            return new ArrayList<>();
        }
        return new ArrayList<>(Arrays.asList(deleteArray));
    }

    /**
     * 将偏好映射转换为 Bundle 形式，便于跨进程返回。
     */
    private Bundle toBundle(Map<String, Object> map) {
        Bundle bundle = new Bundle();
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            putBundleValue(bundle, entry.getKey(), entry.getValue());
        }
        return bundle;
    }

    /**
     * 过滤出可序列化的偏好项，供兼容接口返回。
     */
    private Map<String, Serializable> convertToSerializableMap(Map<String, Object> map) {
        LinkedHashMap<String, Serializable> result = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            Object value = normalizePreferenceValue(entry.getValue());
            if (value instanceof Serializable serializable) {
                result.put(entry.getKey(), serializable);
            }
        }
        return result;
    }

    /**
     * 按值类型把单个偏好项写入 Bundle。
     */
    private void putBundleValue(Bundle bundle, String key, Object value) {
        Object normalized = normalizePreferenceValue(value);
        if (normalized instanceof String stringValue) {
            bundle.putString(key, stringValue);
        } else if (normalized instanceof Boolean booleanValue) {
            bundle.putBoolean(key, booleanValue);
        } else if (normalized instanceof Integer intValue) {
            bundle.putInt(key, intValue);
        } else if (normalized instanceof Long longValue) {
            bundle.putLong(key, longValue);
        } else if (normalized instanceof Float floatValue) {
            bundle.putFloat(key, floatValue);
        } else if (normalized instanceof Double doubleValue) {
            bundle.putDouble(key, doubleValue);
        } else if (normalized instanceof Set<?> setValue) {
            ArrayList<String> items = new ArrayList<>();
            for (Object item : setValue) {
                items.add(String.valueOf(item));
            }
            bundle.putStringArrayList(key, items);
        }
    }

    /**
     * 将支持的偏好类型规范化为可持久化、可跨进程传输的格式。
     */
    private Object normalizePreferenceValue(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof String || value instanceof Boolean || value instanceof Integer || value instanceof Long || value instanceof Float || value instanceof Double) {
            return value;
        }
        if (value instanceof CharSequence charSequence) {
            return charSequence.toString();
        }
        if (value instanceof Byte byteValue) {
            return Integer.valueOf(byteValue);
        }
        if (value instanceof Short shortValue) {
            return Integer.valueOf(shortValue);
        }
        if (value instanceof String[] stringArray) {
            return new LinkedHashSet<>(Arrays.asList(stringArray));
        }
        if (value instanceof List<?> listValue) {
            LinkedHashSet<String> result = new LinkedHashSet<>();
            for (Object item : listValue) {
                result.add(String.valueOf(item));
            }
            return result;
        }
        if (value instanceof Set<?> setValue) {
            LinkedHashSet<String> result = new LinkedHashSet<>();
            for (Object item : setValue) {
                result.add(String.valueOf(item));
            }
            return result;
        }
        return null;
    }

    /**
     * 每个模块对应的 IXposedService 实现，负责作用域申请与远程数据访问。
     */
    private final class ModuleService extends IXposedService.Stub {
        private final String modulePackageName;
        private final int userId;

        /**
         * 记录当前服务实例对应的模块包名。
         */
        private ModuleService(String modulePackageName, int userId) {
            this.modulePackageName = modulePackageName;
            this.userId = userId;
        }

        /**
         * 校验 Binder 调用方确实属于当前模块包。
         */
        private void ensureModuleCaller() throws RemoteException {
            int callingUid = Binder.getCallingUid();
            if (getCallingUserId() != userId) {
                throw new RemoteException("Caller uid " + callingUid + " does not belong to user " + userId);
            }
            if (packageManager == null) {
                throw new RemoteException("package service unavailable");
            }
            String[] packages = packageManager.getPackagesForUid(callingUid);
            if (packages == null) {
                throw new RemoteException("Unable to resolve caller package for uid " + callingUid);
            }
            for (String packageName : packages) {
                if (modulePackageName.equals(packageName)) {
                    return;
                }
            }
            throw new RemoteException("Caller uid " + callingUid + " does not belong to module " + modulePackageName);
        }

        /**
         * 返回当前调用方所属的 Android 用户 id。
         */
        private int getCallingUserId() {
            return Binder.getCallingUid() / PER_USER_RANGE;
        }

        /**
         * 清理模块申请的作用域包名列表，去重并剔除空项。
         */
        private ArrayList<String> sanitizeRequestedPackages(List<String> packages) {
            LinkedHashSet<String> result = new LinkedHashSet<>();
            if (packages == null) {
                return new ArrayList<>();
            }
            for (String packageName : packages) {
                if (packageName == null) {
                    continue;
                }
                String trimmed = packageName.trim();
                if (!trimmed.isEmpty()) {
                    result.add(trimmed);
                }
            }
            return new ArrayList<>(result);
        }

        /**
         * 返回当前实现支持的 libxposed API 版本。
         */
        @Override
        public int getApiVersion() {
            return IXposedService.LIB_API;
        }

        /**
         * 返回框架名称。
         */
        @Override
        public String getFrameworkName() {
            return "FPA";
        }

        /**
         * 返回框架版本名。
         */
        @Override
        public String getFrameworkVersion() {
            return BuildConfig.VERSION_NAME;
        }

        /**
         * 返回框架版本号。
         */
        @Override
        public long getFrameworkVersionCode() {
            return BuildConfig.VERSION_CODE;
        }

        /**
         * 声明当前框架支持的远程能力标记。
         */
        @Override
        public long getFrameworkProperties() {
            return IXposedService.PROP_CAP_REMOTE;
        }

        /**
         * 返回模块当前已启用的作用域包列表。
         */
        @Override
        public List<String> getScope() throws RemoteException {
            ensureModuleCaller();
            return ModuleScopeProvider.getEnabledTargetPackagesForModule(modulePackageName, getCallingUserId());
        }

        /**
         * 处理模块新增作用域的申请，并在批准后刷新服务分发状态。
         */
        @Override
        public void requestScope(List<String> packages, IXposedScopeCallback callback) throws RemoteException {
            ensureModuleCaller();
            ArrayList<String> requestedPackages = sanitizeRequestedPackages(packages);
            try {
                int userId = getCallingUserId();
                ModuleDescriptor descriptor = resolveModuleDescriptor(modulePackageName, userId);
                List<String> approved = descriptor == null
                        ? java.util.Collections.emptyList()
                        : ModuleScopeProvider.grantScopeForModule(
                                modulePackageName,
                                requestedPackages,
                                userId,
                                descriptor.apkPath,
                                descriptor.defaultUseApiLevel
                        );
                refreshModuleServices();
                if (callback != null) {
                    callback.onScopeRequestApproved(approved);
                }
            } catch (Exception e) {
                Log.e(TAG, "Failed to approve scope request for " + modulePackageName, e);
                if (callback != null) {
                    callback.onScopeRequestFailed(String.valueOf(e));
                    return;
                }
                throw new RemoteException("Failed to approve scope request: " + e);
            }
        }

        /**
         * 移除模块指定的作用域包，并刷新服务分发状态。
         */
        @Override
        public void removeScope(List<String> packages) throws RemoteException {
            ensureModuleCaller();
            ModuleScopeProvider.removeScopeForModule(modulePackageName, sanitizeRequestedPackages(packages), getCallingUserId());
            refreshModuleServices();
        }

        /**
         * 读取当前模块的远程偏好数据。
         */
        @Override
        public Bundle requestRemotePreferences(String group) throws RemoteException {
            ensureModuleCaller();
            return requestRemotePreferencesInternal(modulePackageName, group);
        }

        /**
         * 更新当前模块的远程偏好数据。
         */
        @Override
        public void updateRemotePreferences(String group, Bundle diff) throws RemoteException {
            ensureModuleCaller();
            updateRemotePreferencesInternal(modulePackageName, group, diff);
        }

        /**
         * 删除当前模块指定分组的远程偏好数据。
         */
        @Override
        public void deleteRemotePreferences(String group) throws RemoteException {
            ensureModuleCaller();
            deleteRemotePreferencesInternal(modulePackageName, group);
        }

        /**
         * 列出当前模块的远程共享文件。
         */
        @Override
        public String[] listRemoteFiles() throws RemoteException {
            ensureModuleCaller();
            return listRemoteFilesInternal(modulePackageName);
        }

        /**
         * 打开当前模块的远程共享文件。
         */
        @Override
        public ParcelFileDescriptor openRemoteFile(String name) throws RemoteException {
            ensureModuleCaller();
            return openRemoteFileInternal(modulePackageName, name);
        }

        /**
         * 删除当前模块指定的远程共享文件。
         */
        @Override
        public boolean deleteRemoteFile(String name) throws RemoteException {
            ensureModuleCaller();
            return deleteRemoteFileInternal(modulePackageName, name);
        }
    }

    /**
     * 描述已安装模块的包名、APK 路径、默认 API level 与所属用户。
     */
    private static final class ModuleDescriptor {
        String packageName;
        String apkPath;
        int defaultUseApiLevel;
        int userId;
    }

    /**
     * 按用户隔离同包名模块的服务实例。
     */
    private static final class ModuleServiceKey {
        final String packageName;
        final int userId;

        ModuleServiceKey(String packageName, int userId) {
            this.packageName = packageName;
            this.userId = userId;
        }

        @Override
        public boolean equals(Object object) {
            if (this == object) {
                return true;
            }
            if (!(object instanceof ModuleServiceKey key)) {
                return false;
            }
            return userId == key.userId && TextUtils.equals(packageName, key.packageName);
        }

        @Override
        public int hashCode() {
            int result = packageName != null ? packageName.hashCode() : 0;
            result = 31 * result + userId;
            return result;
        }
    }

    /**
     * 监听模块进程前台化与状态变化，以便在重启后补发 Binder。
     */
    private final class ProcessObserver extends IProcessObserver.Stub {
        /**
         * Android 15+（API 35，含 Android 17）系统在应用进程启动时回调。
         * 必须实现，否则系统 binder 线程调用时抛 AbstractMethodError 导致 FPA 进程崩溃。
         */
        @Override
        public void onProcessStarted(int pid, int processUid, int packageUid,
                                     String packageName, String processName) {
            if (!observedPids.add(pid)) {
                return;
            }
            int uid = packageUid != 0 ? packageUid : processUid;
            Log.d(TAG, "onProcessStarted pid=" + pid + " processUid=" + processUid
                    + " packageUid=" + packageUid + " package=" + packageName
                    + " process=" + processName);
            if (uid > 0) {
                sendBinderForUid(uid);
            }
        }

        /**
         * 检测到模块进程进入前台后尝试重新分发 Binder。
         */
        @Override
        public void onForegroundActivitiesChanged(int pid, int uid, boolean foregroundActivities) {
            if (!foregroundActivities || !observedPids.add(pid)) {
                return;
            }
            sendBinderForUid(uid);
        }

        /**
         * 当前无需处理前台服务变化事件。
         */
        @Override
        public void onForegroundServicesChanged(int pid, int uid, int serviceTypes) {
        }

        /**
         * 在模块进程状态变化时补发 Binder，覆盖非 Activity 启动场景。
         */
        @Override
        public void onProcessStateChanged(int pid, int uid, int procState) {
            if (!observedPids.add(pid)) {
                return;
            }
            sendBinderForUid(uid);
        }

        /**
         * 进程退出后移除已记录的 pid。
         */
        @Override
        public void onProcessDied(int pid, int uid) {
            observedPids.remove(pid);
        }
    }

    /**
     * 监听 UID 活跃状态变化，覆盖按 uid 维度的 Binder 补发场景。
     */
    private final class UidObserver extends IUidObserver.Stub {
        /**
         * 当前无需处理更细粒度的 UID 状态变化。
         */
        @Override
        public void onUidStateChanged(int uid, int procState, long procStateSeq, int capability) {
        }

        /**
         * UID 退出后清理记录，允许下次重新补发 Binder。
         */
        @Override
        public void onUidGone(int uid, boolean disabled) {
            observedUids.remove(uid);
        }

        /**
         * UID 变为活跃时触发 Binder 补发。
         */
        @Override
        public void onUidActive(int uid) {
            onUidStarted(uid);
        }

        /**
         * UID 进入 idle 回调时也尝试补发，兼容部分系统的回调顺序。
         */
        @Override
        public void onUidIdle(int uid, boolean disabled) {
            onUidStarted(uid);
        }

        /**
         * UID 脱离 cached 状态时触发 Binder 补发。
         */
        @Override
        public void onUidCachedChanged(int uid, boolean cached) {
            if (!cached) {
                onUidStarted(uid);
            }
        }

        /**
         * Android 13 及更早版本的旧签名 oom_adj 回调：当前无需处理。
         */
        @Override
        public void onUidProcAdjChanged(int uid) {
        }

        /**
         * Android 14+（含 Android 17）的 oom_adj 回调：当前无需处理。
         */
        @Override
        public void onUidProcAdjChanged(int uid, int adj) {
        }

        /**
         * 记录首次启动的 UID，并触发一次 Binder 补发。
         */
        private void onUidStarted(int uid) {
            if (!observedUids.add(uid)) {
                return;
            }
            sendBinderForUid(uid);
        }
    }
}
