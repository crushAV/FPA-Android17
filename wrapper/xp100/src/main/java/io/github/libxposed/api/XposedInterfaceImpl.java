package io.github.libxposed.api;

import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;

import fpa.core.remote.RemoteAccessBridge;
import fpa.hook.AppEnv;
import fpa.hook.FPAHook;
import io.github.libxposed.api.annotations.AfterInvocation;
import io.github.libxposed.api.annotations.BeforeInvocation;
import io.github.libxposed.api.utils.DexParser;

public class XposedInterfaceImpl implements XposedInterface{
    public XposedInterfaceImpl(ApplicationInfo appInfo) {
        this.moduleAppInfo = appInfo;
    }
    ApplicationInfo moduleAppInfo;

    private static void logHookError(String modulePackageName, Throwable throwable) {
        Throwable realThrowable = throwable;
        if (throwable instanceof InvocationTargetException) {
            realThrowable = ((InvocationTargetException) throwable).getTargetException();
        }
        FPAHook.logModule0(modulePackageName, "FPAHookDispatch", Log.getStackTraceString(realThrowable));
    }

    private static BeforeHookCallback createBeforeCallback(FPAHook.FPAParam param) {
        return new BeforeHookCallback() {
            @Override
            public Member getMember() {
                return param.member;
            }

            @Override
            public Object getThisObject() {
                return param.this0;
            }

            @Override
            public Object[] getArgs() {
                return param.args;
            }

            @Override
            public void returnAndSkip(Object result) {
                param.setResult(result);
            }

            @Override
            public void throwAndSkip(Throwable throwable) {
                param.setThrowable(throwable);
            }
        };
    }

    private static AfterHookCallback createAfterCallback(FPAHook.FPAParam param) {
        return new AfterHookCallback() {
            @Override
            public Member getMember() {
                return param.member;
            }

            @Override
            public Object getThisObject() {
                return param.this0;
            }

            @Override
            public Object[] getArgs() {
                return param.args;
            }

            @Override
            public Object getResult() {
                return param.getResult();
            }

            @Override
            public Throwable getThrowable() {
                return param.getThrowable();
            }

            @Override
            public boolean isSkipped() {
                return param.isSkipped();
            }

            @Override
            public void setResult(Object result) {
                param.setResult(result);
            }

            @Override
            public void setThrowable(Throwable throwable) {
                param.setThrowable(throwable);
            }
        };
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
    public int getFrameworkPrivilege() {
        return FRAMEWORK_PRIVILEGE_EMBEDDED;
    }

    @Override
    public MethodUnhooker<Method> hook(Method origin, Class<? extends Hooker> hooker) {
        return hook(origin, 50, hooker);
    }

    @Override
    public MethodUnhooker<Method> hook(Method origin, int priority, Class<? extends Hooker> hooker) {
        Method before = null;
        Method after = null;
        try {
            before = hooker.getDeclaredMethod("before", BeforeHookCallback.class);
        }catch (Exception ignored){
            for (Method m : hooker.getDeclaredMethods()){
                if (m.getAnnotation(BeforeInvocation.class) != null){
                    before = m;
                    break;
                }
            }
        }
        try {
            for (Method m : hooker.getDeclaredMethods()){
                if (m.getName().equals("after")){
                    after = m;
                    break;
                }
            }

            if (after == null){
                for (Method m : hooker.getDeclaredMethods()){
                    if (m.getAnnotation(AfterInvocation.class) != null){
                        after = m;
                        break;
                    }
                }
            }
        }catch (Exception ignored){ }

        Method finalAfter = after;
        Method finalBefore = before;

        int parCount = after == null ? 0 : after.getParameterCount();


        FPAHook.FPAUnhook fpaUnhook = FPAHook.doHook(origin, priority, param -> {
            Object beforeContext = null;
            if (finalBefore != null) {
                try {
                    beforeContext = finalBefore.invoke(null, createBeforeCallback(param));
                } catch (Throwable throwable) {
                    logHookError(moduleAppInfo.packageName, throwable);
                }
            }

            if (!param.isSkipped() && param.getThrowable() == null) {
                try {
                    param.proceed();
                } catch (Throwable throwable) {
                    param.setThrowable(throwable);
                }
            }

            if (finalAfter != null) {
                try {
                    AfterHookCallback callback = createAfterCallback(param);
                    if (parCount == 1) {
                        finalAfter.invoke(null, callback);
                    } else if (parCount == 2) {
                        finalAfter.invoke(null, callback, beforeContext);
                    }
                } catch (Throwable throwable) {
                    logHookError(moduleAppInfo.packageName, throwable);
                }
            }
        });

        return new MethodUnhooker<>() {
            @Override
            public Method getOrigin() {
                return (Method) fpaUnhook.getTarget();
            }

            @Override
            public void unhook() {
                fpaUnhook.unhook();
            }
        };
    }

    @Override
    public <T> MethodUnhooker<Constructor<T>> hook(Constructor<T> origin, Class<? extends Hooker> hooker) {
        return hook(origin, 50, hooker);
    }

    @Override
    public <T> MethodUnhooker<Constructor<T>> hook(Constructor<T> origin, int priority, Class<? extends Hooker> hooker) {
        Method before = null;
        Method after = null;
        try {
            before = hooker.getDeclaredMethod("before", BeforeHookCallback.class);
        }catch (Exception ignored){
            for (Method m : hooker.getDeclaredMethods()){
                if (m.getAnnotation(BeforeInvocation.class) != null){
                    before = m;
                    break;
                }
            }
        }
        try {
            for (Method m : hooker.getDeclaredMethods()){
                if (m.getName().equals("after")){
                    after = m;
                    break;
                }
            }

            if (after == null){
                for (Method m : hooker.getDeclaredMethods()){
                    if (m.getAnnotation(AfterInvocation.class) != null){
                        after = m;
                        break;
                    }
                }
            }
        }catch (Exception ignored){ }

        Method finalAfter = after;
        Method finalBefore = before;

        int parCount = after == null ? 0 : after.getParameterCount();

        FPAHook.FPAUnhook fpaUnhook = FPAHook.doHook(origin, priority, new FPAHook.FPACallback() {
            @Override
            public void onHook(FPAHook.FPAParam param) throws Throwable {
                Object beforeContext = null;
                if (finalBefore != null) {
                    try {
                        beforeContext = finalBefore.invoke(null, createBeforeCallback(param));
                    } catch (Throwable throwable) {
                        logHookError(moduleAppInfo.packageName, throwable);
                    }
                }

                if (!param.isSkipped() && param.getThrowable() == null) {
                    try {
                        param.proceed();
                    } catch (Throwable throwable) {
                        param.setThrowable(throwable);
                    }
                }

                if (finalAfter != null) {
                    try {
                        AfterHookCallback callback = createAfterCallback(param);
                        if (parCount == 1) {
                            finalAfter.invoke(null, callback);
                        } else if (parCount == 2) {
                            finalAfter.invoke(null, callback, beforeContext);
                        }
                    } catch (Throwable throwable) {
                        logHookError(moduleAppInfo.packageName, throwable);
                    }
                }
            }
        });

        return new MethodUnhooker<>() {
            @Override
            public Constructor<T> getOrigin() {
                return (Constructor<T>) fpaUnhook.getTarget();
            }

            @Override
            public void unhook() {
                fpaUnhook.unhook();
            }
        };
    }

    @Override
    public boolean deoptimize(Method method) {
        FPAHook.deopt0(method);
        return true;
    }

    @Override
    public <T> boolean deoptimize(Constructor<T> constructor) {
        FPAHook.deopt0(constructor);
        return true;
    }

    @Override
    public Object invokeOrigin(Method method, Object thisObject, Object... args) throws InvocationTargetException, IllegalArgumentException, IllegalAccessException {
        return FPAHook.invoke0(method, thisObject, args);
    }

    @Override
    public <T> void invokeOrigin(Constructor<T> constructor, T thisObject, Object... args) throws InvocationTargetException, IllegalArgumentException, IllegalAccessException {
        FPAHook.invoke0(constructor, thisObject, args);
    }

    @Override
    public Object invokeSpecial(Method method, Object thisObject, Object... args) throws InvocationTargetException, IllegalArgumentException, IllegalAccessException {
        return invokeOrigin(method, thisObject, args);
    }

    @Override
    public <T> void invokeSpecial(Constructor<T> constructor, T thisObject, Object... args) throws InvocationTargetException, IllegalArgumentException, IllegalAccessException {
        invokeOrigin(constructor, thisObject, args);
    }

    @Override
    public <T> T newInstanceOrigin(Constructor<T> constructor, Object... args) throws InvocationTargetException, IllegalArgumentException, IllegalAccessException, InstantiationException {
        return constructor.newInstance(args);
    }

    @Override
    public <T, U> U newInstanceSpecial(Constructor<T> constructor, Class<U> subClass, Object... args) throws InvocationTargetException, IllegalArgumentException, IllegalAccessException, InstantiationException {
        throw new UnsupportedOperationException("newInstanceSpecial not supported");
    }

    @Override
    public void log(String message) {
        FPAHook.logModule0(moduleAppInfo.packageName, moduleAppInfo.packageName, message);
    }

    @Override
    public void log(String message, Throwable throwable) {
        FPAHook.logModule0(moduleAppInfo.packageName, moduleAppInfo.packageName, message + "\n" + Log.getStackTraceString(throwable));
    }

    @Override
    public DexParser parseDex(ByteBuffer dexData, boolean includeAnnotations) throws IOException {
        throw new UnsupportedOperationException("parseDex not supported");
    }

    @Override
    public ApplicationInfo getApplicationInfo() {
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
