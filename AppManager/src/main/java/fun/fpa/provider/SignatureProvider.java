package fun.fpa.provider;

import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

import fun.fpa.FPAApp;
import fun.fpa.patcher.SignConfig;
import fun.fpa.utils.DataUtils;
import fun.fpa.utils.FileUtils;

/**
 * SignatureProvider 提供器，负责封装数据访问或能力分发逻辑。
 */
public class SignatureProvider {
    /**
     * 内置签名表：{id, assets 文件名, 显示名, storepassword, alias, keypassword}。
     * 这两个签名随 APK 分发，不允许删除，用来保证首次安装即可直接打补丁。
     */
    private static final String[][] BUILTIN_SIGNATURES = {
            {"builtin_fpa_app", "fpa_app.jks", "FPA 官方签名", "12345678", "app", "12345678"},
            {"builtin_lspatch_app", "lspatch_app.jks", "LSPatch 默认签名", "123456", "key0", "123456"},
    };

    /**
     * 内置签名在表中的位置；非内置签名返回表长度（排在最后）。
     */
    private static int builtinIndex(String p_custom_id) {
        if (p_custom_id != null) {
            for (int i = 0; i < BUILTIN_SIGNATURES.length; i++) {
                if (BUILTIN_SIGNATURES[i][0].equals(p_custom_id)) {
                    return i;
                }
            }
        }
        return BUILTIN_SIGNATURES.length;
    }

    /**
     * 是否为内置签名；内置签名随 APK 分发，不允许编辑或删除。
     */
    public static boolean isBuiltin(String p_custom_id) {
        if (p_custom_id == null) {
            return false;
        }
        for (String[] builtin : BUILTIN_SIGNATURES) {
            if (builtin[0].equals(p_custom_id)) {
                return true;
            }
        }
        return false;
    }

    private static final String TAG = "SignatureProvider";
    private static final String PREFS_NAME = "signature_prefs";
    private static final String KEY_BUILTIN_ENABLED = "builtin_enabled";

    /** 内置签名默认启用；用户可在签名管理页关闭，关闭后不再加载内置签名。 */
    public static boolean isBuiltinEnabled() {
        try {
            return FPAApp.appContext.getSharedPreferences(PREFS_NAME, 0)
                    .getBoolean(KEY_BUILTIN_ENABLED, true);
        } catch (Throwable e) {
            return true;
        }
    }

    /** 切换内置签名开关；关闭时清理已释放的内置密钥文件与配置项。 */
    public static synchronized void setBuiltinEnabled(boolean enabled) {
        if (!FPAApp.appContext.getSharedPreferences(PREFS_NAME, 0)
                .edit().putBoolean(KEY_BUILTIN_ENABLED, enabled).commit()) {
            Log.w(TAG, "persist builtin signature switch failed");
        }
        if (enabled) {
            ensureBuiltinSignature();
        } else {
            removeBuiltinEntries();
        }
    }

    private static String[] findBuiltin(String id) {
        if (id != null) {
            for (String[] builtin : BUILTIN_SIGNATURES) {
                if (builtin[0].equals(id)) {
                    return builtin;
                }
            }
        }
        return null;
    }

    private static void removeBuiltinEntries() {
        try {
            JSONObject json = readConfig();
            boolean changed = false;
            for (String[] builtin : BUILTIN_SIGNATURES) {
                if (json.has(builtin[0])) {
                    json.remove(builtin[0]);
                    changed = true;
                }
                File keyFile = new File(customDir(), builtin[0] + ".jks");
                if (keyFile.isFile() && !keyFile.delete()) {
                    Log.w(TAG, "failed to delete builtin signature file: " + keyFile);
                }
            }
            if (changed) {
                writeConfig(json);
            }
        } catch (Throwable e) {
            Log.w(TAG, "removeBuiltinEntries failed", e);
        }
    }

    private static File customDir() {
        File dir = new File(FPAApp.appContext.getFilesDir(), "custom_jks");
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    private static File configFile() {
        return new File(customDir(), "config.json");
    }

    private static JSONObject readConfig() {
        try {
            String content = FileUtils.readString(configFile().getAbsolutePath());
            if (content != null && !content.trim().isEmpty()) {
                JSONObject obj = new JSONObject(content);
                return obj;
            }
        } catch (Throwable e) {
            Log.w(TAG, "read signature config failed, resetting", e);
        }
        return new JSONObject();
    }

    private static void writeConfig(JSONObject json) {
        FileUtils.write(configFile().getAbsolutePath(), json.toString());
    }

    /**
     * 首次启动时把内置签名释放到私有目录并登记到 config.json，
     * 否则用户不导入 jks 时签名列表为空，打补丁页会直接退出。
     */
    public static synchronized void ensureBuiltinSignature() {
        try {
            if (!isBuiltinEnabled()) {
                removeBuiltinEntries();
                return;
            }
            File dir = customDir();
            JSONObject json = readConfig();

            // 旧的单签名字段已经废弃，清理掉避免出现一个指向不存在文件的条目
            if (json.has("builtin_fpa")) {
                json.remove("builtin_fpa");
                File legacy = new File(dir, "builtin_fpa.p12");
                if (legacy.isFile()) {
                    //noinspection ResultOfMethodCallIgnored
                    legacy.delete();
                }
            }

            boolean changed = false;
            for (String[] builtin : BUILTIN_SIGNATURES) {
                String id = builtin[0];
                String assetName = builtin[1];
                File keyFile = new File(dir, id + ".jks");

                JSONObject existing = json.optJSONObject(id);
                String existingPath = existing == null ? "" : existing.optString("path", "");
                boolean registered = !existingPath.isEmpty() && new File(existingPath).isFile();
                if (registered) {
                    // 内置签名口令不再明文落盘到 config.json，统一从内存表读取；
                    // 兼容清理旧版本写入的明文口令字段。
                    if (existing.has("key") || existing.has("aliaskey")) {
                        existing.remove("key");
                        existing.remove("aliaskey");
                        json.put(id, existing);
                        changed = true;
                    }
                    continue;
                }

                if (!keyFile.isFile()) {
                    try (InputStream in = FPAApp.appContext.getAssets().open(assetName)) {
                        ByteArrayOutputStream out = new ByteArrayOutputStream();
                        DataUtils.copyStream(in, out);
                        FileUtils.write(keyFile.getAbsolutePath(), out.toByteArray());
                    } catch (Exception e) {
                        // 安装包里没带这个 assets，跳过，不影响其它签名
                        Log.w(TAG, "builtin signature asset missing: " + assetName, e);
                        continue;
                    }
                }

                JSONObject item = new JSONObject();
                item.put("path", keyFile.getAbsolutePath());
                item.put("name", builtin[2]);
                item.put("alias", builtin[4]);
                json.put(id, item);
                changed = true;
            }

            if (changed) {
                writeConfig(json);
            }
        } catch (Exception e) {
            Log.e(TAG, "ensureBuiltinSignature failed", e);
        }
    }

    /**
     * 获取Signatures相关信息。
     */
    public static synchronized List<SignConfig> getSignatures() {
        List<SignConfig> signatures = new ArrayList<>();

        // 内置签名不能被删除；每次读取前自检，缺失就补回来。
        ensureBuiltinSignature();

        try {
            JSONObject json = readConfig();
            Iterator<String> keys = json.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                try {
                    JSONObject item = json.optJSONObject(key);
                    if (item == null) {
                        continue;
                    }
                    String[] builtin = findBuiltin(key);
                    if (builtin != null && !isBuiltinEnabled()) {
                        continue;
                    }
                    SignConfig config = new SignConfig();
                    config.path = item.optString("path", "");
                    config.name = item.optString("name", "");
                    config.key = builtin != null ? builtin[3] : item.optString("key", "");
                    config.alias = item.optString("alias", "");
                    config.aliasKey = builtin != null ? builtin[5] : item.optString("aliaskey", "");
                    config.p_custom_id = key;
                    if (!config.path.isEmpty() && new File(config.path).isFile()) {
                        signatures.add(config);
                    }
                } catch (Throwable e) {
                    Log.w(TAG, "skip invalid signature entry: " + key, e);
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "getSignatures failed", e);
        }

        // 内置签名按内置表顺序排在最前（FPA 官方优先），自定义签名排在后面。
        signatures.sort((a, b) -> {
            int ai = builtinIndex(a.p_custom_id);
            int bi = builtinIndex(b.p_custom_id);
            if (ai != bi) {
                return ai - bi;
            }
            return 0;
        });

        return signatures;
    }
    /**
     * 移除CustomSignature相关内容。
     */
    public static synchronized void removeCustomSignature(String p_custom_id) {
        if (isBuiltin(p_custom_id)) {
            // 内置签名随 APK 分发，删掉会让签名列表变空，这里直接复原。
            ensureBuiltinSignature();
            return;
        }
        if (p_custom_id == null || p_custom_id.isEmpty()) {
            return;
        }
        try {
            JSONObject json = readConfig();
            JSONObject removed = json.optJSONObject(p_custom_id);
            if (removed == null && !json.has(p_custom_id)) {
                return;
            }
            json.remove(p_custom_id);
            writeConfig(json);

            if (removed != null) {
                String removedPath = removed.optString("path", "");
                if (!removedPath.isEmpty()) {
                    File candidate = new File(removedPath);
                    File dir = customDir();
                    String dirCanonical = dir.getCanonicalPath() + File.separator;
                    String candidateCanonical = candidate.getCanonicalPath();
                    boolean referencedByOthers = false;
                    Iterator<String> keys = json.keys();
                    while (keys.hasNext()) {
                        JSONObject other = json.optJSONObject(keys.next());
                        if (other != null && other.optString("path", "").equals(removedPath)) {
                            referencedByOthers = true;
                            break;
                        }
                    }
                    if (!referencedByOthers && candidateCanonical.startsWith(dirCanonical)
                            && candidate.isFile() && !candidate.delete()) {
                        Log.w(TAG, "failed to delete signature key file: " + candidateCanonical);
                    }
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "removeCustomSignature failed", e);
        }
    }
    /**
     * 更新CustomSignature相关状态。
     */
    public static synchronized void updateCustomSignature(SignConfig config) throws Exception {
        if (config == null || config.p_custom_id == null) {
            throw new IllegalArgumentException("invalid signature config");
        }
        if (isBuiltin(config.p_custom_id)) {
            // 内置签名的口令与别名是写死的，改了会导致签名失败。
            return;
        }
        JSONObject json = readConfig();
        JSONObject item = json.optJSONObject(config.p_custom_id);
        if (item == null) {
            throw new IllegalStateException("signature not found: " + config.p_custom_id);
        }
        item.put("name", config.name);
        item.put("key", config.key);
        item.put("alias", config.alias);
        item.put("aliaskey", config.aliasKey);
        json.put(config.p_custom_id, item);
        writeConfig(json);
    }

    /**
     * 处理addNewCustomSignature相关逻辑。
     */
    public static synchronized void addNewCustomSignature(SignConfig config, byte[] jks) throws Exception {
        if (config == null) {
            throw new IllegalArgumentException("signature config is null");
        }
        if (jks == null || jks.length == 0) {
            throw new IllegalArgumentException("signature keystore is empty");
        }
        String custom_p_id = UUID.randomUUID().toString();
        File keyFile = new File(customDir(), custom_p_id + ".jks");
        FileUtils.write(keyFile.getAbsolutePath(), jks);

        config.p_custom_id = custom_p_id;
        config.path = keyFile.getAbsolutePath();

        try {
            JSONObject json = readConfig();
            JSONObject new_item = new JSONObject();
            new_item.put("path", config.path);
            new_item.put("name", config.name);
            new_item.put("key", config.key);
            new_item.put("alias", config.alias);
            new_item.put("aliaskey", config.aliasKey);
            json.put(custom_p_id, new_item);
            writeConfig(json);
        } catch (Exception e) {
            //noinspection ResultOfMethodCallIgnored
            keyFile.delete();
            throw e;
        }
    }
}
