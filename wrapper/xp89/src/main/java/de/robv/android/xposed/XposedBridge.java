package de.robv.android.xposed;

import android.util.Log;

import java.lang.reflect.Executable;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.HashSet;
import java.util.Set;

import fpa.hook.AppEnv;
import fpa.hook.FPAHook;
import fun.fpa.wrapper.LegacySupport;

public final class XposedBridge {
    private static String sModulePackageName;

    public static final ClassLoader BOOTCLASSLOADER = XposedBridge.class.getClassLoader();

    /**
     * @hide
     */
    public static final String TAG = "FPAXP89";

    /**
     * @deprecated Use {@link #getXposedVersion()} instead.
     */
    @Deprecated
    public static int XPOSED_BRIDGE_VERSION = 81;

    public static final Object[] EMPTY_ARRAY = new Object[0];

    private XposedBridge() {

    }


    public static int getXposedVersion() {
        return 81;
    }

    public synchronized static void log(String text) {
        FPAHook.logModule0(sModulePackageName, TAG, text);
    }


    public synchronized static void log(Throwable t) {
        FPAHook.logModule0(sModulePackageName, TAG, Log.getStackTraceString(t));
    }

    static void setModulePackageName(String modulePackageName) {
        sModulePackageName = modulePackageName;
    }

    public static void deoptimizeMethod(Member deoptimizedMethod) {
        if (!(deoptimizedMethod instanceof Executable)) {
            throw new IllegalArgumentException("Only methods and constructors can be deoptimized: " + deoptimizedMethod);
        } else if (Modifier.isAbstract(deoptimizedMethod.getModifiers())) {
            throw new IllegalArgumentException("Cannot deoptimize abstract methods: " + deoptimizedMethod);
        } else if (Proxy.isProxyClass(deoptimizedMethod.getDeclaringClass())) {
            throw new IllegalArgumentException("Cannot deoptimize methods from proxy class: " + deoptimizedMethod);
        }
        FPAHook.deopt0(deoptimizedMethod);
    }

    public static XC_MethodHook.Unhook hookMethod(Member hookMethod, XC_MethodHook callback) {
        if (!(hookMethod instanceof Executable)) {
            throw new IllegalArgumentException("Only methods and constructors can be hooked: " + hookMethod);
        } else if (Modifier.isAbstract(hookMethod.getModifiers())) {
            throw new IllegalArgumentException("Cannot hook abstract methods: " + hookMethod);
        } else if (hookMethod.getDeclaringClass() == Method.class && hookMethod.getName().equals("invoke")) {
            throw new IllegalArgumentException("Cannot hook Method.invoke");
        }

        if (callback == null) {
            throw new IllegalArgumentException("callback should not be null!");
        }

        return LegacySupport.hookMethod(hookMethod, callback);
    }

    @Deprecated
    public static void unhookMethod(Member hookMethod, XC_MethodHook callback) {
        throw new UnsupportedOperationException("unhookMethod is deprecated, use Unhook#unhook instead");
    }

    public static Set<XC_MethodHook.Unhook> hookAllMethods(Class<?> hookClass, String methodName, XC_MethodHook callback) {
        Set<XC_MethodHook.Unhook> unhooks = new HashSet<>();
        for (Member method : hookClass.getDeclaredMethods())
            if (method.getName().equals(methodName))
                unhooks.add(hookMethod(method, callback));
        return unhooks;
    }
    @SuppressWarnings("UnusedReturnValue")
    public static Set<XC_MethodHook.Unhook> hookAllConstructors(Class<?> hookClass, XC_MethodHook callback) {
        Set<XC_MethodHook.Unhook> unhooks = new HashSet<>();
        for (Member constructor : hookClass.getDeclaredConstructors())
            unhooks.add(hookMethod(constructor, callback));
        return unhooks;
    }

    public static Object invokeOriginalMethod(Member method, Object thisObject, Object[] args)
            throws Throwable {
        if (args == null) {
            args = EMPTY_ARRAY;
        }

        if (!(method instanceof Executable)) {
            throw new IllegalArgumentException("method must be of type Method or Constructor");
        }
        return FPAHook.invoke0(method, thisObject, args);
    }
}
