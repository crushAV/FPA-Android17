package fpa.core.entry;

import java.lang.reflect.Executable;
import java.lang.reflect.InvocationTargetException;

/**
 * NativeHookBridge 桥接类，负责连接不同层级的调用逻辑。
 */
public class NativeHookBridge {
    /**
     * 处理hookMethod相关逻辑。
     */
    public static native boolean hookMethod(Executable method, Class<?> directCallback);
    /**
     * 处理nativeInvoke相关逻辑。
     */
    public static native Object nativeInvoke(Executable method, Object thisObject, Object... args) throws IllegalAccessException, IllegalArgumentException, InvocationTargetException;
    /**
     * 处理deopt相关逻辑。
     */
    public static native boolean deopt(Executable method);
    /**
     * 处理disableProfileSaver相关逻辑。
     */
    public static native void disableProfileSaver();
}
