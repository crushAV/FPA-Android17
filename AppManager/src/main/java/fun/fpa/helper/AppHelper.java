package fun.fpa.helper;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.text.TextUtils;
import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import fun.fpa.FPAApp;
import fun.fpa.R;
import fun.fpa.provider.IAppInfoProvider;
import fun.fpa.utils.DataUtils;

/**
 * 提供补丁 APK 与 Xposed 模块信息的解析辅助方法。
 */
public class AppHelper {
    /**
     * 描述已处理 APK 中记录的核心补丁信息。
     */
    public static class PatchAppInfo{
        public boolean bypass_sign_enable;
        public int core_type;
        public long vercode;
    }
    /**
     * 检查 APK 是否包含 FPA 补丁配置，并返回解析后的补丁信息。
     */
    public static PatchAppInfo checkApkIsPatched(String apkPath){
        // try-with-resources：原来手动 close，解析中途抛异常时 ZipFile 不会被关闭，
        // 每次刷新列表都会泄漏一个文件描述符，装的应用多了迟早 EMFILE
        try (ZipFile zf = new ZipFile(apkPath)) {
            ZipEntry ze = zf.getEntry("fpa/config.json");
            if (ze == null){
                return null;
            }
            if (ze.getSize() > 64 * 1024) {
                return null;
            }
            byte[] raw;
            try (InputStream is = zf.getInputStream(ze);
                 java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096];
                int read;
                int total = 0;
                while ((read = is.read(buffer)) != -1) {
                    total += read;
                    if (total > 64 * 1024) {
                        return null;
                    }
                    out.write(buffer, 0, read);
                }
                raw = out.toByteArray();
            }
            PatchAppInfo info = new PatchAppInfo();
            JSONObject json = new JSONObject(new String(raw, StandardCharsets.UTF_8));
            info.core_type = json.getInt("hook_core");
            info.vercode = json.getLong("ver");
            info.bypass_sign_enable = json.optInt("bypass_sign_type", 0) != 0
                    || json.optBoolean("bypass_sign_enable", false);
            return info;
        }catch (Exception e){
            return null;
        }
    }


    /**
     * 描述 Xposed 模块的声明信息、支持 API 范围及展示字段。
     */
    public static class ModuleAppInfo{
        public boolean is_modern_module;
        public int api_ver;
        public int legacy_api_ver;

        public int modern_min_api_ver;
        public int modern_target_api_ver;
        public String desc;
        public String apkPath;
        public String packageName;
        /** 模块声明的推荐作用域应用包名（legacy xposedscope / modern scope.list）。 */
        public Set<String> recommendedScope = new LinkedHashSet<>();

        public boolean isRecommendedFor(String targetPackage) {
            return !TextUtils.isEmpty(targetPackage) && recommendedScope.contains(targetPackage);
        }

        /**
         * 汇总模块声明中可选的 API level 列表。
         */
        public List<Integer> getAvailableApiLevels() {
            LinkedHashSet<Integer> apiVersions = new LinkedHashSet<>();
            if (legacy_api_ver > 0) {
                apiVersions.add(legacy_api_ver);
            }

            int minApiVersion = modern_min_api_ver;
            int targetApiVersion = modern_target_api_ver;
            if (targetApiVersion > 0 && (minApiVersion < 100 || minApiVersion > targetApiVersion)) {
                minApiVersion = targetApiVersion;
            }

            if (targetApiVersion >= 100) {
                int firstApiVersion = Math.max(minApiVersion >= 100 ? minApiVersion : targetApiVersion, 100);
                int lastApiVersion = Math.min(targetApiVersion, 200);
                for (int apiVersion = firstApiVersion; apiVersion <= lastApiVersion; apiVersion++) {
                    apiVersions.add(apiVersion);
                }
                if (minApiVersion > 200) {
                    apiVersions.add(minApiVersion);
                }
                if (targetApiVersion > 200) {
                    apiVersions.add(targetApiVersion);
                }
            } else if (minApiVersion >= 100) {
                apiVersions.add(minApiVersion);
            }

            return new ArrayList<>(apiVersions);
        }

        /**
         * 推导模块默认应使用的 API level。
         */
        public int getDefaultUseApiLevel() {
            List<Integer> apiLevels = getAvailableApiLevels();
            if (apiLevels.isEmpty()) {
                return api_ver;
            }
            if (modern_target_api_ver > 0 && apiLevels.contains(modern_target_api_ver)) {
                return modern_target_api_ver;
            }
            if (modern_min_api_ver > 0 && apiLevels.contains(modern_min_api_ver)) {
                return modern_min_api_ver;
            }
            if (legacy_api_ver > 0 && apiLevels.contains(legacy_api_ver)) {
                return legacy_api_ver;
            }
            return apiLevels.get(apiLevels.size() - 1);
        }

        /**
         * 拼接模块版本与 API 支持范围的展示文案。
         */
        public String buildModuleInfoText(Context context, String versionName) {
            List<String> infoParts = new ArrayList<>();
            if (!TextUtils.isEmpty(versionName)) {
                infoParts.add(versionName);
            }

            List<Integer> apiVersions = getAvailableApiLevels();

            if (!apiVersions.isEmpty()) {
                List<String> values = new ArrayList<>();
                for (Integer version : apiVersions) {
                    values.add(String.valueOf(version));
                }
                infoParts.add(context.getString(R.string.module_api_format, TextUtils.join(", ", values)));
            }

            if (infoParts.isEmpty()) {
                return "";
            }
            return TextUtils.join(" · ", infoParts);
        }
    }

    /**
     * 解析应用 APK 与元数据，判断其是否为可识别的 Xposed 模块。
     */
    public static ModuleAppInfo checkIsXposedModule(IAppInfoProvider.AppInfo appInfo){
        // 同样改为 try-with-resources，异常路径也不留悬挂句柄
        try (ZipFile zf = new ZipFile(appInfo.apkPath)) {
            ModuleAppInfo info = null;
            // 只有 java_init.list 没有 module.prop 的新式模块也要能识别出来，
            // 否则独立模式「选择内置模块」列表里根本看不到它
            boolean hasJavaInit = zf.getEntry("META-INF/xposed/java_init.list") != null;
            ZipEntry ze = zf.getEntry("META-INF/xposed/module.prop");
            if (ze != null || hasJavaInit){
                Properties properties = new Properties();
                if (ze != null) {
                    try (InputStream is = zf.getInputStream(ze);
                         InputStreamReader reader = new InputStreamReader(is, StandardCharsets.UTF_8)) {
                        properties.load(reader);
                    }
                }
                info = new ModuleAppInfo();
                info.modern_min_api_ver = parseInt(properties.getProperty("minApiVersion"));
                info.modern_target_api_ver = parseInt(properties.getProperty("targetApiVersion"));
                if (info.modern_target_api_ver > 0 &&
                        (info.modern_min_api_ver < 100 || info.modern_min_api_ver > info.modern_target_api_ver)) {
                    info.modern_min_api_ver = info.modern_target_api_ver;
                }
                // 有 java_init.list 就是新式模块，即使 module.prop 没写版本号也不能当老式模块处理
                if (hasJavaInit && info.modern_min_api_ver < 100) {
                    info.modern_min_api_ver = 100;
                }
                info.is_modern_module = info.modern_min_api_ver >= 100;
                info.api_ver = info.modern_min_api_ver;
                String propDesc = properties.getProperty("description");
                info.desc = !TextUtils.isEmpty(propDesc) && !propDesc.trim().isEmpty()
                        ? propDesc.trim() : appInfo.desc;
                info.apkPath = appInfo.apkPath;
                info.packageName = appInfo.packageName;
            }

            PackageManager pm = FPAApp.appContext.getPackageManager();
            ApplicationInfo applicationInfo = pm.getApplicationInfo(appInfo.packageName, PackageManager.GET_META_DATA);
            if (applicationInfo.metaData != null){
                int minApiVersion = applicationInfo.metaData.getInt("xposedminversion");
                if (minApiVersion != 0) {
                    if (info == null) {
                        info = new ModuleAppInfo();
                    }
                    info.is_modern_module = info.modern_min_api_ver >= 100;
                    String legacyDesc = applicationInfo.metaData.getString("xposeddescription");
                    // module.prop 的 description 优先；只有现代模块没有描述时才回退到 legacy xposeddescription。
                    if ((info.desc == null || info.desc.trim().isEmpty())
                            && !TextUtils.isEmpty(legacyDesc) && !legacyDesc.trim().isEmpty()) {
                        info.desc = legacyDesc.trim();
                    }
                    info.apkPath = appInfo.apkPath;
                    // 现代模块同时携带 legacy xposedminversion 元数据时，api_ver 仍以 module.prop 的 minApiVersion 为准
                    if (!info.is_modern_module) {
                        info.api_ver = minApiVersion;
                    }
                    info.legacy_api_ver = minApiVersion;
                    info.packageName = appInfo.packageName;
                }
            }

            if (info != null) {
                collectRecommendedScope(pm, appInfo.packageName, applicationInfo, zf, info);
            }
            return info;
        }catch (Exception e){
            Log.e("AppHelper", "Failed to parse module info", e);
            return null;
        }
    }

    /**
     * 参考 XPatch 的作用域推荐逻辑：
     * 1. legacy 模块从 AndroidManifest 的 xposedscope 字符串数组资源读取；
     * 2. modern 模块从 APK 内 META-INF/xposed/scope.list 逐行读取。
     */
    private static void collectRecommendedScope(
            PackageManager pm,
            String modulePackage,
            ApplicationInfo applicationInfo,
            ZipFile zf,
            ModuleAppInfo info
    ) {
        Set<String> scope = info.recommendedScope;
        try {
            if (applicationInfo.metaData != null) {
                int scopeResId = applicationInfo.metaData.getInt("xposedscope", 0);
                if (scopeResId != 0) {
                    Resources res = pm.getResourcesForApplication(modulePackage);
                    String[] declared = res.getStringArray(scopeResId);
                    if (declared != null) {
                        for (String pkg : declared) {
                            if (pkg != null) {
                                String trimmed = pkg.trim();
                                if (!trimmed.isEmpty()) scope.add(trimmed);
                            }
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Log.w("AppHelper", "Read legacy xposedscope failed: " + modulePackage, t);
        }
        try {
            ZipEntry scopeEntry = zf.getEntry("META-INF/xposed/scope.list");
            if (scopeEntry != null) {
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(zf.getInputStream(scopeEntry), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        String trimmed = line.trim();
                        if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
                            scope.add(trimmed);
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Log.w("AppHelper", "Read modern scope.list failed: " + modulePackage, t);
        }
    }

    /**
     * 安全解析字符串整数，解析失败时返回 0。
     */
    private static int parseInt(String value) {
        if (TextUtils.isEmpty(value)) {
            return 0;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
