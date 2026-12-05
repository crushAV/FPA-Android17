package fpa;

import android.os.Build;


import java.lang.invoke.MethodHandle;
import java.lang.reflect.Executable;

import dalvik.system.PathClassLoader;

/**
 * CoreOjClassLoader 加载器，负责资源或模块装载逻辑。
 */
final class CoreOjClassLoader extends PathClassLoader {
    /**
     * 获取CoreOjPath相关信息。
     */
    private static String getCoreOjPath() {
        String bootClassPath = System.getProperty("java.boot.class.path", "");
        assert bootClassPath != null;
        return bootClassPath.split(":", 2)[0];
    }

    /**
     * 初始化CoreOjClassLoader实例。
     */
    CoreOjClassLoader() {
        super(getCoreOjPath(), null);
    }

    /**
     * 加载Class相关内容。
     */
    @Override
    public Class<?> loadClass(String name) throws ClassNotFoundException {
        if (Object.class.getName().equals(name)) {
            return Object.class;
        }
        try {
            return findClass(name);
        } catch (ClassNotFoundException ignored) {
            // no class file in jar before art moved to apex.
        }
        if (Executable.class.getName().equals(name)) {
            return Helper.Executable.class;
        } else if (MethodHandle.class.getName().equals(name)) {
            return Helper.MethodHandle.class;
        } else if (Class.class.getName().equals(name)) {
            return Helper.Class.class;
        }
        return super.loadClass(name);
    }
}
