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
    private static final String BUILTIN_ID = "builtin_fpa";
    private static final String BUILTIN_ASSET = "assets/fpa_default.p12";
    private static final String BUILTIN_NAME = "FPA 默认签名";
    private static final String BUILTIN_PASSWORD = "12345678";
    private static final String BUILTIN_ALIAS = "fpa";

    /**
     * 是否为内置的 FPA 默认签名；它随 APK 分发，不允许编辑或删除。
     */
    public static boolean isBuiltin(String p_custom_id) {
        return BUILTIN_ID.equals(p_custom_id);
    }

    /**
     * 首次启动时把内置的 FPA 默认签名释放到私有目录并登记到 config.json，
     * 否则用户不导入 jks 时签名列表为空，打补丁页会直接退出。
     */
    public static void ensureBuiltinSignature() {
        try {
            String dir = FPAApp.appContext.getFilesDir() + "/custom_jks/";
            String keyPath = dir + BUILTIN_ID + ".p12";
            String localConfigPath = dir + "config.json";

            JSONObject json;
            try {
                json = new JSONObject(FileUtils.readString(localConfigPath));
            } catch (Exception e) {
                json = new JSONObject();
            }
            if (json.has(BUILTIN_ID) && new java.io.File(json.getJSONObject(BUILTIN_ID).optString("path")).isFile()) {
                return;
            }

            java.io.File keyFile = new java.io.File(keyPath);
            if (!keyFile.isFile()) {
                try (InputStream in = FPAApp.class.getClassLoader().getResourceAsStream(BUILTIN_ASSET)) {
                    if (in == null) {
                        return;
                    }
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    DataUtils.copyStream(in, out);
                    FileUtils.write(keyPath, out.toByteArray());
                }
            }

            JSONObject item = new JSONObject();
            item.put("path", keyPath);
            item.put("name", BUILTIN_NAME);
            item.put("key", BUILTIN_PASSWORD);
            item.put("alias", BUILTIN_ALIAS);
            item.put("aliaskey", BUILTIN_PASSWORD);
            json.put(BUILTIN_ID, item);
            FileUtils.write(localConfigPath, json.toString());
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

        // 内置默认签名固定排在最前，保证默认选择不需要额外导入 jks。
        signatures.sort((a, b) -> {
            boolean ab = BUILTIN_ID.equals(a.p_custom_id);
            boolean bb = BUILTIN_ID.equals(b.p_custom_id);
            return ab == bb ? 0 : (ab ? -1 : 1);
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
