package io.github.libxposed.api;

import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.os.ParcelFileDescriptor;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;

import io.github.libxposed.api.utils.DexParser;

/**
 * Wrap of {@link XposedInterface} used by the modules for the purpose of shielding framework implementation details.
 */
public class XposedInterfaceWrapper implements XposedInterface {

    private final XposedInterface mBase;

    XposedInterfaceWrapper(XposedInterface base) {
        mBase = base;
    }

    @Override
    public final String getFrameworkName() {
        return mBase.getFrameworkName();
    }

    @Override
    public final String getFrameworkVersion() {
        return mBase.getFrameworkVersion();
    }

    @Override
    public final long getFrameworkVersionCode() {
        return mBase.getFrameworkVersionCode();
    }

    @Override
    public final int getFrameworkPrivilege() {
        return mBase.getFrameworkPrivilege();
    }

    @Override
    public final MethodUnhooker<Method> hook(Method origin, Class<? extends Hooker> hooker) {
        return mBase.hook(origin, hooker);
    }

    @Override
    public final MethodUnhooker<Method> hook(Method origin, int priority, Class<? extends Hooker> hooker) {
        return mBase.hook(origin, priority, hooker);
    }

    @Override
    public final <T> MethodUnhooker<Constructor<T>> hook(Constructor<T> origin, Class<? extends Hooker> hooker) {
        return mBase.hook(origin, hooker);
    }

    @Override
    public final <T> MethodUnhooker<Constructor<T>> hook(Constructor<T> origin, int priority, Class<? extends Hooker> hooker) {
        return mBase.hook(origin, priority, hooker);
    }

    @Override
    public final boolean deoptimize(Method method) {
        return mBase.deoptimize(method);
    }

    @Override
    public final <T> boolean deoptimize(Constructor<T> constructor) {
        return mBase.deoptimize(constructor);
    }

    @Override
    public final Object invokeOrigin(Method method, Object thisObject, Object... args) throws InvocationTargetException, IllegalArgumentException, IllegalAccessException {
        return mBase.invokeOrigin(method, thisObject, args);
    }

    @Override
    public <T> void invokeOrigin(Constructor<T> constructor, T thisObject, Object... args) throws InvocationTargetException, IllegalArgumentException, IllegalAccessException {
        mBase.invokeOrigin(constructor, thisObject, args);
    }

    @Override
    public final Object invokeSpecial(Method method, Object thisObject, Object... args) throws InvocationTargetException, IllegalArgumentException, IllegalAccessException {
        return mBase.invokeSpecial(method, thisObject, args);
    }

    @Override
    public <T> void invokeSpecial(Constructor<T> constructor, T thisObject, Object... args) throws InvocationTargetException, IllegalArgumentException, IllegalAccessException {
        mBase.invokeSpecial(constructor, thisObject, args);
    }

    @Override
    public final <T> T newInstanceOrigin(Constructor<T> constructor, Object... args) throws InvocationTargetException, IllegalArgumentException, IllegalAccessException, InstantiationException {
        return mBase.newInstanceOrigin(constructor, args);
    }

    @Override
    public final <T, U> U newInstanceSpecial(Constructor<T> constructor, Class<U> subClass, Object... args) throws InvocationTargetException, IllegalArgumentException, IllegalAccessException, InstantiationException {
        return mBase.newInstanceSpecial(constructor, subClass, args);
    }

    @Override
    public final void log(String message) {
        mBase.log(message);
    }

    @Override
    public final void log(String message, Throwable throwable) {
        mBase.log(message, throwable);
    }

    @Override
    public final DexParser parseDex(ByteBuffer dexData, boolean includeAnnotations) throws IOException {
        return mBase.parseDex(dexData, includeAnnotations);
    }

    @Override
    public SharedPreferences getRemotePreferences(String name) {
        return mBase.getRemotePreferences(name);
    }

    @Override
    public ApplicationInfo getApplicationInfo() {
        return mBase.getApplicationInfo();
    }

    @Override
    public String[] listRemoteFiles() {
        return mBase.listRemoteFiles();
    }

    @Override
    public ParcelFileDescriptor openRemoteFile(String name) throws FileNotFoundException {
        return mBase.openRemoteFile(name);
    }
}
