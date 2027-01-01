package fpa.core.module;

import android.content.Context;
import android.text.TextUtils;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

import fpa.hook.FPAHook;

/**
 * RemoteModuleProvider 提供器，负责封装数据访问或能力分发逻辑。
 */
public class RemoteModuleProvider implements IModuleProvider{
    private final LocalStoreModuleProvider localProvider;

    /**
     * 初始化RemoteModuleProvider实例。
     */
    public RemoteModuleProvider(Context context) {
        localProvider = new LocalStoreModuleProvider(context);
    }

    /**
     * 获取Modules相关信息。
     */
    @Override
    public List<RemoteModule> getModules() {
        try {
            return localProvider.getModules();
        }catch (Exception e){
            // 兜底只记日志：再次调用同一个可能抛异常的方法会直接把异常抛给上层
            FPAHook.log0("RemoteService", Log.getStackTraceString(e));
            return new ArrayList<>();
        }
    }

    /**
     * 刷新ScopeModulePaths相关状态。
     */
    public void refreshScopeModulePaths() {
        localProvider.refreshScopeModulePaths();
    }

    /**
     * 处理parseModules相关逻辑。
     */
    public static List<RemoteModule> parseModules(String reply) throws JSONException {
        List<RemoteModule> remoteModules = new ArrayList<>();
        if (TextUtils.isEmpty(reply)) {
            return remoteModules;
        }

        String normalized = reply.trim();
        if (normalized.startsWith("[")) {
            appendSharedScopeModules(remoteModules, new JSONArray(normalized));
            return remoteModules;
        }

        JSONArray arr = new JSONObject(normalized).optJSONArray("scopes");
        if (arr == null) {
            return remoteModules;
        }

        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.optJSONObject(i);
            if (obj == null) {
                continue;
            }
            if (!obj.optBoolean("globalEnable", true)) {
                continue;
            }
            RemoteModule remoteModule = new RemoteModule();
            remoteModule.apkPath = firstNonEmpty(obj, "apkPath", "path");
            remoteModule.packageName = firstNonEmpty(obj, "packageName", "pkg");
            remoteModule.useApiLevel = obj.optInt("useApiLevel", obj.optInt("apiLevel"));
            if (TextUtils.isEmpty(remoteModule.apkPath) || TextUtils.isEmpty(remoteModule.packageName)) {
                continue;
            }
            remoteModules.add(remoteModule);
        }
        return remoteModules;
    }

    /**
     * 处理appendSharedScopeModules相关逻辑。
     */
    private static void appendSharedScopeModules(List<RemoteModule> remoteModules, JSONArray arr) throws JSONException {
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.optJSONObject(i);
            if (obj == null) {
                continue;
            }
            RemoteModule remoteModule = new RemoteModule();
            remoteModule.apkPath = firstNonEmpty(obj, "path", "apkPath");
            remoteModule.packageName = firstNonEmpty(obj, "pkg", "packageName");
            remoteModule.useApiLevel = obj.optInt("useApiLevel", obj.optInt("apiLevel"));
            if (TextUtils.isEmpty(remoteModule.apkPath) || TextUtils.isEmpty(remoteModule.packageName)) {
                continue;
            }
            remoteModules.add(remoteModule);
        }
    }

    private static String firstNonEmpty(JSONObject obj, String firstKey, String secondKey) {
        String value = obj.optString(firstKey, "");
        if (TextUtils.isEmpty(value)) {
            value = obj.optString(secondKey, "");
        }
        return value;
    }
}
