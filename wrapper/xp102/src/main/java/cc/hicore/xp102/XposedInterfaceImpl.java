package cc.hicore.xp102;

import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.FileNotFoundException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;

import fpa.core.remote.RemoteAccessBridge;
import fpa.hook.AppEnv;
import fpa.hook.FPAHook;
import io.github.libxposed.api.XposedInterface;

public class XposedInterfaceImpl implements XposedInterface {
    private final ApplicationInfo moduleAppInfo;
    private final ModuleHookManager hookManager;

    public XposedInterfaceImpl(ApplicationInfo moduleAppInfo, ModuleHookManager hookManager) {
        this.moduleAppInfo = moduleAppInfo;
        this.hookManager = hookManager;
    }

    @Override
    public String getFrameworkName() {
        return "FPA";
    }

    @Override
    public String getFrameworkVersion() {
        return String.valueOf(AppEnv.core_ver);
    }

    @Override
    public long getFrameworkVersionCode() {
        return AppEnv.core_ver;
    }

    @Override
    public long getFrameworkProperties() {
        return PROP_CAP_REMOTE;
    }

    @Override
    public HookBuilder hook(Executable origin) {
        return new L102BImpl(origin, moduleAppInfo.packageName, hookManager);
    }

    @Override
    public HookBuilder hookClassInitializer(Class<?> origin) {
        throw new UnsupportedOperationException("hookClassInitializer is not supported in FPA");
    }

    @Override
    public boolean deoptimize(Executable executable) {
        FPAHook.deopt0(executable);
        return true;
    }

    @Override
    @SuppressWarnings("unchecked")
    public Invoker<?, Method> getInvoker(Method method) {
        return (Invoker<?, Method>) new MInvokerImpl(method);
    }

    @Override
    public <T> CtorInvoker<T> getInvoker(Constructor<T> constructor) {
        return new CInvokerImpl<>(constructor);
    }

    @Override
    public void log(int priority, String tag, String msg) {
        FPAHook.logModule0(moduleAppInfo.packageName, tag, msg);
    }

    @Override
    public void log(int priority, String tag, String msg, Throwable tr) {
        FPAHook.logModule0(moduleAppInfo.packageName, tag, msg + "\n" + Log.getStackTraceString(tr));
    }

    @Override
    public ApplicationInfo getModuleApplicationInfo() {
        return moduleAppInfo;
    }

    @Override
    public SharedPreferences getRemotePreferences(String group) {
        return RemoteAccessBridge.getRemotePreferences(AppEnv.appContext, moduleAppInfo.packageName, group);
    }

    @Override
    public String[] listRemoteFiles() {
        return RemoteAccessBridge.listRemoteFiles(AppEnv.appContext, moduleAppInfo.packageName);
    }

    @Override
    public ParcelFileDescriptor openRemoteFile(String name) throws FileNotFoundException {
        return RemoteAccessBridge.openRemoteFile(AppEnv.appContext, moduleAppInfo.packageName, name);
    }
}
