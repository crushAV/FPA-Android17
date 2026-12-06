package fun.fpa.provider;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import fun.fpa.patcher.AppPatchHandler;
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

    /**
     * 首次启动时把内置签名释放到私有目录并登记到 config.json，
     * 否则用户不导入 jks 时签名列表为空，打补丁页会直接退出。
     */
    public static void ensureBuiltinSignature() {
        try {
            String dir = FPAApp.appContext.getFilesDir() + "/custom_jks/";
            String localConfigPath = dir + "config.json";
            new java.io.File(dir).mkdirs();

            JSONObject json;
            try {
                json = new JSONObject(FileUtils.readString(localConfigPath));
            } catch (Exception e) {
                json = new JSONObject();
            }

            // 旧的单签名字段已经废弃，清理掉避免出现一个指向不存在文件的条目
            if (json.has("builtin_fpa")) {
                json.remove("builtin_fpa");
                java.io.File legacy = new java.io.File(dir + "builtin_fpa.p12");
                if (legacy.isFile()) {
                    legacy.delete();
                }
            }

            boolean changed = false;
            for (String[] builtin : BUILTIN_SIGNATURES) {
                String id = builtin[0];
                String assetName = builtin[1];
                String keyPath = dir + id + ".jks";

                boolean registered = json.has(id)
                        && new java.io.File(json.getJSONObject(id).optString("path", "")).isFile();
                if (registered) {
                    continue;
                }

                java.io.File keyFile = new java.io.File(keyPath);
                if (!keyFile.isFile()) {
                    try (InputStream in = FPAApp.class.getClassLoader().getResourceAsStream("assets/" + assetName)) {
                        if (in == null) {
                            // 安装包里没带这个 assets，跳过，不影响其它签名
                            continue;
                        }
                        ByteArrayOutputStream out = new ByteArrayOutputStream();
                        DataUtils.copyStream(in, out);
                        FileUtils.write(keyPath, out.toByteArray());
                    }
                }

                JSONObject item = new JSONObject();
                item.put("path", keyPath);
                item.put("name", builtin[2]);
                item.put("key", builtin[3]);
                item.put("alias", builtin[4]);
                item.put("aliaskey", builtin[5]);
                json.put(id, item);
                changed = true;
            }

            if (changed) {
                FileUtils.write(localConfigPath, json.toString());
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    /**
     * 获取Signatures相关信息。
     */
    public static List<SignConfig> getSignatures() {
        List<SignConfig> signatures = new ArrayList<>();

        // 内置签名不能被删除；每次读取前自检，缺失就补回来。
        ensureBuiltinSignature();

        String localConfigPath = FPAApp.appContext.getFilesDir() + "/custom_jks/config.json";
        try {
            JSONObject json = new JSONObject(FileUtils.readString(localConfigPath));
            Iterator<String> keys = json.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                JSONObject item = json.getJSONObject(key);
                SignConfig config = new SignConfig();
                config.path = item.getString("path");
                config.name = item.getString("name");
                config.key = item.getString("key");
                config.alias = item.getString("alias");
                config.aliasKey = item.getString("aliaskey");
                config.p_custom_id = key;
                if (new java.io.File(config.path).isFile()) {
                    signatures.add(config);
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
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
    public static void removeCustomSignature(String p_custom_id) {
        if (isBuiltin(p_custom_id)) {
            // 内置签名随 APK 分发，删掉会让签名列表变空，这里直接复原。
            ensureBuiltinSignature();
            return;
        }
        try {
            String localConfigPath = FPAApp.appContext.getFilesDir() + "/custom_jks/config.json";
            JSONObject json = new JSONObject(FileUtils.readString(localConfigPath));
            json.remove(p_custom_id);
            FileUtils.write(localConfigPath, json.toString());
        }catch (Exception e){

        }

    }
    /**
     * 更新CustomSignature相关状态。
     */
    public static void updateCustomSignature(SignConfig config) throws Exception {
        if (isBuiltin(config.p_custom_id)) {
            // 内置签名的口令与别名是写死的，改了会导致签名失败。
            return;
        }
        String localConfigPath = FPAApp.appContext.getFilesDir() + "/custom_jks/config.json";
        JSONObject json = new JSONObject(FileUtils.readString(localConfigPath));
        JSONObject item = json.getJSONObject(config.p_custom_id);
        item.put("name", config.name);
        item.put("key", config.key);
        item.put("alias", config.alias);
        item.put("aliaskey", config.aliasKey);
        json.put(config.p_custom_id, item);
        FileUtils.write(localConfigPath, json.toString());
    }

    /**
     * 处理addNewCustomSignature相关逻辑。
     */
    public static void addNewCustomSignature(SignConfig config, byte[] jks) throws Exception {
        String custom_p_id = String.valueOf(Math.random());
        String localPath = FPAApp.appContext.getFilesDir() + "/custom_jks/" + custom_p_id;
        FileUtils.write(localPath, jks);

        config.path = localPath;

        String localConfigPath = FPAApp.appContext.getFilesDir() + "/custom_jks/config.json";
        JSONObject json;
        try {
            json = new JSONObject(FileUtils.readString(localConfigPath));
        }catch (Exception e){
            json = new JSONObject();
        }

        JSONObject new_item = new JSONObject();
        new_item.put("path", config.path);
        new_item.put("name", config.name);
        new_item.put("key", config.key);
        new_item.put("alias", config.alias);
        new_item.put("aliaskey", config.aliasKey);
        json.put(custom_p_id, new_item);

        FileUtils.write(localConfigPath, json.toString());
    }
}
