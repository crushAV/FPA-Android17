package fpa;

import android.content.pm.ApplicationInfo;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import dalvik.system.InMemoryDexClassLoader;

/**
 * AppStubLoader 加载器，负责资源或模块装载逻辑。
 */
public class AppStubLoader {
    private static ApplicationInfo appInfo;
    /** 补丁包内 config.json 记录的目标应用原工厂类名。 */
    private static volatile String originalComponentFactory;
    /**
     * 初始化只做一次。
     *
     * AppEntry 可能被不同 ClassLoader 各加载一次，静态块会重复触发 load()。
     * 重复执行会再次装 seccomp 过滤器，导致系统调用被拦两次、应用卡死。
     */
    private static volatile boolean loaded;
    /** 失败重试次数上限：早期时机不对导致的偶发失败允许再试一次，但不能无限重来。 */
    private static int attempts;

    /**
     * 处理load相关逻辑。
     */
    public static synchronized void load() {
        if (loaded) {
            return;
        }
        if (attempts >= 2) {
            return;
        }
        attempts++;
        try {
            getSelfApplicationInfo();

            // 启动最早期只保留必要工作：原版这里只有一个 ZipFile 打开动作。
            // config.json 一次读全，避免在 LoadedApk.getClassLoader 期间反复做文件 IO。
            org.json.JSONObject config = readConfig();
            if (config != null) {
                String factory = config.optString("app_component_name", "");
                originalComponentFactory = factory.isEmpty() || "fpa.AppEntry".equals(factory)
                        ? null : factory;
            }

            Log.d("FPA", "Load from " + appInfo.sourceDir);
            byte[] dex;
            try (ZipFile zf = new ZipFile(appInfo.sourceDir)) {
                ZipEntry ze = zf.getEntry("fpa/core.dex");
                if (ze == null) {
                    // 不是 FPA 补丁包（或被二次打包抹掉了），直接走原版逻辑
                    loaded = true;
                    bootstrapLog("AppStubLoader", "no fpa/core.dex, run as stock");
                    return;
                }
                try (InputStream is = zf.getInputStream(ze)) {
                    dex = readAllBytes(is);
                }
            }

            ClassLoader core_loader = loadDexInMemory(dex);
            Method core_init = core_loader.loadClass("fpa.core.CoreEntry").getMethod("loadAppInPack", ClassLoader.class, ApplicationInfo.class);
            core_init.invoke(null, AppEntry.class.getClassLoader(), appInfo);

            loaded = true;
            bootstrapLog("AppStubLoader", "bootstrap done, factory=" + originalComponentFactory);
        }catch (Throwable t){
            // 独立模式下设备上可能根本没有管理器、或某个 hook 步骤与机型不兼容。
            // 这里再抛 ExceptionInInitializerError 会让 Application 创建直接失败，
            // 表现就是点开黑屏进不去；改成只记日志降级启动：补丁不生效，但应用能用。
            Log.e("FPA", "FPA初始化失败，降级启动", t);
            bootstrapLog("AppStubLoader", "bootstrap failed, degrade to stock: " + Log.getStackTraceString(t));
        }
    }

    /**
     * 读一次配置；失败返回 null，不影响启动。
     */
    private static org.json.JSONObject readConfig() {
        try (ZipFile zf = new ZipFile(appInfo.sourceDir)) {
            ZipEntry ze = zf.getEntry("fpa/config.json");
            if (ze == null) {
                return null;
            }
            try (InputStream is = zf.getInputStream(ze)) {
                return new org.json.JSONObject(new String(readAllBytes(is), java.nio.charset.StandardCharsets.UTF_8));
            }
        } catch (Throwable t) {
            Log.w("FPA", "read config.json failed: " + t);
            return null;
        }
    }

    /**
     * 引导阶段的日志：此时 AppEnv 还没建立，FPAHook.log0 不可用，
     * 这里直接按目标包名写到 FPA 日志查看器约定的目录：
     *   /sdcard/Android/media/<pkg>/.logs/_framework/logs.log
     * 失败无副作用。
     */
    public static void bootstrapLog(String tag, String message) {
        Log.i("FPA", "FPA LOG: " + tag + " -> " + message);
        try {
            if (appInfo == null) {
                return;
            }
            java.io.File root = android.os.Environment.getExternalStorageDirectory();
            if (root == null) {
                return;
            }
            java.io.File dir = new java.io.File(root,
                    "Android/media/" + appInfo.packageName + "/.logs/_framework");
            if (!dir.exists() && !dir.mkdirs()) {
                return;
            }
            String line = "[" + new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS", java.util.Locale.US)
                    .format(new java.util.Date()) + "] " + tag + " -> " + message + "\n";
            try (java.io.FileOutputStream fos = new java.io.FileOutputStream(
                    new java.io.File(dir, "logs.log"), true)) {
                fos.write(line.getBytes("UTF-8"));
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 目标应用原本声明的 appComponentFactory 类名；读不到时返回 null。
     */
    public static String getOriginalComponentFactory() {
        return originalComponentFactory;
    }

    /**
     * 查找ObjectField相关内容。
     */
    private static Field findObjectField(Class<?> clz, String name){
        List<Field> fields = HiddenApiBypass.getInstanceFields(clz);
        for (Field field : fields) {
            if (field.getName().equals(name)) {
                return field;
            }
        }
        return null;
    }
    /**
     * 获取SelfApplicationInfo相关信息。
     */
    private static void getSelfApplicationInfo() {
        try {
            Class<?> activityThreadClz = Class.forName("android.app.ActivityThread");
            Object activityThread = HiddenApiBypass.getDeclaredMethod(activityThreadClz,"currentActivityThread").invoke(null);

            Field mBoundApplicationField = findObjectField(activityThreadClz, "mBoundApplication");
            mBoundApplicationField.setAccessible(true);
            Object mBoundApplication = mBoundApplicationField.get(activityThread);

            Field infoField = findObjectField(mBoundApplication.getClass(), "appInfo");
            infoField.setAccessible(true);
            appInfo = (ApplicationInfo) infoField.get(mBoundApplication);

        }catch (Exception e){
            throw new ExceptionInInitializerError("FPA初始化失败!!!\n" + e);
        }

    }
    /**
     * 加载DexInMemory相关内容。
     */
    private static ClassLoader loadDexInMemory(byte[] dex){
        ByteBuffer[] dexes = new ByteBuffer[]{ByteBuffer.wrap(dex)};
        return new InMemoryDexClassLoader(dexes, null, ClassLoader.getSystemClassLoader());
    }
    /**
     * 读取AllBytes相关内容。
     */
    private static byte[] readAllBytes(InputStream inp) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int read;
        while ((read = inp.read(buffer)) != -1) out.write(buffer, 0, read);
        return out.toByteArray();
    }
}
