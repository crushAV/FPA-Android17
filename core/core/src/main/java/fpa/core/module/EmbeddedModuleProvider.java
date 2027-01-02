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
     * 补丁包的 IO 重定向一旦开启，再按 selfApk 路径打开读到的是原始包，
     * 里面没有 fpa/modules.json，模块就会静默变成 0 个。
     * 所以必须在重定向开启之前把模块解包出来并缓存，运行期只认缓存。
     */
    private static volatile List<RemoteModule> preloaded;
    private static volatile boolean preloadDone;

    /**
     * 初始化EmbeddedModuleProvider实例。
     */
    public EmbeddedModuleProvider(android.content.Context context) {
        this.context = context;
    }

    /**
     * 在签名绕过的 IO 重定向开启前预解包内置模块。
     */
    public static synchronized void preload() {
        if (preloadDone) {
            return;
        }
        try {
            List<RemoteModule> modules = new EmbeddedModuleProvider(AppEnv.appContext).readModules();
            preloaded = modules;
            // 只有解包成功后才标记完成；失败时保留重试机会，避免半成品缓存导致后续模块全部缺失。
            preloadDone = true;
            FPAHook.log0(TAG, "preload embedded modules: " + modules.size());
        } catch (Throwable throwable) {
            FPAHook.log0(TAG, "preload embedded modules failed\n" + Log.getStackTraceString(throwable));
        }
    }

    /**
     * 预加载结果；没预加载过时返回 null，交给调用方现场读。
     */
    public static List<RemoteModule> getPreloaded() {
        return preloaded;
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
        List<RemoteModule> cached = preloaded;
        if (cached != null) {
            return new ArrayList<>(cached);
        }
        return readModules();
    }

    /**
     * 现场从补丁包里读模块清单并解包；重定向开启后调用会读不到 manifest。
     */
    private List<RemoteModule> readModules() {
        List<RemoteModule> modules = new ArrayList<>();
        if (TextUtils.isEmpty(AppEnv.selfApk)) {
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

    /** 记录已解包文件的 CRC，避免每次都算一遍整个 APK；多进程/多线程下需并发安全。 */
    private static final java.util.Map<String, Long> CRC_CACHE = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 内置模块解包目录：优先用 Context，早期没有 Context 时直接走 baseApp.dataDir。
     */
    private static File resolveModuleDir(android.content.Context ctx) {
        File filesDir = null;
        if (ctx != null) {
            filesDir = ctx.getFilesDir();
        } else if (AppEnv.baseApp != null && !TextUtils.isEmpty(AppEnv.baseApp.dataDir)) {
            filesDir = new File(AppEnv.baseApp.dataDir, "files");
        }
        return filesDir == null ? null : new File(filesDir, MODULE_DIR);
    }

    private static long cachedCrc(File file) {
        String key = file.getAbsolutePath() + "@" + file.length() + "@" + file.lastModified();
        Long cached = CRC_CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        long crc = -1;
        java.util.zip.CRC32 crc32 = new java.util.zip.CRC32();
        byte[] buffer = new byte[8192];
        try (InputStream inputStream = new java.io.FileInputStream(file)) {
            int read;
            while ((read = inputStream.read(buffer)) != -1) {
                crc32.update(buffer, 0, read);
            }
            crc = crc32.getValue();
            if (CRC_CACHE.size() > 128) {
                CRC_CACHE.clear();
            }
            CRC_CACHE.put(key, crc);
        } catch (Throwable throwable) {
            return -1;
        }
        return crc;
    }

    /**
     * 把解包出来的模块置为只读。
     *
     * <p>Android 14 起 {@code DexFile} 拒绝加载当前 uid 可写的 dex，
     * 报 {@code Writable dex file '...' is not allowed}。取出 dexPath 之前必须先去掉写位。
     */
    private static boolean makeReadOnly(File file) {
        try {
            android.system.Os.chmod(file.getAbsolutePath(), 0444);
            if (file.canWrite()) {
                FPAHook.log0(TAG, "模块仍可写，拒绝加载: " + file);
                return false;
            }
            return true;
        } catch (Throwable throwable) {
            FPAHook.log0(TAG, "无法设置模块只读 " + file + "\n" + Log.getStackTraceString(throwable));
            return false;
        }
    }

    /**
     * 把模块解包到应用私有目录；大小和 CRC 都没变就复用上次解出来的文件。
     */
    private File extractModule(ZipFile zipFile, String entryName, String packageName) {
        try {
            ZipEntry entry = zipFile.getEntry(entryName);
            if (entry == null) {
                FPAHook.log0(TAG, "补丁包缺少模块条目 " + entryName);
                return null;
            }
            android.content.Context ctx = context != null ? context : AppEnv.appContext;
            File dir = resolveModuleDir(ctx);
            if (dir == null) {
                return null;
            }
            if (!dir.exists() && !dir.mkdirs()) {
                FPAHook.log0(TAG, "无法创建内置模块目录 " + dir);
                return null;
            }
            File target = new File(dir, packageName + ".apk");
            // 只看大小会复用同名旧模块（模块换版本但体积恰好相同），大小 + CRC 一起校验。
            if (target.isFile() && entry.getSize() >= 0 && target.length() == entry.getSize()
                    && cachedCrc(target) == entry.getCrc()) {
                return makeReadOnly(target) ? target : null;
            }
            // 每个进程写自己的临时文件：多进程应用同时初始化时共写 .apk.tmp 会互相截断，
            // 解出来的模块 APK 损坏后 PathClassLoader 加载直接失败。
            File tmp = new File(dir, packageName + "." + android.os.Process.myPid() + ".apk.tmp");
            try (InputStream inputStream = zipFile.getInputStream(entry);
                 FileOutputStream outputStream = new FileOutputStream(tmp)) {
                DataUtils.copyStream(inputStream, outputStream);
            } catch (Throwable copyError) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                throw copyError;
            }
            if (entry.getSize() >= 0 && tmp.length() != entry.getSize()) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                FPAHook.log0(TAG, "内置模块解包不完整 " + entryName + ": "
                        + tmp.length() + "/" + entry.getSize());
                return null;
            }
            // 先跑 chmod，再原子替换。POSIX rename 会替换已存在的只读目标，
            // 不先 delete，避免多进程同时初始化时目标文件短暂消失。
            if (!makeReadOnly(tmp)) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                return null;
            }
            if (!tmp.renameTo(target)) {
                // 某些实现不支持 rename 覆盖已存在文件，回退到先删后改名
                if (!(target.delete() && tmp.renameTo(target))) {
                    //noinspection ResultOfMethodCallIgnored
                    tmp.delete();
                    FPAHook.log0(TAG, "无法重命名内置模块 " + tmp);
                    return null;
                }
            }
            return makeReadOnly(target) ? target : null;
        } catch (Throwable throwable) {
            FPAHook.log0(TAG, "解包内置模块失败 " + entryName + "\n" + Log.getStackTraceString(throwable));
            return null;
        }
    }
}