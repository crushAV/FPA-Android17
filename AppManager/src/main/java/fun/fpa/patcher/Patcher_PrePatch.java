package fun.fpa.patcher;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import fun.fpa.R;
import fun.fpa.utils.DataUtils;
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

            if (PMUtils.isapks(input_base_apk)){
                String pkg_dec_cache_path = context.getCacheDir() + "/pre_init_apks/";
                File preInitDir = new File(pkg_dec_cache_path);
                if (!preInitDir.exists() && !preInitDir.mkdirs()) {
                    throw new IllegalStateException("Failed to create pre_init_apks cache");
                }
                newConfig.splitApkPaths = new ArrayList<>();
                ZipFile zf = new ZipFile(input_base_apk);
                var zes = zf.entries();
                while (zes.hasMoreElements()){
                    ZipEntry ze = zes.nextElement();
                    String name = ze.getName();
                    String targetPath = pkg_dec_cache_path + name;
                    InputStream zIns = zf.getInputStream(ze);
                    FileOutputStream fOus = new FileOutputStream(targetPath);
                    DataUtils.copyStream(zIns, fOus);
                    zIns.close();
                    fOus.close();
                    if ("base.apk".equals(name)){
                        newConfig.sourceApkPath = targetPath;
                    }else {
                        newConfig.splitApkPaths.add(targetPath);
                    }
                }
            }
            if (is_read_from_source){
                try {
                    ZipFile zf = new ZipFile(newConfig.sourceApkPath);
                    ZipEntry ze = zf.getEntry("fpa/config.json");
                    if (ze != null) {
                        InputStream is = zf.getInputStream(ze);
                        String s = new String(DataUtils.readAllBytes(is));
                        is.close();
                        zf.close();
                        JSONObject json = new JSONObject(s);
                        newConfig.hook_core = PatchConfig.normalizeHookCore(json.optInt("hook_core"));
                        newConfig.bypass_sign_engine = PatchConfig.normalizeBypassEngine(
                                json.optInt("bypass_sign_engine"));
                        newConfig.bypass_sign_type = PatchConfig.normalizeBypassSignType(
                                newConfig.bypass_sign_engine, json.optInt("bypass_sign_type"));
                        newConfig.inject_file_provider = json.optBoolean("fp");
                        newConfig.useDynamicLoader = json.optBoolean("dynamic_mode");
                        newConfig.standalone = json.optBoolean("standalone");
                    }

                    zf.close();
                }catch (Exception ignored){ }

                try {
                    ZipFile zf = new ZipFile(newConfig.sourceApkPath);
                    ZipEntry ze = zf.getEntry("fpa/o_app.apk");
                    if (ze != null) {
                        InputStream is = zf.getInputStream(ze);
                        String mCache = context.getCacheDir().getAbsolutePath() + "/o_app_temp.apk";
                        OutputStream os = new FileOutputStream(mCache);
                        DataUtils.copyStream(is, os);
                        is.close();
                        os.close();
                        zf.close();
                        newConfig.extra_app_apk_path = mCache;
                    }
                }catch (Exception ignored){}
            }

            Async.runOnUi(() -> prePatchApkInn(context, newConfig));
        });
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
