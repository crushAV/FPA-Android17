package fpa.core.signbypass;

import android.content.pm.ApplicationInfo;
import android.os.Parcel;
import android.text.TextUtils;

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;

import fpa.core.reflect.XClass;
import fpa.hook.AppEnv;
import fpa.hook.FPAHook;

/**
 * XPatch / NPatch 档位对齐上游时共用的 ApplicationInfo、工厂与路径外观钩子。
 *
 * XPatch 上游通过 AppInfoHooks 隐藏补丁工厂；NPatch 上游在 High 档恢复
 * AppComponentFactory，同时让 ApplicationInfo 与 getPackageCodePath 继续返回
 * 修补后的 base.apk（真正读内容由 Java IO / native 重定向回原包）。
 */
final class AppInfoCompatHooks {
    private static final AtomicBoolean FACTORY_HOOKS = new AtomicBoolean();
    private static final AtomicBoolean PATH_HOOKS = new AtomicBoolean();
    private static final AtomicBoolean INFO_HOOKS = new AtomicBoolean();
    private static final AtomicBoolean FILE_HOOKS = new AtomicBoolean();

    private AppInfoCompatHooks() {
    }

    static String visiblePath() {
        return AppEnv.selfApk;
    }

    static String redirectPath() {
        if (!TextUtils.isEmpty(AppEnv.o_apk_path)) {
            return AppEnv.o_apk_path;
        }
        return AppEnv.source_apk_path;
    }

    /** 把原包路径（含 " (deleted)" 与 "!/" 子路径）映射回补丁包可见路径。 */
    static String toVisiblePath(String path) {
        String visible = visiblePath();
        String redirect = redirectPath();
        if (path == null || visible == null || redirect == null) {
            return path;
        }
        if (path.equals(redirect)) {
            return visible;
        }
        String deleted = redirect + " (deleted)";
        if (path.equals(deleted)) {
            return visible + " (deleted)";
        }
        String prefix = redirect + "!/";
        if (path.startsWith(prefix)) {
            return visible + path.substring(redirect.length());
        }
        return path;
    }

    /** XPatch AppInfoHooks / NPatch High：对宿主隐藏 fpa.AppEntry，恢复原始 appComponentFactory。 */
    static synchronized boolean installFactoryHooks() {
        if (!FACTORY_HOOKS.compareAndSet(false, true)) {
            return true;
        }
        int count = 0;
        try {
            Constructor<ApplicationInfo> ctor = ApplicationInfo.class.getDeclaredConstructor(Parcel.class);
            if (FPAHook.doHook(ctor, 0, param -> {
                param.proceed();
                if (param.this0 instanceof ApplicationInfo info) {
                    restoreFactory(info);
                }
            }) != null) {
                count++;
            }
        } catch (Throwable t) {
            FPAHook.log0("FPA", "hook ApplicationInfo(Parcel) factory failed: " + t);
        }
        count += hookGetApplicationInfo("android.app.ApplicationPackageManager", false);
        count += hookGetApplicationInfo("android.app.ContextImpl", true);
        count += hookGetApplicationInfo("android.content.ContextWrapper", true);
        if (count == 0) {
            FACTORY_HOOKS.set(false);
        }
        FPAHook.log0("FPA", "app component factory hooks installed count=" + count);
        return count > 0;
    }

    private static int hookGetApplicationInfo(String className, boolean noArg) {
        try {
            Class<?> cls = XClass.loadEx(className);
            if (cls == null) {
                return 0;
            }
            int count = 0;
            for (Method method : cls.getDeclaredMethods()) {
                if (!"getApplicationInfo".equals(method.getName())) {
                    continue;
                }
                if (noArg && method.getParameterTypes().length != 0) {
                    continue;
                }
                if (!noArg) {
                    Class<?>[] params = method.getParameterTypes();
                    if (params.length != 2 || params[0] != String.class || params[1] != int.class) {
                        continue;
                    }
                }
                try {
                    if (FPAHook.doHook(method, 0, param -> {
                        param.proceed();
                        if (param.getResult() instanceof ApplicationInfo info) {
                            restoreFactory(info);
                        }
                    }) != null) {
                        count++;
                    }
                } catch (Throwable t) {
                    FPAHook.log0("FPA", "hook " + className + ".getApplicationInfo failed: " + t);
                }
            }
            return count;
        } catch (Throwable t) {
            return 0;
        }
    }

    private static void restoreFactory(ApplicationInfo info) {
        if (info == null || AppEnv.packageName == null
                || !AppEnv.packageName.equals(info.packageName)) {
            return;
        }
        String original = AppEnv.baseApp == null ? null : AppEnv.baseApp.appComponentFactory;
        info.appComponentFactory = original;
    }

    /**
     * NPatch High：ApplicationInfo / Context 路径保持为修补后的 base.apk；
     * 若上游 PM 返回了原包路径，则替换回可见路径，避免模块/加固壳误读原包。
     */
    static synchronized boolean installApplicationInfoHooks() {
        if (!INFO_HOOKS.compareAndSet(false, true)) {
            return true;
        }
        int count = 0;
        count += hookInfoMethod("android.app.ApplicationPackageManager", "getApplicationInfo");
        count += hookInfoMethod("android.app.ApplicationPackageManager", "getApplicationInfoAsUser");
        count += hookInfoMethod("android.content.ContextImpl", "getApplicationInfo");
        count += hookInfoMethod("android.content.ContextWrapper", "getApplicationInfo");
        if (count == 0) {
            INFO_HOOKS.set(false);
        }
        FPAHook.log0("FPA", "ApplicationInfo path hooks installed count=" + count);
        return count > 0;
    }

    private static int hookInfoMethod(String className, String methodName) {
        try {
            Class<?> cls = XClass.loadEx(className);
            if (cls == null) {
                return 0;
            }
            int count = 0;
            for (Method method : cls.getDeclaredMethods()) {
                if (!methodName.equals(method.getName())) {
                    continue;
                }
                try {
                    if (FPAHook.doHook(method, 0, param -> {
                        param.proceed();
                        if (param.getResult() instanceof ApplicationInfo info) {
                            normalizeApplicationInfo(info);
                        }
                    }) != null) {
                        count++;
                    }
                } catch (Throwable ignored) {
                }
            }
            return count;
        } catch (Throwable t) {
            return 0;
        }
    }

    static void normalizeApplicationInfo(ApplicationInfo info) {
        if (info == null || AppEnv.packageName == null
                || !AppEnv.packageName.equals(info.packageName)) {
            return;
        }
        String visible = visiblePath();
        if (visible == null) {
            return;
        }
        String redirect = redirectPath();
        if (redirect != null && (redirect.equals(info.sourceDir) || redirect.equals(info.publicSourceDir))) {
            info.sourceDir = visible;
            info.publicSourceDir = visible;
        }
        if (redirect != null && info.splitSourceDirs != null) {
            for (int i = 0; i < info.splitSourceDirs.length; i++) {
                if (redirect.equals(info.splitSourceDirs[i])) {
                    info.splitSourceDirs[i] = visible;
                }
            }
        }
        if (AppEnv.read_version_code > 0) {
            // ApplicationInfo 没有公开的 versionCode/longVersionCode 字段；
            // 对齐 NPatch restoreApplicationInfoVersionCode，通过反射写隐藏字段。
            long version = AppEnv.read_version_code;
            try {
                java.lang.reflect.Field longField = findField(info.getClass(), "longVersionCode");
                if (longField != null) {
                    longField.setAccessible(true);
                    longField.setLong(info, version);
                }
            } catch (Throwable ignored) {
            }
            try {
                java.lang.reflect.Field intField = findField(info.getClass(), "versionCode");
                if (intField != null) {
                    intField.setAccessible(true);
                    intField.setInt(info, (int) version);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static java.lang.reflect.Field findField(Class<?> type, String name) {
        Class<?> current = type;
        while (current != null) {
            try {
                return current.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                current = current.getSuperclass();
            }
        }
        return null;
    }

    /** NPatch High：Context.getPackageCodePath / LoadedApk.getResDir 对外返回可见 base.apk。 */
    static synchronized boolean installApkPathHooks() {
        if (!PATH_HOOKS.compareAndSet(false, true)) {
            return true;
        }
        int count = 0;
        count += hookStringPathMethod("android.content.Context", "getPackageCodePath");
        count += hookStringPathMethod("android.content.Context", "getPackageResourcePath");
        count += hookStringPathMethod("android.content.ContextWrapper", "getPackageCodePath");
        count += hookStringPathMethod("android.content.ContextWrapper", "getPackageResourcePath");
        count += hookStringPathMethod("android.app.ContextImpl", "getPackageCodePath");
        count += hookStringPathMethod("android.app.ContextImpl", "getPackageResourcePath");
        count += hookStringPathMethod("android.app.LoadedApk", "getResDir");
        if (count == 0) {
            PATH_HOOKS.set(false);
        }
        FPAHook.log0("FPA", "APK path accessor hooks installed count=" + count);
        return count > 0;
    }

    private static int hookStringPathMethod(String className, String methodName) {
        try {
            Class<?> cls = XClass.loadEx(className);
            if (cls == null) {
                return 0;
            }
            int count = 0;
            for (Method method : cls.getDeclaredMethods()) {
                if (!methodName.equals(method.getName())) {
                    continue;
                }
                try {
                    if (FPAHook.doHook(method, 0, param -> {
                        param.proceed();
                        Object result = param.getResult();
                        if (result instanceof String path) {
                            String mapped = toVisiblePath(path);
                            if (!path.equals(mapped)) {
                                param.setResult(mapped);
                            }
                        }
                    }) != null) {
                        count++;
                    }
                } catch (Throwable ignored) {
                }
            }
            return count;
        } catch (Throwable t) {
            return 0;
        }
    }

    /**
     * NPatch Basic：java.io.File 路径访问器不再暴露内嵌原包路径；
     * 与上游 hookJavaFilePathAccessors 一致，映射回修补后的 base.apk。
     */
    static synchronized boolean installFileAccessorHooks() {
        if (!FILE_HOOKS.compareAndSet(false, true)) {
            return true;
        }
        int count = 0;
        for (String name : new String[]{"getPath", "getAbsolutePath", "getCanonicalPath", "toString"}) {
            try {
                Method method = File.class.getDeclaredMethod(name);
                if (FPAHook.doHook(method, 0, param -> {
                    param.proceed();
                    Object result = param.getResult();
                    if (result instanceof String path) {
                        String mapped = toVisiblePath(path);
                        if (!path.equals(mapped)) {
                            param.setResult(mapped);
                        }
                    }
                }) != null) {
                    count++;
                }
            } catch (Throwable ignored) {
            }
        }
        for (String name : new String[]{"getAbsoluteFile", "getCanonicalFile"}) {
            try {
                Method method = File.class.getDeclaredMethod(name);
                if (FPAHook.doHook(method, 0, param -> {
                    param.proceed();
                    if (param.getResult() instanceof File file) {
                        String mapped = toVisiblePath(file.getPath());
                        if (!file.getPath().equals(mapped)) {
                            param.setResult(new File(mapped));
                        }
                    }
                }) != null) {
                    count++;
                }
            } catch (Throwable ignored) {
            }
        }
        if (count == 0) {
            FILE_HOOKS.set(false);
        }
        FPAHook.log0("FPA", "java.io.File path accessor hooks installed count=" + count);
        return count > 0;
    }
}
