package fpa.core;

import android.os.Build;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;

import dalvik.system.InMemoryDexClassLoader;
import sun.misc.CompoundEnumeration;

/**
 * FPAClassLoader 加载器，负责资源或模块装载逻辑。
 * Android 17 上 InMemoryDexClassLoader 是 final，且 BaseDexClassLoader 的内存构造器已被移除，
 * 因此改为持有一个内存加载器并转发类加载。
 */
public class FPAClassLoader extends ClassLoader {
    private static final String TAG = "FPAClassLoader";
    private final String apkPath;
    private final ClassLoader dexLoader;
    private final List<File> nativeLibraryDirs = new ArrayList<>();
    private static final String zipSeparator = "!/";
    /**
     * 初始化FPAClassLoader实例。
     */
    public FPAClassLoader(ByteBuffer[] dexFiles, String librarySearchPath, ClassLoader parent, String apkPath) {
        super(parent);
        this.apkPath = apkPath;
        this.dexLoader = new InMemoryDexClassLoader(dexFiles, librarySearchPath, parent);
        if (librarySearchPath != null && !librarySearchPath.isEmpty()) {
            for (String part : librarySearchPath.split(File.pathSeparator)) {
                if (!part.isEmpty()) {
                    nativeLibraryDirs.add(new File(part));
                }
            }
        }
    }

    /**
     * 获取ResourceAsStream相关信息。
     */
    @Override
    public InputStream getResourceAsStream(String name) {
        if (apkPath != null){
            // 读完即关 JarFile，避免资源流把 JarFile 一直挂在 fd 上。
            try (JarFile jarFile = new JarFile(apkPath)) {
                ZipEntry entry = jarFile.getEntry(name);
                if (entry != null) {
                    try (InputStream in = jarFile.getInputStream(entry)) {
                        return new java.io.ByteArrayInputStream(fpa.utils.DataUtils.readAllBytes(in));
                    }
                }
            } catch (IOException ignored) { }
        }

        return dexLoader.getResourceAsStream(name);
    }

    /**
     * 加载Class相关内容。
     */
    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        var cl = findLoadedClass(name);
        if (cl != null) {
            return cl;
        }
        ClassLoader bootLoader = Object.class.getClassLoader();
        if (bootLoader != null) {
            try {
                return bootLoader.loadClass(name);
            } catch (ClassNotFoundException ignored) {
            }
        }
        try {
            return dexLoader.loadClass(name);
        } catch (ClassNotFoundException ex) {
            return super.loadClass(name, resolve);
        }
    }

    /**
     * 查找Library相关内容。
     */
    @Override
    protected String findLibrary(String libraryName) {
        var fileName = System.mapLibraryName(libraryName);
        for (var file : nativeLibraryDirs) {
            var path = file.getPath();
            if (path.contains(zipSeparator)) {
                var split = path.split(zipSeparator, 2);
                try (var jarFile = new JarFile(split[0])) {
                    String dir = split[1];
                    if (!dir.endsWith("/")) {
                        dir = dir + "/";
                    }
                    var entryName = dir + fileName;
                    var entry = jarFile.getEntry(entryName);
                    if (entry != null && entry.getMethod() == ZipEntry.STORED) {
                        return split[0] + zipSeparator + entryName;
                    }
                } catch (IOException e) {
                    Log.e(TAG, "Can not open " + split[0], e);
                }
            } else if (file.isDirectory()) {
                var entryPath = new File(file, fileName).getPath();
                try {
                    var fd = Os.open(entryPath, OsConstants.O_RDONLY, 0);
                    Os.close(fd);
                    return entryPath;
                } catch (ErrnoException ignored) {
                }
            }
        }
        if (apkPath != null) {
            String[] abis = Build.SUPPORTED_ABIS;
            if (abis == null || abis.length == 0) {
                abis = new String[]{"arm64-v8a"};
            }
            try (var jarFile = new JarFile(apkPath)) {
                for (String abi : abis) {
                    String entryPath = "lib/" + abi + "/" + fileName;
                    var entry = jarFile.getEntry(entryPath);
                    if (entry != null && entry.getMethod() == ZipEntry.STORED) {
                        return apkPath + "!/" + entryPath;
                    }
                }
            } catch (IOException ignored) { }
        }
        return null;
    }


    /**
     * 查找Resource相关内容。
     */
    @Override
    protected URL findResource(String name) {
        if (apkPath == null) {
            return null;
        }
        try (var jarFile = new JarFile(apkPath)) {
            if (jarFile.getEntry(name) == null) {
                return null;
            }
        } catch (IOException e) {
            return null;
        }
        try {
            return new URL("jar:" + new File(apkPath).toURI() + "!/" + name);
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * 查找Resources相关内容。
     */
    @Override
    protected Enumeration<URL> findResources(String name) {
        var result = new ArrayList<URL>();
        var url = findResource(name);
        if (url != null) result.add(url);
        return Collections.enumeration(result);
    }

    /**
     * 获取Resource相关信息。
     */
    @Override
    public URL getResource(String name) {
        ClassLoader bootLoader = Object.class.getClassLoader();
        var resource = bootLoader != null ? bootLoader.getResource(name) : null;
        if (resource != null) return resource;
        resource = findResource(name);
        if (resource != null) return resource;
        return dexLoader.getResource(name);
    }

    /**
     * 获取Resources相关信息。
     */
    @Override
    public Enumeration<URL> getResources(String name) throws IOException {
        ClassLoader bootLoader = Object.class.getClassLoader();
        @SuppressWarnings("unchecked") final var resources = (Enumeration<URL>[]) new Enumeration<?>[]{
                bootLoader != null ? bootLoader.getResources(name) : null,
                findResources(name),
                dexLoader.getResources(name)};
        return new CompoundEnumeration<>(resources);
    }
}
