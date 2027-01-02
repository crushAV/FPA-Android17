package fpa.core.module;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.text.TextUtils;
import android.util.Log;

import java.io.File;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import dalvik.system.InMemoryDexClassLoader;
import fpa.hook.AppEnv;
import fpa.hook.FPAHelper;
import fpa.hook.FPAHook;
import fpa.utils.DataUtils;

/**
 * ModuleLoader 加载器，负责资源或模块装载逻辑。
 */
public class ModuleLoader {
    private static final String TAG = "ModuleLoader";
    private static final String WRAPPER_ENTRY_CLASS = "fun.fpa.wrapper.WrapperBase";
    private static final String WRAPPER_ENTRY_METHOD = "loadModule";
    private static final String WRAPPER_DEX_DIR = "fpa/";
    private static final String[] WRAPPER_NAMES = {"xp89", "xp100", "xp101", "xp102"};
    private static final Map<String, byte[]> WRAPPER_DEX_CACHE = new android.util.ArrayMap<>();

    /**
     * 处理preloadWrapperDexes相关逻辑。
     */
    public static void preloadWrapperDexes() {
        synchronized (WRAPPER_DEX_CACHE) {
            for (String wrapperName : WRAPPER_NAMES) {
                if (WRAPPER_DEX_CACHE.containsKey(wrapperName)) {
                    continue;
                }
                try {
                    byte[] dexBytes = readSelfEntryBytes(WRAPPER_DEX_DIR + wrapperName + ".dex");
                    WRAPPER_DEX_CACHE.put(wrapperName, dexBytes);
                    FPAHook.log0(TAG, "preloaded wrapper dex " + wrapperName);
                } catch (Throwable throwable) {
                    FPAHook.log0(TAG, "preload wrapper dex failed " + wrapperName + "\n" + Log.getStackTraceString(throwable));
                }
            }
        }
    }

    /**
     * 加载Module相关内容。
     */
    public static void loadModule(RemoteModule remoteModule){
        if (remoteModule == null || TextUtils.isEmpty(remoteModule.apkPath)) {
            return;
        }
        loadModule(remoteModule.apkPath, remoteModule.packageName, remoteModule.useApiLevel);
    }

    /**
     * 加载Module相关内容。
     */
    public static void loadModule(String apkPath){
        loadModule(apkPath, null, 0);
    }

    /**
     * 加载Module相关内容。
     */
    public static void loadModule(String apkPath, String packageName, int requestedApiLevel){
        try {
            validateModulePath(apkPath, packageName);
            int apiLevel = resolveApiLevel(apkPath, packageName, requestedApiLevel);
            WrapperLoadPlan wrapperLoadPlan = createWrapperLoadPlan(apiLevel);
            FPAHook.log0(TAG, "Loading module from " + apkPath + (TextUtils.isEmpty(packageName) ? "" : ", package=" + packageName) + ", apiLevel=" + apiLevel + ", wrappers=" + Arrays.toString(wrapperLoadPlan.wrapperNames));
            ClassLoader moduleClassLoader = createModuleClassLoader(apkPath, wrapperLoadPlan.wrapperNames);

            FPAHelper.setClassLoaderTrusted(moduleClassLoader);

            Class<?> wrapperEntry = moduleClassLoader.loadClass(WRAPPER_ENTRY_CLASS);
            Method loadMethod = wrapperEntry.getDeclaredMethod(WRAPPER_ENTRY_METHOD, String.class, ClassLoader.class);
            loadMethod.setAccessible(true);
            loadMethod.invoke(null, apkPath, moduleClassLoader);

            FPAHook.log0(TAG, "load module success path=" + apkPath + ", apiLevel=" + apiLevel + ", wrappers=" + Arrays.toString(wrapperLoadPlan.wrapperNames) + (requestedApiLevel > 0 ? ", source=request" : ", source=auto"));
        } catch (Throwable throwable) {
            FPAHook.log0(TAG, "load module failed " + apkPath + "\n" + Log.getStackTraceString(throwable));
        }
    }

    /**
     * 模块路径白名单校验。
     *
     * scope JSON 位于共享存储，内容可能被其它有存储权限的应用改写；不能直接信任其中的 apkPath。
     * 只允许两类来源：
     * 1. PackageManager 中该包名当前真实的 base APK（正常通过安装器安装的模块）；
     * 2. 应用私有目录 files/fpa_modules/<packageName>.apk（补丁包内置模块解包结果）。
     */
    private static void validateModulePath(String apkPath, String packageName) throws Exception {
        if (TextUtils.isEmpty(apkPath) || TextUtils.isEmpty(packageName)) {
            throw new SecurityException("module path/package is empty");
        }
        Context context = AppEnv.appContext;
        if (context == null) {
            throw new SecurityException("module context unavailable");
        }
        File candidate = new File(apkPath).getCanonicalFile();
        if (!candidate.isFile() || candidate.length() <= 0) {
            throw new SecurityException("module APK missing or empty: " + apkPath);
        }

        PackageManager packageManager = context.getPackageManager();
        try {
            PackageInfo info = packageManager.getPackageInfo(packageName, 0);
            if (info != null && info.applicationInfo != null
                    && !TextUtils.isEmpty(info.applicationInfo.sourceDir)) {
                File installed = new File(info.applicationInfo.sourceDir).getCanonicalFile();
                if (candidate.equals(installed)) {
                    return;
                }
            }
        } catch (Exception ignored) {
            // Android 11+ 包可见性：普通补丁清单只声明了管理器 fun.fpa 的 <queries>，
            // 没有声明模块包，getPackageInfo(模块包名) 会抛 NameNotFoundException。
            // 不能因此把已安装模块全部拒绝，改走下面的 APK 自身/路径归属校验。
        }

        if (isInstalledPackageArchive(candidate, packageName, packageManager)) {
            return;
        }

        File embeddedDir = new File(context.getFilesDir(), "fpa_modules").getCanonicalFile();
        File expectedEmbedded = new File(embeddedDir, packageName + ".apk").getCanonicalFile();
        if (candidate.equals(expectedEmbedded)
                && expectedEmbedded.getParentFile() != null
                && expectedEmbedded.getParentFile().equals(embeddedDir)) {
            return;
        }
        throw new SecurityException("module path is neither installed package sourceDir nor embedded module: "
                + apkPath + " package=" + packageName);
    }

    /**
     * 包可见性受限时的已安装模块校验。
     *
     * 要求同时满足：
     * 1. 规范化路径位于系统安装应用目录的 base.apk；
     * 2. 父目录名以 "<packageName>-" 开头（Android 的 /data/app/.../<pkg>-<hash>/ 结构）；
     * 3. 用 PackageManager 解析该 APK 得到的包名与请求包名完全一致。
     *
     * 这样既不会信任共享存储 scope JSON 中的任意路径，也不依赖跨包可见性。
     */
    private static boolean isInstalledPackageArchive(File candidate, String packageName,
                                                     PackageManager packageManager) {
        try {
            String path = candidate.getPath();
            if (!"base.apk".equals(candidate.getName())) {
                return false;
            }
            if (!(path.startsWith("/data/app/") || path.startsWith("/mnt/expand/"))) {
                return false;
            }
            File parent = candidate.getParentFile();
            if (parent == null || parent.getName() == null
                    || !parent.getName().startsWith(packageName + "-")) {
                return false;
            }
            PackageInfo archive = packageManager.getPackageArchiveInfo(path, 0);
            if (archive == null || archive.packageName == null) {
                return false;
            }
            return packageName.equals(archive.packageName);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 获取WrapperDexBytes相关信息。
     */
    private static byte[] getWrapperDexBytes(String wrapperName) throws Exception {
        synchronized (WRAPPER_DEX_CACHE) {
            byte[] dexBytes = WRAPPER_DEX_CACHE.get(wrapperName);
            if (dexBytes != null) {
                return dexBytes;
            }
            dexBytes = readSelfEntryBytes(WRAPPER_DEX_DIR + wrapperName + ".dex");
            WRAPPER_DEX_CACHE.put(wrapperName, dexBytes);
            return dexBytes;
        }
    }

    /**
     * 创建ModuleClassLoader相关内容。
     */
    private static ClassLoader createModuleClassLoader(String apkPath, String[] wrapperNames) throws Exception {
        ByteBuffer[] wrapperBuffers = new ByteBuffer[wrapperNames.length];
        for (int i = 0; i < wrapperNames.length; i++) {
            wrapperBuffers[i] = ByteBuffer.wrap(getWrapperDexBytes(wrapperNames[i]));
        }
        // 内置模块解包后的 apk 不在安装目录，也没有 lib/<abi> 实际目录，
        // 只能按设备支持的 ABI 逐个拼 "apk!/lib/<abi>/" 让 findLibrary 去 zip 里取。
        String libraryPath = buildLibrarySearchPath(apkPath);
        // wrapper 不能放进模块加载器自己的 dexElements：它含有与模块同名的入口类，
        // 谁先定义谁生效；放在父加载器里才能保证模块类由模块 APK 定义。
        InMemoryDexClassLoader wrapperLoader = new InMemoryDexClassLoader(
                wrapperBuffers, libraryPath, ModuleLoader.class.getClassLoader());
        return new ModuleClassLoader(apkPath, libraryPath, wrapperLoader, apkPath);
    }

    /**
     * 按设备支持的 ABI 生成 apk 内原生库的搜索路径。
     */
    private static String buildLibrarySearchPath(String apkPath) {
        StringBuilder builder = new StringBuilder();
        for (String abi : android.os.Build.SUPPORTED_ABIS) {
            if (builder.length() > 0) {
                builder.append(java.io.File.pathSeparator);
            }
            builder.append(apkPath).append("!/lib/").append(abi).append('/');
        }
        return builder.toString();
    }

    /**
     * 读取SelfEntryBytes相关内容。
     */
    private static byte[] readSelfEntryBytes(String entryName) throws Exception {
        try (ZipFile zipFile = new ZipFile(AppEnv.selfApk)) {
            ZipEntry entry = zipFile.getEntry(entryName);
            if (entry == null) {
                throw new IllegalStateException("missing payload entry: " + entryName);
            }
            try (InputStream inputStream = zipFile.getInputStream(entry)) {
                return DataUtils.readAllBytes(inputStream);
            }
        }
    }

    /**
     * 处理resolveApiLevel相关逻辑。
     */
    private static int resolveApiLevel(String apkPath, String packageName, int requestedApiLevel) {
        ModuleApiInfo info = inspectModuleApiInfo(apkPath, packageName);

        // 打包时记录的 apiLevel 来自打包那台设备，内置模块会随补丁跑到别人机器上，
        // 记录值可能和 APK 实际形态不符（老模块记成 100、新模块记成 89 都会直接加载失败）。
        // 这里以 APK 自身的入口文件为准，记录值只在形态不明时兜底。
        if (info.hasJavaInit) {
            if (requestedApiLevel >= 100
                    && (info.apiLevels.isEmpty() || info.apiLevels.contains(requestedApiLevel))) {
                return requestedApiLevel;
            }
            int modern = info.pickModernApiLevel();
            if (!info.apiLevels.isEmpty() && !info.apiLevels.contains(modern)) {
                // 模块声明的等级没有对应 wrapper，退到当前能提供的最高等级
                modern = info.apiLevels.get(info.apiLevels.size() - 1);
            }
            if (requestedApiLevel > 0 && requestedApiLevel != modern) {
                FPAHook.log0(TAG, "apiLevel " + requestedApiLevel + " ignored: " + apkPath
                        + " is a modern module, use " + modern);
            }
            return modern;
        }
        if (info.legacyModule) {
            return requestedApiLevel > 0 && requestedApiLevel < 100 ? requestedApiLevel : 89;
        }
        if (requestedApiLevel > 0) {
            return requestedApiLevel;
        }
        if (!info.apiLevels.isEmpty()) {
            return info.apiLevels.get(info.apiLevels.size() - 1);
        }
        return info.modernModule ? 100 : 89;
    }

    /**
     * 创建WrapperLoadPlan相关内容。
     */
    private static WrapperLoadPlan createWrapperLoadPlan(int apiLevel) {
        if (apiLevel < 100) {
            return new WrapperLoadPlan(new String[]{"xp89"});
        }
        if (apiLevel == 100) {
            return new WrapperLoadPlan(new String[]{"xp100", "xp89"});
        }
        if (apiLevel == 101) {
            return new WrapperLoadPlan(new String[]{"xp101", "xp89"});
        }
        return new WrapperLoadPlan(new String[]{"xp102"});
    }

    /**
     * 处理inspectModuleApiInfo相关逻辑。
     */
    private static ModuleApiInfo inspectModuleApiInfo(String apkPath, String packageName) {
        ModuleApiInfo info = new ModuleApiInfo();
        try (ZipFile zipFile = new ZipFile(apkPath)) {
            // 新式模块（libxposed API 100+）的入口清单，加载器会优先读它
            info.hasJavaInit = zipFile.getEntry("META-INF/xposed/java_init.list") != null;
            ZipEntry modulePropEntry = zipFile.getEntry("META-INF/xposed/module.prop");
            if (modulePropEntry != null) {
                info.modernModule = true;
                try (InputStream inputStream = zipFile.getInputStream(modulePropEntry)) {
                    Properties properties = new Properties();
                    properties.load(inputStream);
                    info.modernMinApiLevel = parseInt(properties.getProperty("minApiVersion"));
                    info.modernTargetApiLevel = parseInt(properties.getProperty("targetApiVersion"));
                }
            }
            info.legacyModule = zipFile.getEntry("assets/xposed_init") != null;
        } catch (Exception e) {
            FPAHook.log0(TAG, "inspect module config failed " + apkPath + "\n" + Log.getStackTraceString(e));
        }

        int installedLegacyApi = readInstalledLegacyApiLevel(packageName);
        if (installedLegacyApi <= 0) {
            installedLegacyApi = readArchiveLegacyApiLevel(apkPath);
        }
        info.legacyApiLevel = installedLegacyApi;

        info.buildAvailableApiLevels();
        return info;
    }

    /**
     * 读取InstalledLegacyApiLevel相关内容。
     */
    private static int readInstalledLegacyApiLevel(String packageName) {
        if (TextUtils.isEmpty(packageName) || AppEnv.appContext == null) {
            return 0;
        }
        try {
            PackageManager packageManager = AppEnv.appContext.getPackageManager();
            PackageInfo packageInfo = packageManager.getPackageInfo(packageName, PackageManager.GET_META_DATA);
            if (packageInfo != null && packageInfo.applicationInfo != null) {
                return readLegacyApiLevel(packageInfo.applicationInfo);
            }
        } catch (Exception ignored) {
        }
        return 0;
    }

    /**
     * 读取ArchiveLegacyApiLevel相关内容。
     */
    private static int readArchiveLegacyApiLevel(String apkPath) {
        if (AppEnv.appContext == null) {
            return 0;
        }
        try {
            PackageManager packageManager = AppEnv.appContext.getPackageManager();
            PackageInfo packageInfo = packageManager.getPackageArchiveInfo(apkPath, PackageManager.GET_META_DATA);
            if (packageInfo != null && packageInfo.applicationInfo != null) {
                ApplicationInfo applicationInfo = packageInfo.applicationInfo;
                applicationInfo.sourceDir = apkPath;
                applicationInfo.publicSourceDir = apkPath;
                return readLegacyApiLevel(applicationInfo);
            }
        } catch (Exception ignored) {
        }
        return 0;
    }

    /**
     * 读取LegacyApiLevel相关内容。
     */
    private static int readLegacyApiLevel(ApplicationInfo applicationInfo) {
        if (applicationInfo.metaData == null) {
            return 0;
        }
        return applicationInfo.metaData.getInt("xposedminversion");
    }

    /**
     * 处理parseInt相关逻辑。
     */
    private static int parseInt(String value) {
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
     * 负责ModuleApiInfo相关逻辑。
     */
    private static final class ModuleApiInfo {
        private final List<Integer> apiLevels = new ArrayList<>();
        private boolean modernModule;
        private boolean legacyModule;
        /** 是否存在 META-INF/xposed/java_init.list，只有新式模块才有。 */
        private boolean hasJavaInit;
        private int legacyApiLevel;
        private int modernMinApiLevel;
        private int modernTargetApiLevel;

        /**
         * 新式模块应使用的 API 等级：优先 targetApiVersion，其次 minApiVersion，都没有时按 100。
         */
        private int pickModernApiLevel() {
            if (modernTargetApiLevel >= 100) {
                return modernTargetApiLevel;
            }
            if (modernMinApiLevel >= 100) {
                return modernMinApiLevel;
            }
            return 100;
        }

        /**
         * 处理buildAvailableApiLevels相关逻辑。
         */
        private void buildAvailableApiLevels() {
            LinkedHashSet<Integer> apiVersions = new LinkedHashSet<>();
            if (legacyApiLevel > 0) {
                apiVersions.add(legacyApiLevel);
            } else if (legacyModule) {
                apiVersions.add(89);
            }

            int minApiVersion = modernMinApiLevel;
            int targetApiVersion = modernTargetApiLevel;
            if (targetApiVersion > 0 && (minApiVersion < 100 || minApiVersion > targetApiVersion)) {
                minApiVersion = targetApiVersion;
            }

            if (targetApiVersion >= 100) {
                int start = Math.max(minApiVersion, 100);
                int end = Math.min(targetApiVersion, 200);
                for (int apiVersion = start; apiVersion <= end; apiVersion++) {
                    apiVersions.add(apiVersion);
                }
            } else if (minApiVersion >= 100) {
                apiVersions.add(minApiVersion);
            } else if (modernModule) {
                apiVersions.add(100);
            }

            apiLevels.clear();
            apiLevels.addAll(apiVersions);
        }
    }

    /**
     * 负责WrapperLoadPlan相关逻辑。
     */
    private static final class WrapperLoadPlan {
        private final String[] wrapperNames;

        /**
         * 初始化WrapperLoadPlan实例。
         */
        private WrapperLoadPlan(String[] wrapperNames) {
            this.wrapperNames = wrapperNames;
        }
    }
}
