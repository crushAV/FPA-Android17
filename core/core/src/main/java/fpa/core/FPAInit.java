package fpa.core;

import android.annotation.SuppressLint;
import android.app.Instrumentation;
import android.app.LoadedApk;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.Signature;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.ArrayMap;
import android.util.Log;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.lsposed.hidden.HiddenApiBypass;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import dalvik.system.BaseDexClassLoader;
import dalvik.system.InMemoryDexClassLoader;
import fpa.core.module.ModuleLoader;
import fpa.core.module.RemoteModule;
import fpa.core.module.EmbeddedModuleProvider;
import fpa.core.module.RemoteModuleProvider;
import fpa.core.remote.RemoteAccessBridge;
import fpa.core.diagnostics.DiagnosticEvents;
import fpa.core.signbypass.BypassAlias;
import fpa.core.signbypass.SignBypass;
import fpa.core.signbypass.SignatureSnapshot;
import fpa.hook.AppEnv;
import fpa.hook.FPAHelper;
import fpa.hook.FPAHook;
import fpa.utils.AppUtils;
import fpa.utils.DataUtils;

/**
 * FPA 启动入口，负责读取补丁配置、初始化 Hook Core，并在目标进程中完成运行时注入。
 */
public class FPAInit {
    private static final String CONFIG_PATH = "fpa/config.json";
    private static final String ORIGIN_PATH= "fpa/source.apk";
    private static final String O_ORIGIN_PATH= "fpa/o_app.apk";
    private static final String HOOK_CORE_PATH = "fpa/hook_core.dex";
    private static final String TAG = "FPAInit";
    static Object activityThread;
    static LoadedApk loadedApk;
    static ApplicationInfo selfApplicationInfo;
    /** 预启动与完整初始化共用的幂等标记，防止重复加载 hook_core/core.so 或重复装 seccomp。 */
    private static volatile boolean configLoaded;
    private static volatile boolean hookCoreLoaded;
    private static volatile boolean coreLibLoaded;
    private static volatile boolean nativeBypassDone;
    private static volatile boolean preShellStarted;
    /** 重定向开启前预读的补丁包附加 dex；开启后 selfApk 路径只能读到原包。 */
    private static volatile byte[] preShellFpDex;
    private static volatile boolean preShellFpChecked;

    /**
     * 加固壳前最小初始化：只做配置读取、hook_core/core.so 加载与签名绕过，
     * 不碰 Context、Instrumentation、预去优化；补丁包内模块/wrapper dex 在重定向
     * 开启前预读缓存，完整初始化仍在原工厂 instantiateClassLoader 返回后执行。
     */
    public static void startPreShellInit() {
        synchronized (FPAInit.class) {
            if (preShellStarted) {
                return;
            }
            preShellStarted = true;
        }
        int[] failures = {0};
        try {
            DiagnosticEvents.record("init", "pre_shell_start", "running",
                    "pkg=" + AppEnv.packageName + " proc=" + AppEnv.processName);
            boolean configReady = ensureConfig(failures);
            runStage("hardening_shell", FPAInit::recordHardeningShell, failures);
            if (!configReady) {
                DiagnosticEvents.record("init", "pre_shell_complete", "degraded",
                        "reason=config_unavailable");
                return;
            }
            boolean hookReady = ensureHookCore(failures);
            if (hookReady) {
                // 这些条目和解包后的模块都在补丁包内；一旦 native 重定向开启，
                // 再按 selfApk 打开只会读到原包，所以必须提前预读/解包。
                runStage("preload_fp_dex", FPAInit::preloadFpDex, failures);
                runStage("preload_wrapper_dex", ModuleLoader::preloadWrapperDexes, failures);
                runStage("preload_embedded_modules", EmbeddedModuleProvider::preload, failures);
            }
            boolean coreReady = hookReady && ensureCoreLib(failures);
            if (hookReady && coreReady) {
                ensureNativeBypass(failures);
            }
            boolean ready = hookReady && coreReady && nativeBypassDone;
            DiagnosticEvents.record("init", "pre_shell_complete", ready ? "ok" : "degraded",
                    "hookReady=" + hookReady + " coreReady=" + coreReady
                            + " bypassDone=" + nativeBypassDone
                            + " activeEngine=" + SignBypass.lastActiveEngine
                            + " activeType=" + SignBypass.lastActiveType
                            + " code=" + SignBypass.lastDiagnosticCode);
            FPAHook.log0(TAG, "pre-shell bypass ready=" + ready
                    + ", engine=" + SignBypass.lastActiveEngine
                    + ", type=" + SignBypass.lastActiveType
                    + ", code=" + SignBypass.lastDiagnosticCode);
        } catch (Throwable t) {
            DiagnosticEvents.record("init", "pre_shell_complete", "failed",
                    t.getClass().getSimpleName() + ": " + String.valueOf(t.getMessage()));
            FPAHook.log0(TAG, "pre-shell init failed " + Log.getStackTraceString(t));
        }
    }

    /**
     * 串起 FPA 的完整初始化流程，包括配置读取、类加载器调整、Native 能力与模块加载。
     */
    public static void startInit(){
        int[] failures = {0};
        try {
            runStage("profile_cleanup", () -> {
                AppUtils.removeProfileFiles(AppEnv.packageName);
                AppUtils.remoteOATFiles(AppEnv.packageName);
            }, failures);

            boolean configReady = ensureConfig(failures);
            runStage("hardening_shell", FPAInit::recordHardeningShell, failures);
            runStage("crash_recorder", DiagnosticEvents::installCrashRecorder, failures);
            if (configReady) {
                DiagnosticEvents.record("init", "config_ready", "ok",
                        "standalone=" + AppEnv.standalone
                                + " engine=" + AppEnv.sign_bypass_engine
                                + " type=" + AppEnv.sign_bypass_type
                                + " alias=" + BypassAlias.describeType(
                                        AppEnv.sign_bypass_engine, AppEnv.sign_bypass_type)
                                + " snapshot=" + (AppEnv.signatureSnapshot == null
                                        ? "none" : AppEnv.signatureSnapshot.describe()));
                FPAHook.log0(TAG, "config ready, standalone=" + AppEnv.standalone
                        + ", engine=" + AppEnv.sign_bypass_engine
                        + ", type=" + AppEnv.sign_bypass_type);
            } else {
                FPAHook.log0(TAG, "config unavailable, continue with defaults");
            }

            runStage("message_queue_probe", MessageQueueCompat::probeAndRecord, failures);
            boolean hookReady = ensureHookCore(failures);
            if (hookReady) {
                FPAHook.log0(TAG, "hook core ready");
                runStage("pre_deopt", FPAInit::preDeopt, failures);
            } else {
                FPAHook.log0(TAG, "hook core unavailable, skip pre-deopt");
            }

            boolean dynamicMain = AppEnv.dynamicMode
                    && AppEnv.packageName != null
                    && AppEnv.packageName.equals(AppEnv.processName);
            boolean contextReady = false;
            boolean coreReady = false;
            if (dynamicMain) {
                boolean switched = runStage("dynamic_switch", () -> {
                    getApplicationInfo();
                    initClassLoaderInject();
                }, failures);
                contextReady = switched && AppEnv.appContext != null;
                if (contextReady) {
                    coreReady = ensureCoreLib(failures);
                    runStage("inject_fp_dex", FPAInit::injectFileProviderDexFile, failures);
                    if (coreReady) {
                        FPAHook.log0(TAG, "switch app success");
                    }
                }
            } else {
                contextReady = runStage("app_context", FPAInit::createAppContext, failures);
                if (contextReady) {
                    coreReady = ensureCoreLib(failures);
                }
            }

            // 独立模式：补丁包脱离管理器运行，启动期完全不碰 fun.fpa 的 ContentProvider，
            // 避免设备上没装管理器时在这里卡住或抛异常。
            if (contextReady && AppEnv.appContext != null && !AppEnv.standalone) {
                runStage("remote_bridge", () -> RemoteAccessBridge.initialize(AppEnv.appContext), failures);
            }

            if (contextReady && AppEnv.appContext != null) {
                runStage("fake_instrumentation", FPAInit::createFakeInstrumentation, failures);
            } else {
                FPAHook.log0(TAG, "app context unavailable, skip instrumentation replacement");
            }

            if (AppEnv.baseApp != null && AppEnv.appClassLoader != null
                    && AppEnv.baseApp.appComponentFactory != null) {
                runStage("preload_component_factory", () -> AppEnv.appClassLoader.loadClass(
                        AppEnv.baseApp.appComponentFactory), failures);
            }

            runStage("preload_wrapper_dex", ModuleLoader::preloadWrapperDexes, failures);
            // 必须在 loadNativeBypass 之前：重定向开启后 selfApk 路径读到的是原包，
            // 里面的 fpa/modules.json 和模块 apk 都取不到，内置模块会静默变 0 个。
            runStage("preload_embedded_modules", EmbeddedModuleProvider::preload, failures);

            if (contextReady && coreReady) {
                ensureNativeBypass(failures);
                runStage("redirect_verify", FPAInit::verifySelfApkRedirect, failures);
                DiagnosticEvents.record("init", "startup_complete",
                        failures[0] == 0 ? "ok" : "degraded",
                        "failedStages=" + failures[0]
                                + " activeEngine=" + SignBypass.lastActiveEngine
                                + " activeType=" + SignBypass.lastActiveType
                                + " code=" + SignBypass.lastDiagnosticCode);
                runStage("refresh_scope_paths", FPAInit::refreshScopeModulePaths, failures);
            } else {
                DiagnosticEvents.record("init", "startup_complete", "degraded",
                        "failedStages=" + failures[0]
                                + " contextReady=" + contextReady
                                + " coreReady=" + coreReady);
                FPAHook.log0(TAG, "startup degraded: contextReady=" + contextReady
                        + " coreReady=" + coreReady);
            }

            runStage("debug_toast", FPAInit::showDebugBuildToast, failures);
            if (contextReady && AppEnv.appContext != null) {
                runStage("init_modules", FPAInit::initModules, failures);
            } else {
                FPAHook.log0(TAG, "app context unavailable, skip module loading");
            }
        }catch (Throwable e){
            FPAHook.log0(TAG,"create app failed " + Log.getStackTraceString(e));
            DiagnosticEvents.record("init", "fatal", "failed",
                    e.getClass().getSimpleName() + ": " + String.valueOf(e.getMessage()));
        }
    }

    private interface InitStage {
        void run() throws Throwable;
    }

    private static boolean runStage(String name, InitStage stage, int[] failures) {
        try {
            stage.run();
            return true;
        } catch (Throwable t) {
            failures[0]++;
            FPAHook.log0(TAG, "init stage failed: " + name + "\n" + Log.getStackTraceString(t));
            String detail = t.getClass().getSimpleName()
                    + (t.getMessage() == null ? "" : ": " + t.getMessage());
            if (detail.length() > 240) {
                detail = detail.substring(0, 240);
            }
            DiagnosticEvents.record("init", "stage_" + name, "failed", detail);
            return false;
        }
    }

    private static boolean ensureConfig(int[] failures) {
        if (configLoaded) {
            return true;
        }
        boolean ok = runStage("config", FPAInit::performFPAConfig, failures);
        if (ok) {
            configLoaded = true;
        }
        return ok;
    }

    private static boolean ensureHookCore(int[] failures) {
        if (hookCoreLoaded) {
            return true;
        }
        boolean ok = runStage("hook_core", FPAInit::initHookCore, failures);
        if (ok) {
            hookCoreLoaded = true;
        }
        return ok;
    }

    private static boolean ensureCoreLib(int[] failures) {
        if (coreLibLoaded) {
            return true;
        }
        boolean ok = runStage("native_core", FPAInit::loadFPALib, failures);
        if (ok) {
            coreLibLoaded = true;
        }
        return ok;
    }

    private static void ensureNativeBypass(int[] failures) {
        if (nativeBypassDone) {
            return;
        }
        if (runStage("native_bypass", FPAInit::loadNativeBypass, failures)) {
            nativeBypassDone = true;
        }
    }

    /**
     * 记录目标包原本的 appComponentFactory（加固壳入口）以便按样本定位问题。
     * 只做诊断，不根据厂商名改变过签行为。
     */
    private static void recordHardeningShell() {
        try {
            String factory = AppEnv.baseApp == null ? null : AppEnv.baseApp.appComponentFactory;
            if (factory == null || factory.trim().isEmpty()) {
                AppEnv.hardeningVendor = "none";
                DiagnosticEvents.record("init", "hardening_shell", "none", "factory=none");
                return;
            }
            factory = factory.trim();
            String lower = factory.toLowerCase(java.util.Locale.ROOT);
            String vendor;
            if (lower.startsWith("s.h.e.l.l.")) {
                // 爱加密（Ijiami）企业版壳的 AppComponentFactory 特征；过去误归到了 360。
                vendor = "ijiami";
            } else if (lower.startsWith("com.stub.stubapp")
                    || lower.startsWith("com.qihoo.")) {
                vendor = "360";
            } else if (lower.startsWith("com.secneo.")) {
                vendor = "bangcle";
            } else if (lower.startsWith("com.tencent.stubshell")) {
                vendor = "tencent";
            } else if (lower.startsWith("com.shell.")
                    || lower.startsWith("com.ijiami.")
                    || lower.startsWith("com.secshell.")) {
                vendor = "ijiami";
            } else {
                vendor = "unknown";
            }
            AppEnv.hardeningVendor = vendor;
            DiagnosticEvents.record("init", "hardening_shell", "detected",
                    "vendor=" + vendor + " factory=" + factory);
        } catch (Throwable t) {
            FPAHook.log0(TAG, "record hardening shell failed: " + t);
        }
    }

    /**
     * 对关键系统方法预先去优化，降低后续 Hook 与替换流程受到编译优化的干扰。
     */
    private static void preDeopt(){
        for (Method m : Instrumentation.class.getDeclaredMethods()){
            if (m.getName().equals("newApplication")){
                FPAHook.deopt0(m);
                FPAHook.log0(TAG,"deopt " + m);
            }
        }

        try {
            for (Method m : LoadedApk.class.getDeclaredMethods()){
                if (m.getName().contains("makeApplication")){
                    FPAHook.deopt0(m);
                    FPAHook.log0(TAG,"deopt " + m);
                }
            }
        }catch (Exception ignored){}
    }

    /**
     * 构造替代 Instrumentation 并回写到 ActivityThread，确保应用创建流程仍可控。
     */
    @SuppressLint({"SoonBlockedPrivateApi", "DiscouragedPrivateApi"})
    private static void createFakeInstrumentation() throws Throwable {
        Class<?> activityThreadClz = Class.forName("android.app.ActivityThread");
        Object activityThread = HiddenApiBypass.getDeclaredMethod(activityThreadClz,"currentActivityThread").invoke(null);

        Instrumentation instrumentation = new Instrumentation();
        // mThread / mAppContext 声明在 Instrumentation 上，不随子类变化。
        Class<?> instrumentationClz = Instrumentation.class;

        Field mThreadField = findObjectField(instrumentationClz, "mThread");
        if (mThreadField == null) {
            throw new IllegalStateException("Instrumentation.mThread not found");
        }
        mThreadField.setAccessible(true);
        mThreadField.set(instrumentation, activityThread);

        Field mAppContextField = findObjectField(instrumentationClz, "mAppContext");
        if (mAppContextField == null) {
            throw new IllegalStateException("Instrumentation.mAppContext not found");
        }
        mAppContextField.setAccessible(true);
        mAppContextField.set(instrumentation, AppEnv.appContext);

        Field mInstruemntationField = activityThreadClz.getDeclaredField("mInstrumentation");
        mInstruemntationField.setAccessible(true);
        mInstruemntationField.set(activityThread, instrumentation);
    }

    /**
     * 重定向开启前缓存 fpa/fp 附加 dex；之后 selfApk 只能读到原始包，读不到补丁条目。
     */
    private static void preloadFpDex() throws IOException {
        if (preShellFpChecked) {
            return;
        }
        byte[] data = null;
        if (AppEnv.fp) {
            try (ZipFile zf = new ZipFile(AppEnv.selfApk)) {
                ZipEntry ze = zf.getEntry("fpa/fp");
                if (ze != null) {
                    try (InputStream is = zf.getInputStream(ze)) {
                        data = DataUtils.readAllBytes(is);
                    }
                }
            }
        }
        preShellFpDex = data;
        preShellFpChecked = true;
    }

    /**
     * 在启用文件提供器注入时，把附加 dex 动态插入应用 ClassLoader。
     */
    private static void injectFileProviderDexFile() throws Exception {
        if (AppEnv.fp){
            byte[] data;
            if (preShellFpChecked) {
                data = preShellFpDex;
                if (data == null) {
                    FPAHook.log0(TAG, "fpa/fp entry missing in pre-shell cache, skip file provider dex");
                    return;
                }
            } else {
                try (ZipFile zf = new ZipFile(AppEnv.selfApk)) {
                    var ze = zf.getEntry("fpa/fp");
                    if (ze == null) {
                        FPAHook.log0(TAG, "fpa/fp entry missing, skip file provider dex");
                        return;
                    }
                    try (InputStream is = zf.getInputStream(ze)) {
                        data = DataUtils.readAllBytes(is);
                    }
                }
            }

            // Android 17 上 DexFile 已没有内存构造器，只能借 InMemoryDexClassLoader
            // 建一个临时加载器，再把它的 dexElements 接到应用加载器后面。
            ClassLoader fpLoader = new InMemoryDexClassLoader(new ByteBuffer[]{ByteBuffer.wrap(data)}, null, AppEnv.appClassLoader);

            Field f_pathList = findObjectField(BaseDexClassLoader.class, "pathList");
            f_pathList.setAccessible(true);
            Object pathList = f_pathList.get(AppEnv.appClassLoader);

            Class<?> dexPathListClass = Class.forName("dalvik.system.DexPathList");
            Field f_dexElements = findObjectField(dexPathListClass, "dexElements");
            f_dexElements.setAccessible(true);
            Object dexElements = f_dexElements.get(pathList);
            Object fpDexElements = f_dexElements.get(f_pathList.get(fpLoader));

            Object newArr = Array.newInstance(Class.forName("dalvik.system.DexPathList$Element"), Array.getLength(dexElements) + Array.getLength(fpDexElements));
            for (int i=0;i<Array.getLength(dexElements);i++){
                Array.set(newArr, i , Array.get(dexElements, i));
            }
            for (int i=0;i<Array.getLength(fpDexElements);i++){
                Array.set(newArr, Array.getLength(dexElements) + i, Array.get(fpDexElements, i));
            }
            f_dexElements.set(pathList, newArr);
        }
    }


    /**
     * 在动态模式下替换 LoadedApk 与应用上下文使用的 ClassLoader。
     */
    private static void initClassLoaderInject() throws Exception {
        Field mAppBindDataField = findObjectField(Class.forName("android.app.ActivityThread"), "mBoundApplication");
        mAppBindDataField.setAccessible(true);
        Object mAppBindData = mAppBindDataField.get(activityThread);

        selfApplicationInfo.sourceDir = AppEnv.source_apk_path;
        selfApplicationInfo.publicSourceDir = AppEnv.source_apk_path;

        Map<?,?> pkgCache = (Map<?, ?>) getObjectField(activityThread, "mPackages");
        pkgCache.remove(selfApplicationInfo.packageName);

        Object compatInfo = getObjectField(mAppBindData, "compatInfo");
        LoadedApk remoteLoadedApk = (LoadedApk) HiddenApiBypass.invoke(Class.forName("android.app.ActivityThread"),
                activityThread, "getPackageInfoNoCheck", selfApplicationInfo, compatInfo);
        FPAHook.log0(TAG,"load from " + selfApplicationInfo.sourceDir);

        //switch env to remove app
        ArrayMap<?,?> activityMap = (ArrayMap<?,?>) getObjectField(activityThread, "mActivities");

        Field mPackagesField = findObjectField(Class.forName("android.app.ActivityThread$ActivityClientRecord"), "packageInfo");
        mPackagesField.setAccessible(true);
        activityMap.forEach((key, value) -> {
            if (value != null){
                try {
                    mPackagesField.set(value, remoteLoadedApk);
                } catch (IllegalAccessException e) {
                    throw new RuntimeException(e);
                }
            }
        });

        AppEnv.appContext = (Context) HiddenApiBypass.invoke(Class.forName("android.app.ContextImpl"), null, "createAppContext", activityThread, remoteLoadedApk);
        switchField(remoteLoadedApk, loadedApk, "mBaseClassLoader");
        switchField(remoteLoadedApk, loadedApk, "mClassLoader");
        switchField(remoteLoadedApk, loadedApk, "mDefaultClassLoader");

        setFieldValue(mAppBindData, "info", remoteLoadedApk);
        selfApplicationInfo.sourceDir = AppEnv.selfApk;
        selfApplicationInfo.publicSourceDir = AppEnv.selfApk;

        AppEnv.appClassLoader = (ClassLoader) getObjectField(remoteLoadedApk, "mClassLoader");
    }

    /**
     * 基于当前 ActivityThread 和 LoadedApk 创建可用的应用 Context。
     */
    private static void createAppContext() throws Throwable {
        Class<?> activityThreadClz = Class.forName("android.app.ActivityThread");
        Object activityThread = HiddenApiBypass.getDeclaredMethod(activityThreadClz,"currentActivityThread").invoke(null);

        Field mBoundApplicationField = findObjectField(activityThreadClz, "mBoundApplication");
        if (mBoundApplicationField == null || activityThread == null) {
            throw new IllegalStateException("ActivityThread.mBoundApplication not found");
        }
        mBoundApplicationField.setAccessible(true);
        Object mBoundApplication = mBoundApplicationField.get(activityThread);
        if (mBoundApplication == null) {
            throw new IllegalStateException("ActivityThread.mBoundApplication is null");
        }

        Field loadedApkField = findObjectField(mBoundApplication.getClass(), "info");
        if (loadedApkField == null) {
            throw new IllegalStateException("mBoundApplication.info not found");
        }
        loadedApkField.setAccessible(true);
        Object loadedApk = loadedApkField.get(mBoundApplication);

        Class<?> contextImplClz = Class.forName("android.app.ContextImpl");
        Method createAppContext = HiddenApiBypass.getDeclaredMethod(contextImplClz,"createAppContext",activityThreadClz,  LoadedApk.class);
        createAppContext.setAccessible(true);
        AppEnv.appContext = (Context) createAppContext.invoke(null, activityThread, loadedApk);
        if (AppEnv.appContext == null) {
            throw new IllegalStateException("ContextImpl.createAppContext returned null");
        }
    }
    /**
     * 通过反射写入对象字段值。
     */
    private static void setFieldValue(Object obj, String fieldName, Object value) {
        try {
            Field field = findObjectField(obj.getClass(), fieldName);
            if (field == null) {
                throw new IllegalStateException("field not found: " + fieldName);
            }
            field.setAccessible(true);
            field.set(obj, value);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
    /**
     * 把源对象指定字段的值复制到目标对象的同名字段中。
     */
    private static void switchField(Object fromObj, Object toObj, String name){
        try {
            Field field = findObjectField(fromObj.getClass(), name);
            if (field == null) {
                throw new IllegalStateException("field not found: " + name);
            }
            field.setAccessible(true);
            Object value = field.get(fromObj);
            field.set(toObj, value);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
    /**
     * 从 ActivityThread 的绑定信息中提取当前进程的 ApplicationInfo 与 LoadedApk。
     */
    private static void getApplicationInfo() throws Throwable {
        Class<?> activityThreadClz = Class.forName("android.app.ActivityThread");
        activityThread = HiddenApiBypass.getDeclaredMethod(activityThreadClz,"currentActivityThread").invoke(null);
        if (activityThread == null) {
            throw new IllegalStateException("ActivityThread.currentActivityThread returned null");
        }
        Field mmAppBindDataField = findObjectField(activityThreadClz, "mBoundApplication");
        if (mmAppBindDataField == null) {
            throw new IllegalStateException("ActivityThread.mBoundApplication not found");
        }
        mmAppBindDataField.setAccessible(true);
        Object mAppBindData = mmAppBindDataField.get(activityThread);
        if (mAppBindData == null) {
            throw new IllegalStateException("ActivityThread.mBoundApplication is null");
        }

        Field loadedApkField = findObjectField(mAppBindData.getClass(), "info");
        if (loadedApkField == null) {
            throw new IllegalStateException("mBoundApplication.info not found");
        }
        loadedApkField.setAccessible(true);
        loadedApk = (LoadedApk) loadedApkField.get(mAppBindData);

        Field infoField = findObjectField(mAppBindData.getClass(), "appInfo");
        if (infoField == null) {
            throw new IllegalStateException("mBoundApplication.appInfo not found");
        }
        infoField.setAccessible(true);

        selfApplicationInfo = (ApplicationInfo) infoField.get(mAppBindData);
        if (selfApplicationInfo == null) {
            throw new IllegalStateException("mBoundApplication.appInfo is null");
        }
    }
    /**
     * 通过反射读取对象上的指定字段值。
     */
    private static Object getObjectField(Object obj, String fieldName) {
        try {
            Field field = findObjectField(obj.getClass(), fieldName);
            if (field == null) {
                throw new IllegalStateException("field not found: " + fieldName);
            }
            field.setAccessible(true);
            return field.get(obj);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
    /**
     * 在实例字段列表中查找指定名称的字段。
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
     * 提取并加载核心 native 库，同时将相关 ClassLoader 标记为可信。
     */
    private static void loadFPALib() throws Exception {
        FPAHook.log0(TAG, "loading core.so, standalone=" + AppEnv.standalone);
        String path = FPAHelper.extractSo("core.so");
        if (path.isEmpty()) {
            throw new Exception("core.so missing in package");
        }

        try {
            System.load(path);
            FPAHook.log0(TAG, "core.so loaded");
            try {
                java.io.File storageRoot = android.os.Environment.getExternalStorageDirectory();
                if (storageRoot != null && AppEnv.packageName != null) {
                    java.io.File logFile = new java.io.File(storageRoot,
                            "Android/media/" + AppEnv.packageName + "/.logs/_framework/logs.log");
                    NativeCalls.set_log_path(logFile.getAbsolutePath());
                }
            } catch (Throwable ignored) {
            }
        } finally {
            // 无论加载成功还是抛异常都删掉临时 so，避免缓存目录残留
            //noinspection ResultOfMethodCallIgnored
            new File(path).delete();
        }

        FPAHelper.setClassLoaderTrusted(FPAInit.class.getClassLoader());
        FPAHelper.setClassLoaderTrusted(AppEnv.hook_core_cl);
    }

    /**
     * 根据签名绕过模式启用对应的 IO 重定向与签名替换逻辑。
     */
    private static void loadNativeBypass() throws Exception {
        try {
            String vendor = AppEnv.hardeningVendor == null ? "" : AppEnv.hardeningVendor;
            boolean hardened = "ijiami".equals(vendor) || "360".equals(vendor)
                    || "bangcle".equals(vendor) || "tencent".equals(vendor);
            NativeCalls.set_shell_guard(hardened);
        } catch (Throwable t) {
            FPAHook.log0(TAG, "set shell guard failed: " + t);
        }
        SignBypass.enable();
    }

    /**
     * 自检：验证 native 重定向对「读自身 APK」是否生效。
     *
     * 用 FileInputStream 打开 selfApk（补丁包路径），若重定向正常，实际读到的是原包。
     * 两者大小不同，比较读到的长度即可判断，不影响业务逻辑。
     */
    private static void verifySelfApkRedirect() {
        try {
            if (AppEnv.source_apk_path == null) {
                // 当前档位不需要原包副本，也就没有重定向可验证。
                FPAHook.log0(TAG, "redirect check skipped: no origin apk");
                return;
            }
            File origin = new File(AppEnv.source_apk_path);
            if (AppEnv.selfApk == null || !origin.exists()) {
                FPAHook.log0(TAG, "redirect check skipped: file missing");
                return;
            }
            long patchSize = new File(AppEnv.selfApk).length();
            long readSize;
            try (java.io.FileInputStream in = new java.io.FileInputStream(AppEnv.selfApk)) {
                readSize = in.getChannel().size();
            }
            FPAHook.log0(TAG, "redirect check patchSize=" + patchSize
                    + " readViaPatchPath=" + readSize
                    + " originSize=" + origin.length());
        } catch (Throwable t) {
            FPAHook.log0(TAG, "redirect check failed: " + t);
        }
    }
    /**
     * 读取补丁包中的配置与原始 APK 文件，并填充运行时环境参数。
     */
    private static void performFPAConfig() throws IOException {
        File cacheRoot = new File(AppEnv.baseApp.dataDir + "/cache/" + Settings.Secure.ANDROID_ID);
        if (!cacheRoot.isDirectory() && !cacheRoot.mkdirs() && !cacheRoot.isDirectory()) {
            FPAHook.log0(TAG, "can't create cache dir: " + cacheRoot);
        }
        try (ZipFile zf = new ZipFile(AppEnv.selfApk)) {
            ZipEntry configEntry = zf.getEntry(CONFIG_PATH);
            if (configEntry == null) {
                FPAHook.log0(TAG, "config entry missing: " + CONFIG_PATH);
            } else {
                try (InputStream configReader = zf.getInputStream(configEntry)) {
                    String data = new String(DataUtils.readAllBytes(configReader), java.nio.charset.StandardCharsets.UTF_8);
                    JSONObject json = new JSONObject(data);
                    String componentFactory = json.optString("app_component_name", "");
                    AppEnv.baseApp.appComponentFactory = componentFactory == null || componentFactory.trim().isEmpty()
                            ? null : componentFactory.trim();
                    int requestedEngine = SignBypass.normalizeEngine(json.optInt("bypass_sign_engine"));
                    int requestedType = json.optInt("bypass_sign_type");
                    String requestedAlias = json.optString("bypass_sign_alias", "");
                    int aliasType = BypassAlias.resolveType(requestedEngine, requestedAlias);
                    if (aliasType >= 0) {
                        requestedType = aliasType;
                    } else if (!requestedAlias.isEmpty()) {
                        DiagnosticEvents.record("bypass", "alias_unknown", "degraded",
                                "engine=" + requestedEngine + " alias=" + requestedAlias
                                        + " fallbackType=" + requestedType);
                    }
                    if (!BypassAlias.isLegalCombination(requestedEngine, requestedType)) {
                        int coerced = SignBypass.coerceType(requestedEngine, requestedType);
                        DiagnosticEvents.record("bypass", "combination_invalid", "degraded",
                                "engine=" + requestedEngine + " type=" + requestedType
                                        + " coerced=" + coerced);
                        requestedType = coerced;
                    }
                    AppEnv.sign_bypass_engine = requestedEngine;
                    AppEnv.sign_bypass_type = SignBypass.coerceType(requestedEngine, requestedType);
                    AppEnv.core_ver = json.optInt("ver");
                    AppEnv.dynamicMode = json.optBoolean("dynamic_mode");
                    AppEnv.read_version_code = json.optLong("real_version_code", -1);
                    AppEnv.fp = json.optBoolean("fp");
                    AppEnv.sign_bypass_enhance = json.optBoolean("bypass_sign_enhance", false);
                    String enhanceMode = json.optString("bypass_sign_enhance_mode", "").trim()
                            .toLowerCase(java.util.Locale.ROOT);
                    if (enhanceMode.isEmpty()) {
                        enhanceMode = json.has("bypass_sign_enhance")
                                ? (AppEnv.sign_bypass_enhance ? "on" : "off")
                                : "auto";
                    } else if (!"auto".equals(enhanceMode) && !"on".equals(enhanceMode)
                            && !"off".equals(enhanceMode)) {
                        DiagnosticEvents.record("bypass", "enhance_mode_invalid", "degraded",
                                "mode=" + enhanceMode + " fallback=auto");
                        enhanceMode = "auto";
                    }
                    AppEnv.sign_bypass_enhance_mode = enhanceMode;
                    AppEnv.standalone = json.optBoolean("standalone", false);
                    AppEnv.buildNonce = json.optString("build_nonce", "");

                    if (AppEnv.sign_bypass_type > 0) {
                        String sign = json.optString("sign", "");
                        if (!sign.isEmpty()) {
                            JSONArray signs = new JSONArray(sign);
                            AppEnv.signatures = new Signature[signs.length()];
                            for (int i = 0; i < signs.length(); i++) {
                                AppEnv.signatures[i] = new Signature(DataUtils.hexToByteArray(signs.getString(i)));
                            }
                            AppEnv.signatureSnapshot = SignatureSnapshot.capture(AppEnv.signatures);
                        }
                    }
                } catch (Exception e) {
                    FPAHook.log0(TAG, "can't read config file: " + CONFIG_PATH + "\n" + Log.getStackTraceString(e));
                }
            }

            if (AppEnv.needsOriginApk()) {
                File originFile = extractEmbeddedApk(zf, ORIGIN_PATH, cacheRoot);
                if (originFile != null) {
                    AppEnv.source_apk_path = originFile.getAbsolutePath();
                } else {
                    FPAHook.log0(TAG, "origin apk missing in package: " + ORIGIN_PATH);
                }
            }

            File oApkFile = extractEmbeddedApk(zf, O_ORIGIN_PATH, cacheRoot);
            if (oApkFile != null) {
                AppEnv.o_apk_path = oApkFile.getAbsolutePath();
            }
        }
    }

    /**
     * 把补丁包内嵌的 APK 解包到缓存目录。
     *
     * 多进程应用的每个进程都会执行初始化，若同时往同一个目标文件写会互相截断。
     * 这里每个进程先写自己的临时文件，完整写完后再原子改名；已有同长度的完整文件直接复用。
     */
    private static File extractEmbeddedApk(ZipFile zf, String entryPath, File cacheRoot) {
        ZipEntry entry = zf.getEntry(entryPath);
        if (entry == null) {
            return null;
        }
        File target = new File(cacheRoot, entry.getCrc() + ".apk");
        long expected = entry.getSize();
        if (target.isFile() && (expected < 0 || target.length() == expected)) {
            target.setWritable(false);
            return target;
        }
        if (!cacheRoot.isDirectory() && !cacheRoot.mkdirs() && !cacheRoot.isDirectory()) {
            FPAHook.log0(TAG, "can't create cache dir for " + entryPath);
            return null;
        }
        File tmp = new File(cacheRoot, entryPath.hashCode() + "-" + android.os.Process.myPid() + ".tmp");
        try (InputStream is = zf.getInputStream(entry);
             FileOutputStream fos = new FileOutputStream(tmp)) {
            DataUtils.copyStream(is, fos);
        } catch (Exception e) {
            tmp.delete();
            FPAHook.log0(TAG, "extract " + entryPath + " failed: " + e);
            return null;
        }
        if (expected >= 0 && tmp.length() != expected) {
            tmp.delete();
            FPAHook.log0(TAG, "extract " + entryPath + " incomplete: " + tmp.length() + "/" + expected);
            return null;
        }
        if (target.isFile() && target.length() == tmp.length()) {
            tmp.delete();
        } else if (!tmp.renameTo(target)) {
            if (!(target.delete() && tmp.renameTo(target))) {
                tmp.delete();
                FPAHook.log0(TAG, "rename extracted " + entryPath + " failed");
                return null;
            }
        }
        target.setWritable(false);
        return target;
    }

    /**
     * 加载 Hook Core dex，并调用入口完成底层 Hook 能力初始化。
     */
    private static void initHookCore() throws Exception {
        byte[] data;
        try (ZipFile zf = new ZipFile(AppEnv.selfApk)) {
            ZipEntry ze = zf.getEntry(HOOK_CORE_PATH);
            if (ze == null) {
                throw new IOException("package missing " + HOOK_CORE_PATH);
            }
            try (InputStream is = zf.getInputStream(ze)) {
                data = DataUtils.readAllBytes(is);
            }
        }
        AppEnv.hook_core_cl = SimpleClassLoader.loadDex(new ByteBuffer[]{ByteBuffer.wrap(data)}, FPAInit.class.getClassLoader());
        Method m = AppEnv.hook_core_cl.loadClass("fpa.core.entry.CoreEntry").getMethod("InitHookCore");
        m.invoke(null);
    }

    /**
     * 刷新模块作用域缓存文件，确保后续模块加载使用最新路径。
     */
    private static void refreshScopeModulePaths() {
        if (AppEnv.appContext == null || AppEnv.standalone) {
            // 独立模式只认包内模块，外部作用域文件既读不到也不该读
            return;
        }
        try {
            new RemoteModuleProvider(AppEnv.appContext).refreshScopeModulePaths();
        } catch (Throwable throwable) {
            FPAHook.log0(TAG, "refresh scope module paths failed " + Log.getStackTraceString(throwable));
        }
    }

    /**
     * 调试签名构建时，在目标应用启动后提示仅供测试使用。
     */
    private static void showDebugBuildToast() {
        if (!BuildConfig.FPA_DEBUG_SIGNING || AppEnv.appContext == null || !AppEnv.isInMainProc()) {
            return;
        }
        new Handler(Looper.getMainLooper()).postDelayed(() ->
                Toast.makeText(AppEnv.appContext, "此App由调试版FPA生成,仅供测试使用", Toast.LENGTH_LONG).show(), 1200L);
    }

    /**
     * 读取并加载当前应用可用的远程模块，必要时提示模块路径已失效。
     */
    @SuppressLint("BlockedPrivateApi")
    private static void initModules() throws Exception {
        List<RemoteModule> embedded = new EmbeddedModuleProvider(AppEnv.appContext).getModules();
        if (AppEnv.standalone) {
            // 独立模式：只认补丁包里带的模块，读不到就当作无模块启动。
            AppEnv.modules = embedded;
        } else {
            // 管理器模式：管理器里勾的模块优先，一个都没有才回落到包内自带的。
            List<RemoteModule> managed = new RemoteModuleProvider(AppEnv.appContext).getModules();
            AppEnv.modules = managed.isEmpty() ? embedded : managed;
        }
        boolean missing = false;
        for (RemoteModule remoteModule : AppEnv.modules) {
            if (!new File(remoteModule.apkPath).exists()) {
                missing = true;
                continue;
            }
            try {
                ModuleLoader.loadModule(remoteModule);
            } catch (Throwable throwable) {
                // 单个模块加载失败不能连坐：它坏了别的模块还要用，应用也得能起来。
                FPAHook.log0(TAG, "load module failed: " + remoteModule.packageName + "\n"
                        + Log.getStackTraceString(throwable));
            }
        }
        if (missing) {
            final boolean standalone = AppEnv.standalone;
            new Handler(Looper.getMainLooper()).post(() -> {
                if (AppEnv.appContext == null) {
                    return;
                }
                Toast.makeText(AppEnv.appContext, standalone
                                ? "内置模块文件缺失，请重新 Patch"
                                : "部分模块apk路径已变更,请保持FPA后台以更新模块apk路径",
                        Toast.LENGTH_LONG).show();
            });
        }

        FPAHook.log0(TAG,"init modules done," + AppEnv.modules);
    }
}
