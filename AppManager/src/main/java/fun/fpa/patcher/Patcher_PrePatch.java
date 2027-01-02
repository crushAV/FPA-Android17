package fun.fpa.patcher;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import fpa.ui.pages.AppPatchConfigActivity;
import fun.fpa.R;
import fun.fpa.utils.DataUtils;
import fun.fpa.utils.FileUtils;
import fun.fpa.utils.PMUtils;
import fun.fpa.utils.async.Async;

/**
 * 负责Patcher_PrePatch相关逻辑。
 */
public class Patcher_PrePatch {
    /**
     * 处理doProcess相关逻辑。
     */
    public static void doProcess(Context context, String input_base_apk, List<String> input_split_apks, boolean is_read_from_source){
        PatchConfig newConfig = new PatchConfig();
        newConfig.sourceApkPath = input_base_apk;
        newConfig.splitApkPaths = input_split_apks;
        Async.runLoading(context, operator -> {
            operator.setText(context.getString(R.string.patch_preprocessing_apk));

            File runDir = null;
            if (PMUtils.isapks(input_base_apk)){
                runDir = createRunDir(context);
                String canonicalDir = runDir.getCanonicalPath();
                String baseApkPath = null;
                newConfig.splitApkPaths = new ArrayList<>();
                try (ZipFile zf = new ZipFile(input_base_apk)) {
                    var zes = zf.entries();
                    while (zes.hasMoreElements()){
                        ZipEntry ze = zes.nextElement();
                        if (ze.isDirectory()) continue;
                        String name = ze.getName();
                        // apks 里可能混着 toc.pb 等非 APK 条目，只解 apk；
                        // 同时拒绝 ../ 和绝对路径，避免写到缓存目录之外。
                        if (!name.endsWith(".apk")) continue;
                        File targetFile = new File(runDir, name);
                        String canonicalTarget = targetFile.getCanonicalPath();
                        if (!canonicalTarget.startsWith(canonicalDir + File.separator)) {
                            continue;
                        }
                        File parent = targetFile.getParentFile();
                        if (parent != null && !parent.exists() && !parent.mkdirs()) {
                            throw new IllegalStateException("Failed to create cache dir for " + name);
                        }
                        try (InputStream zIns = zf.getInputStream(ze);
                             FileOutputStream fOus = new FileOutputStream(targetFile)) {
                            DataUtils.copyStream(zIns, fOus);
                        }
                        if ("base.apk".equals(name)){
                            baseApkPath = targetFile.getAbsolutePath();
                        }else {
                            newConfig.splitApkPaths.add(targetFile.getAbsolutePath());
                        }
                    }
                }
                if (baseApkPath == null) {
                    throw new IllegalStateException("apks archive has no base.apk");
                }
                newConfig.sourceApkPath = baseApkPath;
            }
            if (is_read_from_source){
                try (ZipFile zf = new ZipFile(newConfig.sourceApkPath)) {
                    ZipEntry ze = zf.getEntry("fpa/config.json");
                    if (ze != null) {
                        String s;
                        try (InputStream is = zf.getInputStream(ze)) {
                            s = new String(DataUtils.readAllBytes(is));
                        }
                        JSONObject json = new JSONObject(s);
                        newConfig.hook_core = PatchConfig.normalizeHookCore(json.optInt("hook_core"));
                        newConfig.bypass_sign_engine = PatchConfig.normalizeBypassEngine(
                                json.optInt("bypass_sign_engine"));
                        newConfig.bypass_sign_type = PatchConfig.normalizeBypassSignType(
                                newConfig.bypass_sign_engine, json.optInt("bypass_sign_type"));
                        newConfig.bypass_sign_enhance_mode = PatchConfig.normalizeBypassEnhanceMode(
                                json.optString("bypass_sign_enhance_mode", "auto"));
                        newConfig.inject_file_provider = json.optBoolean("fp");
                        newConfig.useDynamicLoader = json.optBoolean("dynamic_mode");
                        newConfig.standalone = json.optBoolean("standalone");
                    }
                }catch (Exception ignored){ }

                if (runDir == null) {
                    runDir = createRunDir(context);
                }
                restoreEmbeddedModules(context, newConfig, runDir);

                try (ZipFile zf = new ZipFile(newConfig.sourceApkPath)) {
                    ZipEntry ze = zf.getEntry("fpa/o_app.apk");
                    if (ze != null) {
                        File mCacheFile = new File(runDir, "o_app_temp.apk");
                        String mCache = mCacheFile.getAbsolutePath();
                        try (InputStream is = zf.getInputStream(ze);
                             OutputStream os = new FileOutputStream(mCacheFile)) {
                            DataUtils.copyStream(is, os);
                        }
                        newConfig.extra_app_apk_path = mCache;
                    }
                }catch (Exception ignored){}
            }

            Async.runOnUi(() -> prePatchApkInn(context, newConfig));
        });
    }

    /**
     * 每次预处理使用独立缓存目录，避免连续/并行 Patch 共用固定文件名时互相截断。
     * 只顺带清理超过 24 小时的旧目录，不能动仍在被下游 Activity 使用的本次或其它会话目录。
     */
    private static File createRunDir(Context context) {
        File root = new File(context.getCacheDir(), "pre_init_apks");
        if (!root.exists() && !root.mkdirs() && !root.isDirectory()) {
            throw new IllegalStateException("Failed to create pre_init_apks cache");
        }
        long cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L;
        File[] stale = root.listFiles();
        if (stale != null) {
            for (File child : stale) {
                if (child != null && child.isDirectory() && child.lastModified() < cutoff) {
                    FileUtils.delete(child);
                }
            }
        }
        String name = "run_" + System.currentTimeMillis() + "_"
                + UUID.randomUUID().toString().substring(0, 8);
        File runDir = new File(root, name);
        if (!runDir.mkdirs() && !runDir.isDirectory()) {
            throw new IllegalStateException("Failed to create patch run cache: " + runDir);
        }
        return runDir;
    }

    /**
     * 重新 Patch 时恢复上次内置的模块清单，避免独立模式产物丢掉已选模块。
     */
    private static void restoreEmbeddedModules(Context context, PatchConfig config, File runDir){
        if (!config.standalone) return;
        File dir = new File(runDir, "embed_restore");
        if (dir.exists()) {
            FileUtils.delete(dir);
        }
        try (ZipFile zf = new ZipFile(config.sourceApkPath)) {
            ZipEntry manifestEntry = zf.getEntry("fpa/modules.json");
            if (manifestEntry == null) return;
            String text;
            try (InputStream is = zf.getInputStream(manifestEntry)) {
                text = new String(DataUtils.readAllBytes(is));
            }
            JSONArray arr = new JSONArray(text);
            if (!dir.exists() && !dir.mkdirs()) return;
            List<PatchConfig.EmbeddedModule> restored = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.optJSONObject(i);
                if (item == null) continue;
                String pkg = item.optString("packageName", "");
                String entryName = item.optString("entry", "");
                int apiLevel = item.optInt("useApiLevel", 100);
                if (pkg.isEmpty() || !entryName.startsWith("fpa/modules/")) continue;
                ZipEntry moduleEntry = zf.getEntry(entryName);
                if (moduleEntry == null) continue;
                File out = new File(dir, pkg.replaceAll("[^A-Za-z0-9._-]", "_") + ".apk");
                try (InputStream in = zf.getInputStream(moduleEntry);
                     OutputStream os = new FileOutputStream(out)) {
                    DataUtils.copyStream(in, os);
                }
                restored.add(new PatchConfig.EmbeddedModule(pkg, out.getAbsolutePath(), apiLevel));
            }
            if (!restored.isEmpty()) {
                config.embeddedModules.clear();
                config.embeddedModules.addAll(restored);
            }
        } catch (Exception ignored) { }
    }

    /**
     * 处理prePatchApkInn相关逻辑。
     */
    private static void prePatchApkInn(Context mContext, PatchConfig config){
        Intent intent = AppPatchConfigActivity.createIntent(mContext, config);
        if (!(mContext instanceof Activity)) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        mContext.startActivity(intent);
    }
}
