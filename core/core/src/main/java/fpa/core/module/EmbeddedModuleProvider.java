package fpa.core.module;

import android.text.TextUtils;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import fpa.hook.AppEnv;
import fpa.hook.FPAHook;
import fpa.utils.DataUtils;

/**
 * 内置模块提供者：模块 APK 随补丁包一起分发，运行时不再依赖 FPA 管理器。
 *
 * <p>补丁时把模块写进 {@code fpa/modules/<包名>.apk}，并在 {@code fpa/modules.json}
 * 记录元数据。dex 不能直接从 zip 条目里加载，所以运行时先解包到
 * {@code files/fpa_modules/}，再把解包后的路径交给 {@link ModuleLoader}。
 */
public class EmbeddedModuleProvider implements IModuleProvider {
    private static final String TAG = "EmbeddedModuleProvider";
    /** 补丁包内的模块清单。 */
    public static final String MANIFEST_ENTRY = "fpa/modules.json";
    private static final String MODULE_DIR = "fpa_modules";

    private final android.content.Context context;

    /**
     * 初始化EmbeddedModuleProvider实例。
     */
    public EmbeddedModuleProvider(android.content.Context context) {
        this.context = context;
    }

    /**
     * 补丁包内是否带了模块清单。
     */
    public static boolean hasManifest() {
        if (TextUtils.isEmpty(AppEnv.selfApk)) {
            return false;
        }
        try (ZipFile zipFile = new ZipFile(AppEnv.selfApk)) {
            return zipFile.getEntry(MANIFEST_ENTRY) != null;
        } catch (Throwable throwable) {
            return false;
        }
    }

    @Override
    public List<RemoteModule> getModules() {
        List<RemoteModule> modules = new ArrayList<>();
        android.content.Context ctx = context != null ? context : AppEnv.appContext;
        if (TextUtils.isEmpty(AppEnv.selfApk) || ctx == null) {
            return modules;
        }
        try (ZipFile zipFile = new ZipFile(AppEnv.selfApk)) {
            ZipEntry manifest = zipFile.getEntry(MANIFEST_ENTRY);
            if (manifest == null) {
                return modules;
            }
            String json;
            try (InputStream inputStream = zipFile.getInputStream(manifest)) {
                json = new String(DataUtils.readAllBytes(inputStream));
            }
            JSONArray array = new JSONArray(json);
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.optJSONObject(i);
                if (obj == null) {
                    continue;
                }
                String packageName = obj.optString("packageName");
                String entry = obj.optString("entry");
                if (TextUtils.isEmpty(packageName) || TextUtils.isEmpty(entry)) {
                    continue;
                }
                File apk = extractModule(zipFile, entry, packageName);
                if (apk == null) {
                    continue;
                }
                RemoteModule remoteModule = new RemoteModule();
                remoteModule.packageName = packageName;
                remoteModule.apkPath = apk.getAbsolutePath();
                remoteModule.useApiLevel = obj.optInt("useApiLevel");
                modules.add(remoteModule);
            }
        } catch (Throwable throwable) {
            FPAHook.log0(TAG, "读取内置模块失败\n" + Log.getStackTraceString(throwable));
        }
        return modules;
    }

    /**
     * 把模块解包到应用私有目录；大小没变就复用上次解出来的文件。
     */
    private File extractModule(ZipFile zipFile, String entryName, String packageName) {
        try {
            ZipEntry entry = zipFile.getEntry(entryName);
            if (entry == null) {
                FPAHook.log0(TAG, "补丁包缺少模块条目 " + entryName);
                return null;
            }
            android.content.Context ctx = context != null ? context : AppEnv.appContext;
            if (ctx == null) {
                return null;
            }
            File dir = new File(ctx.getFilesDir(), MODULE_DIR);
            if (!dir.exists() && !dir.mkdirs()) {
                FPAHook.log0(TAG, "无法创建内置模块目录 " + dir);
                return null;
            }
            File target = new File(dir, packageName + ".apk");
            if (target.isFile() && entry.getSize() >= 0 && target.length() == entry.getSize()) {
                return target;
            }
            File tmp = new File(dir, packageName + ".apk.tmp");
            try (InputStream inputStream = zipFile.getInputStream(entry);
                 FileOutputStream outputStream = new FileOutputStream(tmp)) {
                DataUtils.copyStream(inputStream, outputStream);
            }
            if (target.exists() && !target.delete()) {
                FPAHook.log0(TAG, "无法覆盖旧的内置模块 " + target);
            }
            if (!tmp.renameTo(target)) {
                FPAHook.log0(TAG, "无法重命名内置模块 " + tmp);
                return null;
            }
            return target;
        } catch (Throwable throwable) {
            FPAHook.log0(TAG, "解包内置模块失败 " + entryName + "\n" + Log.getStackTraceString(throwable));
            return null;
        }
    }
}