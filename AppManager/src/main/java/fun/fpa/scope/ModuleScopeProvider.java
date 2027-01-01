package fun.fpa.scope;

import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;
import fun.fpa.FPAApp;
import fun.fpa.IRemoteService;
import fun.fpa.helper.AppHelper;
import fun.fpa.provider.IAppInfoProvider;
import fun.fpa.utils.DataUtils;
import fun.fpa.utils.FileUtils;
import fun.fpa.utils.UserUtils;

/**
 * ModuleScopeProvider 提供器，负责封装数据访问或能力分发逻辑。
 */
public class ModuleScopeProvider {
    private static final String TAG = "ModuleScopeProvider";
    private static final Pattern PACKAGE_NAME_PATTERN =
            Pattern.compile("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$");

    /**
     * 负责AppScopeInfo相关逻辑。
     */
    public static class AppScopeInfo{
        public HashMap<String, ModuleScopeInfo> scopes = new HashMap<>();

        /**
         * 处理toSharedJson相关逻辑。
         */
        public JSONArray toSharedJson(int uid){
            JSONArray arr = new JSONArray();
            try {
                for (ModuleScopeInfo scope : scopes.values()) {
                    if (scope.globalEnable){
                        arr.put(scope.toSharedJson());
                    }
                }
            }catch (Exception ignored){ }
            return arr;
        }
        /**
         * 处理fromJson相关逻辑。
         */
        public void fromJson(JSONObject json){
            try {
                JSONArray scopesJson = json.optJSONArray("scopes");
                if (scopesJson != null){
                    for (int i = 0; i < scopesJson.length(); i++) {
                        ModuleScopeInfo scope = new ModuleScopeInfo();
                        scope.fromJson(scopesJson.optJSONObject(i));
                        if (!TextUtils.isEmpty(scope.packageName)) {
                            scopes.put(scope.packageName, scope);
                        }
                    }
                }
            }catch (Exception ignored){ }

        }
        /**
         * 处理toJson相关逻辑。
         */
        public JSONObject toJson(){
            JSONObject json = new JSONObject();
            try {
                JSONArray scopesJson = new JSONArray();
                for (ModuleScopeInfo scope : scopes.values()) {
                    if (scope != null && scope.isEnabled()) {
                        scopesJson.put(scope.toJson());
                    }
                }
                json.put("scopes", scopesJson);
            }catch (Exception ignored){ }
            return json;
        }
        /**
         * 处理toExportJson相关逻辑。
         */
        public JSONObject toExportJson(){
            return toJson();
        }
        /**
         * 判断是否具备EnabledScopes相关条件。
         */
        public boolean hasEnabledScopes() {
            for (ModuleScopeInfo scope : scopes.values()) {
                if (scope != null && scope.isEnabled()) {
                    return true;
                }
            }
            return false;
        }
    }
    /**
     * 负责ModuleScopeInfo相关逻辑。
     */
    public static class ModuleScopeInfo {
        public String packageName;
        public String apkPath;
        public boolean globalEnable;
        public int useApiLevel;

        /**
         * 处理toSharedJson相关逻辑。
         */
        public JSONObject toSharedJson(){
            JSONObject json = new JSONObject();
            try {
                json.put("pkg", packageName);
                json.put("path", apkPath);
                json.put("useApiLevel", useApiLevel);
            }catch (Exception ignored){ }
            return json;
        }
        /**
         * 处理fromJson相关逻辑。
         */
        public void fromJson(JSONObject json){
            if (json == null) {
                return;
            }
            packageName = json.optString("packageName", json.optString("pkg"));
            apkPath = json.optString("apkPath", json.optString("path"));
            globalEnable = json.optBoolean("globalEnable");
            useApiLevel = json.optInt("useApiLevel", json.optInt("apiLevel"));
        }
        /**
         * 处理toJson相关逻辑。
         */
        public JSONObject toJson(){
            JSONObject json = new JSONObject();
            try {
                json.put("packageName", packageName);
                json.put("apkPath", apkPath);
                json.put("globalEnable", globalEnable);
                json.put("useApiLevel", useApiLevel);
            }catch (Exception ignored){ }
            return json;
        }

        /**
         * 判断Enabled相关状态。
         */
        public boolean isEnabled() {
            return globalEnable;
        }

        /**
         * 判断是否具备hCode相关条件。
         */
        @Override
        public int hashCode() {
            return packageName.hashCode();
        }

        /**
         * 处理equals相关逻辑。
         */
        @Override
        public boolean equals(@Nullable Object obj) {
            if (obj == null) return false;
            if (obj.getClass() != this.getClass()) return false;
            return packageName.equals(((ModuleScopeInfo)obj).packageName);
        }
    }

    /**
     * 获取AppScope相关信息。
     */
    public static String getAppScope(String packageName, int uid){
        try {
            return checkAndUpdateModuleScope(packageName, uid).toSharedJson(uid).toString();
        }catch (Exception ignored){
            return "";
        }
    }

    /**
     * 获取CurrentUserId相关信息。
     */
    private static int getCurrentUserId() {
        return UserUtils.getSelfUserId();
    }

    /**
     * 判断CurrentUser相关状态。
     */
    private static boolean isCurrentUser(int userId) {
        return userId == getCurrentUserId();
    }

    /**
     * 读取LegacyScopeInfo相关内容。
     */
    private static AppScopeInfo readLegacyScopeInfo(String packageName, int userId) {
        AppScopeInfo info = new AppScopeInfo();
        if (FPAApp.appContext == null || userId != getCurrentUserId()) {
            return info;
        }
        try {
            String encoded = FPAApp.appContext.getSharedPreferences("SCOPE_" + packageName, 0).getString("scope", "");
            String decoded = DataUtils.hexDec(encoded);
            if (!TextUtils.isEmpty(decoded)) {
                info.fromJson(new JSONObject(decoded));
            }
        } catch (Exception ignored) {
        }
        return info;
    }

    /**
     * 获取StorageRootDir相关信息。
     */
    private static File getStorageRootDir(int userId) {
        return new File("/storage/emulated/" + userId);
    }

    /**
     * 获取MediaRootDir相关信息。
     */
    private static File getMediaRootDir(int userId) {
        return new File(getStorageRootDir(userId), "Android/media");
    }

    /**
     * 获取ScopeDir相关信息。
     */
    private static File getScopeDir(String packageName, int userId) {
        return new File(getMediaRootDir(userId), packageName);
    }

    /**
     * 读取ScopeInfo相关内容。
     */
    private static AppScopeInfo readScopeInfo(String packageName, int userId) {
        AppScopeInfo info = new AppScopeInfo();
        if (!isCurrentUser(userId)) {
            return info;
        }
        File scopeFile = new File(getScopeFilePath(packageName, userId));
        try {
            String content = FileUtils.readString(scopeFile.getAbsolutePath());
            if (!TextUtils.isEmpty(content)) {
                info.fromJson(new JSONObject(content));
                return info;
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to read scope file for " + packageName, e);
        }
        return info;
    }

    /**
     * 处理checkAndUpdateModuleScope相关逻辑。
     */
    private static AppScopeInfo checkAndUpdateModuleScope(String packageName, int userId){
        if (!isCurrentUser(userId)) {
            Log.w(TAG, "Ignore cross-user scope read for " + packageName + " user=" + userId);
            return new AppScopeInfo();
        }
        AppScopeInfo info = readScopeInfo(packageName, userId);

        if (FPAApp.appContext == null) {
            return info;
        }

        try {
            IAppInfoProvider provider = IAppInfoProvider.checkAndGetProvider(FPAApp.appContext);
            boolean needUpdate = false;
            Iterator<Map.Entry<String, ModuleScopeInfo>> iterator = info.scopes.entrySet().iterator();
            while (iterator.hasNext()) {
                Map.Entry<String, ModuleScopeInfo> entry = iterator.next();
                String pkgName = entry.getKey();
                ModuleScopeInfo scopeInfo = entry.getValue();
                if (scopeInfo == null || TextUtils.isEmpty(pkgName)) {
                    iterator.remove();
                    needUpdate = true;
                    continue;
                }
                if (TextUtils.isEmpty(scopeInfo.apkPath) || !new File(scopeInfo.apkPath).exists()){
                    IAppInfoProvider.AppInfo appInfo = provider.queryAppInfoByPackageName(pkgName);
                    if (appInfo != null){
                        scopeInfo.apkPath = appInfo.apkPath;
                        needUpdate = true;
                    }else {
                        iterator.remove();
                        needUpdate = true;
                    }
                }
            }

            if (needUpdate){
                writeScopeToMedia(packageName, info, userId);
            }
        }catch (Exception ignored){ }
        return info;
    }

    /**
     * 处理checkAndUpdateModuleScope相关逻辑。
     */
    private static AppScopeInfo checkAndUpdateModuleScope(String packageName){
        return checkAndUpdateModuleScope(packageName, getCurrentUserId());
    }

    /**
     * 获取AppScopeInfo相关信息。
     */
    public static AppScopeInfo getAppScopeInfo(String packageName){
        try {
            return checkAndUpdateModuleScope(packageName, getCurrentUserId());
        }catch (Exception ignored){
            return new AppScopeInfo();
        }
    }

    /**
     * 获取AppScopeInfo相关信息。
     */
    public static AppScopeInfo getAppScopeInfo(String packageName, int userId){
        try {
            return checkAndUpdateModuleScope(packageName, userId);
        }catch (Exception ignored){
            return new AppScopeInfo();
        }
    }

    /**
     * 获取ScopeFilePath相关信息。
     */
    public static String getScopeFilePath(String packageName) {
        return getScopeFilePath(packageName, getCurrentUserId());
    }

    /**
     * 获取ScopeFilePath相关信息。
     */
    public static String getScopeFilePath(String packageName, int userId) {
        String fileName = DataUtils.getStrSha1(packageName + ".scope");
        if (TextUtils.isEmpty(fileName)) {
            fileName = String.valueOf((packageName + ".scope").hashCode());
        }
        File dir = getScopeDir(packageName, userId);
        return new File(dir, fileName).getAbsolutePath();
    }

    /**
     * 写入ScopeToMedia相关内容。
     */
    private static void writeScopeToMedia(String packageName, AppScopeInfo scope, int userId) {
        if (!isCurrentUser(userId)) {
            Log.w(TAG, "Ignore cross-user scope write for " + packageName + " user=" + userId);
            return;
        }
        try {
            File dir = getScopeDir(packageName, userId);
            if (!dir.exists() && !dir.mkdirs()) {
                Log.w(TAG, "Failed to create media scope dir for " + packageName);
                return;
            }
            String scopeFilePath = getScopeFilePath(packageName, userId);
            if (scope == null || !scope.hasEnabledScopes()) {
                FileUtils.delete(new File(scopeFilePath));
                return;
            }
            FileUtils.write(scopeFilePath, scope.toJson().toString());
        } catch (Exception e) {
            Log.e(TAG, "Failed to write scope file for " + packageName, e);
        }
    }

    /**
     * 写入ScopeToMedia相关内容。
     */
    private static void writeScopeToMedia(String packageName, AppScopeInfo scope) {
        writeScopeToMedia(packageName, scope, getCurrentUserId());
    }

    /**
     * 处理notifyRemoteScopeChanged相关逻辑。
     */
    private static void notifyRemoteScopeChanged() {
        try {
            IRemoteService service = DaemonServiceController.getCachedRemoteService();
            if (service != null) {
                service.refreshXposedServices();
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to notify remote Xposed service refresh", e);
        }
    }

    /**
     * 处理buildModuleScopeInfo相关逻辑。
     */
    private static ModuleScopeInfo buildModuleScopeInfo(String modulePackageName) {
        if (FPAApp.appContext == null) {
            return null;
        }
        try {
            IAppInfoProvider.AppInfo appInfo = IAppInfoProvider.checkAndGetProvider(FPAApp.appContext)
                    .queryAppInfoByPackageName(modulePackageName);
            if (appInfo == null) {
                return null;
            }
            AppHelper.ModuleAppInfo moduleInfo = AppHelper.checkIsXposedModule(appInfo);
            if (moduleInfo == null) {
                return null;
            }
            ModuleScopeInfo scopeInfo = new ModuleScopeInfo();
            scopeInfo.packageName = modulePackageName;
            scopeInfo.apkPath = moduleInfo.apkPath;
            scopeInfo.useApiLevel = moduleInfo.getDefaultUseApiLevel();
            return scopeInfo;
        } catch (Exception e) {
            Log.w(TAG, "Failed to resolve module info for " + modulePackageName, e);
            return null;
        }
    }

    /**
     * 处理scanMediaScopePackages相关逻辑。
     */
    private static LinkedHashSet<String> scanMediaScopePackages(int userId) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        try {
            File mediaRoot = getMediaRootDir(userId);
            File[] packageDirs = mediaRoot.listFiles();
            if (packageDirs == null) {
                return result;
            }
            for (File packageDir : packageDirs) {
                if (packageDir == null || !packageDir.isDirectory()) {
                    continue;
                }
                String targetPackage = packageDir.getName();
                if (TextUtils.isEmpty(targetPackage)) {
                    continue;
                }
                File scopeFile = new File(getScopeFilePath(targetPackage, userId));
                if (scopeFile.isFile()) {
                    result.add(targetPackage);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to scan media scope packages", e);
        }
        return result;
    }

    /**
     * 获取EnabledTargetPackagesForModule相关信息。
     */
    public static synchronized List<String> getEnabledTargetPackagesForModule(String modulePackageName, int userId) {
        if (!isCurrentUser(userId)) {
            Log.w(TAG, "Ignore cross-user enabled scope query for module " + modulePackageName + " user=" + userId);
            return Collections.emptyList();
        }
        try {
            LinkedHashSet<String> candidates = scanMediaScopePackages(userId);
            LinkedHashSet<String> result = new LinkedHashSet<>();
            for (String targetPackage : candidates) {
                if (TextUtils.isEmpty(targetPackage)) {
                    continue;
                }
                ModuleScopeInfo scopeInfo = checkAndUpdateModuleScope(targetPackage, userId).scopes.get(modulePackageName);
                if (scopeInfo != null && scopeInfo.globalEnable) {
                    result.add(targetPackage);
                }
            }
            return new ArrayList<>(result);
        } catch (Exception e) {
            Log.w(TAG, "Failed to collect enabled scope for module " + modulePackageName, e);
            return Collections.emptyList();
        }
    }

    /**
     * 处理grantScopeForModule相关逻辑。
     */
    public static synchronized List<String> grantScopeForModule(String modulePackageName, Collection<String> targetPackages, int userId) {
        ModuleScopeInfo template = buildModuleScopeInfo(modulePackageName);
        return grantScopeForModule(modulePackageName, targetPackages, userId, template);
    }

    /**
     * 处理grantScopeForModule相关逻辑。
     */
    public static synchronized List<String> grantScopeForModule(String modulePackageName,
                                                                Collection<String> targetPackages,
                                                                int userId,
                                                                String apkPath,
                                                                int useApiLevel) {
        ModuleScopeInfo template = new ModuleScopeInfo();
        template.packageName = modulePackageName;
        template.apkPath = apkPath;
        template.useApiLevel = useApiLevel;
        return grantScopeForModule(modulePackageName, targetPackages, userId, template);
    }

    /**
     * 处理grantScopeForModule相关逻辑。
     */
    private static List<String> grantScopeForModule(String modulePackageName,
                                                    Collection<String> targetPackages,
                                                    int userId,
                                                    ModuleScopeInfo template) {
        if (!isCurrentUser(userId)) {
            Log.w(TAG, "Ignore cross-user scope grant for module " + modulePackageName + " user=" + userId);
            return Collections.emptyList();
        }
        if (template == null || targetPackages == null || targetPackages.isEmpty()) {
            return Collections.emptyList();
        }

        ArrayList<String> approved = new ArrayList<>();
        for (String targetPackage : targetPackages) {
            if (TextUtils.isEmpty(targetPackage)) {
                continue;
            }
            AppScopeInfo appScopeInfo = getAppScopeInfo(targetPackage, userId);
            ModuleScopeInfo scopeInfo = appScopeInfo.scopes.computeIfAbsent(modulePackageName, key -> {
                ModuleScopeInfo info = new ModuleScopeInfo();
                info.packageName = template.packageName;
                info.apkPath = template.apkPath;
                info.useApiLevel = template.useApiLevel;
                return info;
            });
            scopeInfo.packageName = template.packageName;
            scopeInfo.apkPath = template.apkPath;
            if (scopeInfo.useApiLevel <= 0) {
                scopeInfo.useApiLevel = template.useApiLevel;
            }
            scopeInfo.globalEnable = true;
            writeAppScope(targetPackage, appScopeInfo, userId);
            approved.add(targetPackage);
        }
        return approved;
    }

    /**
     * 移除ScopeForModule相关内容。
     */
    public static synchronized void removeScopeForModule(String modulePackageName, Collection<String> targetPackages, int userId) {
        if (!isCurrentUser(userId)) {
            Log.w(TAG, "Ignore cross-user scope removal for module " + modulePackageName + " user=" + userId);
            return;
        }
        if (targetPackages == null || targetPackages.isEmpty()) {
            return;
        }

        for (String targetPackage : targetPackages) {
            if (TextUtils.isEmpty(targetPackage)) {
                continue;
            }
            AppScopeInfo appScopeInfo = getAppScopeInfo(targetPackage, userId);
            ModuleScopeInfo scopeInfo = appScopeInfo.scopes.get(modulePackageName);
            if (scopeInfo == null) {
                continue;
            }
            scopeInfo.globalEnable = false;
            if (!scopeInfo.isEnabled()) {
                appScopeInfo.scopes.remove(modulePackageName);
            }
            writeAppScope(targetPackage, appScopeInfo, userId);
        }
    }

    /**
     * 清理当前用户媒体目录下所有目标应用的 FPA 作用域文件，仅删除 scope 文件本身，不动其它媒体文件。
     */
    public static synchronized void clearAllScopeFiles() {
        int userId = getCurrentUserId();
        try {
            for (String targetPackage : scanMediaScopePackages(userId)) {
                File scopeFile = new File(getScopeFilePath(targetPackage, userId));
                if (scopeFile.isFile() && !scopeFile.delete()) {
                    Log.w(TAG, "Failed to delete scope file for " + targetPackage);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to clear scope files", e);
        }
    }

    /**
     * 处理syncScopeToFile相关逻辑。
     */
    public static synchronized void syncScopeToFile(String packageName) {
        syncScopeToFile(packageName, getCurrentUserId());
    }

    /**
     * 处理syncScopeToFile相关逻辑。
     */
    public static synchronized void syncScopeToFile(String packageName, int userId) {
        if (!isCurrentUser(userId)) {
            Log.w(TAG, "Ignore cross-user scope sync for " + packageName + " user=" + userId);
            return;
        }
        writeScopeToMedia(packageName, checkAndUpdateModuleScope(packageName, userId), userId);
    }

    /**
     * 写入AppScope相关内容。
     */
    public static synchronized void writeAppScope(String packageName, AppScopeInfo scope){
        writeAppScope(packageName, scope, getCurrentUserId());
    }

    /**
     * 写入AppScope相关内容。
     */
    public static synchronized void writeAppScope(String packageName, AppScopeInfo scope, int userId){
        if (!isCurrentUser(userId)) {
            Log.w(TAG, "Ignore cross-user app scope write for " + packageName + " user=" + userId);
            return;
        }
        writeScopeToMedia(packageName, scope, userId);
        notifyRemoteScopeChanged();
    }

    private static boolean isValidPackageName(String packageName) {
        return packageName != null && PACKAGE_NAME_PATTERN.matcher(packageName).matches();
    }

    /**
     * 导出当前用户所有生效的作用域配置，供备份中心写入 .fpa-backup.json。
     * 仅导出 globalEnable 的模块，与运行期写入媒体目录的结构保持一致。
     */
    public static synchronized JSONObject exportScopesForBackup() {
        JSONObject root = new JSONObject();
        JSONObject targets = new JSONObject();
        int userId = getCurrentUserId();
        try {
            for (String targetPackage : scanMediaScopePackages(userId)) {
                if (!isValidPackageName(targetPackage)) {
                    continue;
                }
                AppScopeInfo info = readScopeInfo(targetPackage, userId);
                if (info == null || !info.hasEnabledScopes()) {
                    continue;
                }
                targets.put(targetPackage, info.toJson());
            }
            root.put("targets", targets);
        } catch (Exception e) {
            Log.w(TAG, "Failed to export scopes", e);
        }
        return root;
    }

    /**
     * 校验备份中的作用域结构并返回目标应用数量；不写入任何文件。
     * 非法包名会被拒绝，避免导入时构造越界目录或路径穿越。
     */
    public static synchronized int validateScopesForBackup(JSONObject payload) {
        if (payload == null) {
            throw new IllegalArgumentException("scope payload is null");
        }
        JSONObject targets = payload.optJSONObject("targets");
        if (targets == null) {
            throw new IllegalArgumentException("scope targets missing");
        }
        Iterator<String> keys = targets.keys();
        while (keys.hasNext()) {
            String targetPackage = keys.next();
            if (!isValidPackageName(targetPackage)) {
                throw new IllegalArgumentException("invalid target package: " + targetPackage);
            }
            JSONObject targetObj = targets.optJSONObject(targetPackage);
            if (targetObj == null) {
                throw new IllegalArgumentException("invalid scope entry: " + targetPackage);
            }
            JSONArray scopes = targetObj.optJSONArray("scopes");
            if (scopes == null) {
                throw new IllegalArgumentException("scope list missing: " + targetPackage);
            }
            for (int i = 0; i < scopes.length(); i++) {
                JSONObject item = scopes.optJSONObject(i);
                if (item == null) {
                    throw new IllegalArgumentException("invalid module entry in " + targetPackage);
                }
                String modulePackage = item.optString("packageName", item.optString("pkg", "")).trim();
                if (modulePackage.isEmpty()) {
                    throw new IllegalArgumentException("empty module package in " + targetPackage);
                }
                if (!isValidPackageName(modulePackage)) {
                    throw new IllegalArgumentException("invalid module package in " + targetPackage + ": " + modulePackage);
                }
            }
        }
        return targets.length();
    }

    /**
     * 导入备份中的作用域配置。
     * merge=true 合并到现有目标配置（同一模块覆盖，其余保留）；false 则先清空当前用户全部作用域再写入。
     * 任一目标写入失败会抛出 IOException，由调用方通过快照回滚。
     */
    public static synchronized int importScopesFromBackup(JSONObject payload, boolean merge) throws IOException {
        validateScopesForBackup(payload);
        int userId = getCurrentUserId();
        JSONObject targets = payload.optJSONObject("targets");
        if (targets == null) {
            throw new IllegalArgumentException("scope targets missing");
        }
        LinkedHashMap<String, AppScopeInfo> incoming = new LinkedHashMap<>();
        Iterator<String> keys = targets.keys();
        while (keys.hasNext()) {
            String targetPackage = keys.next();
            if (!isValidPackageName(targetPackage)) {
                throw new IllegalArgumentException("invalid target package: " + targetPackage);
            }
            JSONObject targetJson = targets.optJSONObject(targetPackage);
            if (targetJson == null) {
                throw new IllegalArgumentException("invalid scope entry: " + targetPackage);
            }
            AppScopeInfo parsed = new AppScopeInfo();
            parsed.fromJson(targetJson);
            incoming.put(targetPackage, parsed);
        }
        try {
            if (!merge) {
                for (String existingTarget : scanMediaScopePackages(userId)) {
                    File scopeFile = new File(getScopeFilePath(existingTarget, userId));
                    if (scopeFile.isFile() && !scopeFile.delete()) {
                        throw new IOException("failed to delete existing scope: " + existingTarget);
                    }
                }
            }
            int imported = 0;
            for (Map.Entry<String, AppScopeInfo> entry : incoming.entrySet()) {
                String targetPackage = entry.getKey();
                AppScopeInfo mergedScope;
                if (merge) {
                    AppScopeInfo existing = readScopeInfo(targetPackage, userId);
                    if (existing == null) {
                        existing = new AppScopeInfo();
                    }
                    for (Map.Entry<String, ModuleScopeInfo> module : entry.getValue().scopes.entrySet()) {
                        if (isValidPackageName(module.getKey())) {
                            existing.scopes.put(module.getKey(), module.getValue());
                        }
                    }
                    mergedScope = existing;
                } else {
                    mergedScope = entry.getValue();
                }
                if (mergedScope.hasEnabledScopes()) {
                    writeScopeToMedia(targetPackage, mergedScope, userId);
                    File written = new File(getScopeFilePath(targetPackage, userId));
                    if (!written.isFile()) {
                        throw new IOException("failed to write scope: " + targetPackage);
                    }
                } else {
                    File scopeFile = new File(getScopeFilePath(targetPackage, userId));
                    if (scopeFile.exists() && !scopeFile.delete()) {
                        throw new IOException("failed to remove empty scope: " + targetPackage);
                    }
                }
                imported++;
            }
            notifyRemoteScopeChanged();
            return imported;
        } catch (IOException e) {
            notifyRemoteScopeChanged();
            throw e;
        } catch (Exception e) {
            notifyRemoteScopeChanged();
            throw new IOException("failed to import scopes", e);
        }
    }
}
