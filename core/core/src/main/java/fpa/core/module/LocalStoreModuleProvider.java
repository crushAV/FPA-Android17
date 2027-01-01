package fpa.core.module;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Environment;
import android.text.TextUtils;

import java.io.File;
import java.util.Collections;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

import fpa.hook.AppEnv;
import fpa.hook.FPAHook;
import fpa.utils.DataUtils;
import fpa.utils.FileUtils;

/**
 * LocalStoreModuleProvider 提供器，负责封装数据访问或能力分发逻辑。
 */
class LocalStoreModuleProvider implements IModuleProvider{
    private static final String TAG = "LocalStoreModuleProvider";
    private final Context context;

    /**
     * 初始化LocalStoreModuleProvider实例。
     */
    public LocalStoreModuleProvider(Context context){
        this.context = context;
    }

    /**
     * 获取Modules相关信息。
     */
    @Override
    public List<RemoteModule> getModules() {
        try {
            return RemoteModuleProvider.parseModules(FileUtils.readString(getScopeFilePath()));
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    /**
     * 刷新ScopeModulePaths相关状态。
     */
    public void refreshScopeModulePaths() {
        if (context == null) {
            return;
        }
        String scopeFilePath = getScopeFilePath();
        try {
            String content = FileUtils.readString(scopeFilePath);
            if (TextUtils.isEmpty(content)) {
                return;
            }
            String normalized = content.trim();
            if (TextUtils.isEmpty(normalized)) {
                return;
            }

            boolean changed;
            String updatedContent;
            if (normalized.startsWith("[")) {
                JSONArray scopes = new JSONArray(normalized);
                changed = refreshScopeArray(scopes, true);
                updatedContent = scopes.toString();
            } else {
                JSONObject root = new JSONObject(normalized);
                JSONArray scopes = root.optJSONArray("scopes");
                if (scopes == null) {
                    return;
                }
                changed = refreshScopeArray(scopes, false);
                updatedContent = root.toString();
            }

            if (changed) {
                FileUtils.writeAtomic(scopeFilePath, updatedContent);
            }
        } catch (Exception e) {
            FPAHook.log0(TAG, "refresh scope module paths failed " + e);
        }
    }

    /**
     * 刷新ScopeArray相关状态。
     */
    private boolean refreshScopeArray(JSONArray scopes, boolean sharedArrayFormat) {
        boolean changed = false;
        for (int i = 0; i < scopes.length(); i++) {
            JSONObject scope = scopes.optJSONObject(i);
            if (scope == null) {
                continue;
            }

            String packageName = scope.optString("packageName", "");
            if (TextUtils.isEmpty(packageName)) {
                packageName = scope.optString("pkg", "");
            }
            if (TextUtils.isEmpty(packageName)) {
                continue;
            }

            String apkPath = scope.optString("apkPath", "");
            if (TextUtils.isEmpty(apkPath)) {
                apkPath = scope.optString("path", "");
            }
            if (!TextUtils.isEmpty(apkPath) && new File(apkPath).exists()) {
                continue;
            }

            String latestApkPath = resolveLatestApkPath(packageName);
            if (TextUtils.isEmpty(latestApkPath) || TextUtils.equals(apkPath, latestApkPath)) {
                continue;
            }

            try {
                if (sharedArrayFormat) {
                    scope.put("path", latestApkPath);
                } else {
                    scope.put("apkPath", latestApkPath);
                    if (scope.has("path")) {
                        scope.put("path", latestApkPath);
                    }
                }
                changed = true;
                FPAHook.log0(TAG, "refresh module apk path " + packageName + " -> " + latestApkPath);
            } catch (Exception ignored) {
            }
        }
        return changed;
    }

    /**
     * 处理resolveLatestApkPath相关逻辑。
     */
    private String resolveLatestApkPath(String packageName) {
        try {
            PackageManager packageManager = context.getPackageManager();
            PackageInfo packageInfo = packageManager.getPackageInfo(packageName, 0);
            if (packageInfo == null || packageInfo.applicationInfo == null) {
                return null;
            }
            String sourceDir = packageInfo.applicationInfo.sourceDir;
            if (TextUtils.isEmpty(sourceDir) || !new File(sourceDir).exists()) {
                return null;
            }
            return sourceDir;
        } catch (Exception ignored) {
            return null;
        }
    }

    /**
     * 获取ScopeFilePath相关信息。
     */
    private String getScopeFilePath() {
        String fileName = DataUtils.getStrSha1(AppEnv.packageName + ".scope");
        if (fileName == null || fileName.isEmpty()) {
            fileName = String.valueOf((AppEnv.packageName + ".scope").hashCode());
        }
        File dir = new File(Environment.getExternalStorageDirectory(), "Android/media/" + AppEnv.packageName);
        return new File(dir, fileName).getAbsolutePath();
    }
}
