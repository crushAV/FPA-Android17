package fpa.core;

import java.nio.ByteBuffer;

import dalvik.system.InMemoryDexClassLoader;

/**
 * SimpleClassLoader 加载器，负责资源或模块装载逻辑。
 */
public class SimpleClassLoader {
    /**
     * 加载Dex相关内容。
     */
    public static ClassLoader loadDex(ByteBuffer[] buffers, ClassLoader parent) {
        return new InMemoryDexClassLoader(buffers, null, parent);
    }
}
