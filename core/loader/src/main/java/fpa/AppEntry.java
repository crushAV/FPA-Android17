package fpa;

import android.app.AppComponentFactory;
import android.app.Application;
import android.app.Activity;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ContentProvider;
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
 * 应用入口工厂：先完成 FPA 初始化，再把实例化请求转交给目标应用原本声明的工厂。
 *
 * 目标应用可能用 appComponentFactory 承担关键职责。例如抖音的
 * AwemeAppComponentFactory 继承自 com.bytedance.safemode.boot.SafeModeAppComponentFactory，
 * 覆盖了 classloader/application/activity/service/receiver/provider 六个钩子并维护
 * 安全模式状态。如果只把自己的工厂顶上而不转交，这套流程会被整段跳过。
 */
public class AppEntry extends AppComponentFactory {

    private static final String TAG = "FPA";

    static {
        AppStubLoader.load();
    }

    /** 目标应用原本的工厂实例；加载失败时为 null，此时走默认实现。 */
    private static volatile AppComponentFactory sDelegate;
    private static volatile boolean sDelegateResolved;
    private static volatile ClassLoader sAppClassLoader;

    /**
     * 只在第一次调用时解析原工厂；必须在应用 ClassLoader 可用之后执行。
     */
    private static AppComponentFactory resolveDelegate() {
        if (sDelegateResolved) {
            return sDelegate;
        }
        synchronized (AppEntry.class) {
            if (sDelegateResolved) {
                return sDelegate;
            }
            try {
                String name = AppStubLoader.getOriginalComponentFactory();
                if (name == null || name.isEmpty() || AppEntry.class.getName().equals(name)) {
                    // 目标应用没有自定义工厂：标记已解析，避免每次实例化都重复加锁读取。
                    sDelegateResolved = true;
                    return null;
                }
                // 应用自身的类只有在其 ClassLoader 建立后才可见；
                // instantiateClassLoader 的入参正是那个加载器，优先用它。
                ClassLoader loader = sAppClassLoader != null ? sAppClassLoader : AppEntry.class.getClassLoader();
                Class<?> clazz = Class.forName(name, true, loader);
                Object instance = clazz.getDeclaredConstructor().newInstance();
                sDelegate = (AppComponentFactory) instance;
                sDelegateResolved = true;
                AppStubLoader.bootstrapLog(TAG, "delegate appComponentFactory = " + name);
            } catch (Throwable t) {
                sDelegateResolved = true;
                AppStubLoader.bootstrapLog(TAG, "resolve delegate factory failed: " + t);
            }
            return sDelegate;
        }
    }

    @Override
    public ClassLoader instantiateClassLoader(ClassLoader cl, ApplicationInfo aInfo) {
        // 系统在建立应用 ClassLoader 时会先调用这里。
        // 先记下它，后续解析原工厂时用它加载目标应用的类。
        if (cl != null) {
            sAppClassLoader = cl;
        }
        // 加固壳会在下面的 delegate 调用中加载 libexec/native 自校验；
        // 必须在它之前恢复原始工厂名并装好最小壳前过签（只含配置与签名重定向）。
        String originalFactory = AppStubLoader.getOriginalComponentFactory();
        if (aInfo != null && originalFactory != null && !originalFactory.isEmpty()) {
            aInfo.appComponentFactory = originalFactory;
        }
        AppStubLoader.bootstrapLog(TAG, "instantiateClassLoader enter");
        AppStubLoader.preloadForShell(aInfo);
        AppComponentFactory delegate = resolveDelegate();
        if (delegate != null) {
            try {
                AppStubLoader.bootstrapLog(TAG, "delegate instantiateClassLoader start: "
                        + delegate.getClass().getName());
                ClassLoader result = delegate.instantiateClassLoader(cl, aInfo);
                AppStubLoader.bootstrapLog(TAG, "delegate instantiateClassLoader returned: " + result);
                // 加固壳的原工厂在这里完成解壳/安装 ClassLoader；
                // 返回后再执行 Context、Instrumentation、模块等完整初始化。
                AppStubLoader.loadDeferredCore();
                return result;
            } catch (Throwable t) {
                AppStubLoader.bootstrapLog(TAG, "delegate instantiateClassLoader failed: " + t);
            }
        }
        AppStubLoader.loadDeferredCore();
        return super.instantiateClassLoader(cl, aInfo);
    }

    @Override
    public Application instantiateApplication(ClassLoader cl, String className)
            throws ClassNotFoundException, IllegalAccessException, InstantiationException {
        // 保底：某些系统路径若不经过 instantiateClassLoader，在 Application 创建前补上延迟初始化。
        AppStubLoader.preloadForShell(null);
        AppStubLoader.loadDeferredCore();
        AppComponentFactory delegate = resolveDelegate();
        if (delegate != null) {
            try {
                return delegate.instantiateApplication(cl, className);
            } catch (Throwable t) {
                AppStubLoader.bootstrapLog(TAG, "delegate instantiateApplication failed: " + t);
            }
        }
        return super.instantiateApplication(cl, className);
    }

    @Override
    public Activity instantiateActivity(ClassLoader cl, String className, android.content.Intent intent)
            throws ClassNotFoundException, IllegalAccessException, InstantiationException {
        AppComponentFactory delegate = resolveDelegate();
        if (delegate != null) {
            try {
                return delegate.instantiateActivity(cl, className, intent);
            } catch (Throwable t) {
                AppStubLoader.bootstrapLog(TAG, "delegate instantiateActivity failed: " + t);
            }
        }
        return super.instantiateActivity(cl, className, intent);
    }

    @Override
    public Service instantiateService(ClassLoader cl, String className, android.content.Intent intent)
            throws ClassNotFoundException, IllegalAccessException, InstantiationException {
        AppComponentFactory delegate = resolveDelegate();
        if (delegate != null) {
            try {
                return delegate.instantiateService(cl, className, intent);
            } catch (Throwable t) {
                AppStubLoader.bootstrapLog(TAG, "delegate instantiateService failed: " + t);
            }
        }
        return super.instantiateService(cl, className, intent);
    }

    @Override
    public BroadcastReceiver instantiateReceiver(ClassLoader cl, String className, android.content.Intent intent)
            throws ClassNotFoundException, IllegalAccessException, InstantiationException {
        AppComponentFactory delegate = resolveDelegate();
        if (delegate != null) {
            try {
                return delegate.instantiateReceiver(cl, className, intent);
            } catch (Throwable t) {
                AppStubLoader.bootstrapLog(TAG, "delegate instantiateReceiver failed: " + t);
            }
        }
        return super.instantiateReceiver(cl, className, intent);
    }

    @Override
    public ContentProvider instantiateProvider(ClassLoader cl, String className)
            throws ClassNotFoundException, IllegalAccessException, InstantiationException {
        AppComponentFactory delegate = resolveDelegate();
        if (delegate != null) {
            try {
                return delegate.instantiateProvider(cl, className);
            } catch (Throwable t) {
                AppStubLoader.bootstrapLog(TAG, "delegate instantiateProvider failed: " + t);
            }
        }
        return super.instantiateProvider(cl, className);
    }
}
