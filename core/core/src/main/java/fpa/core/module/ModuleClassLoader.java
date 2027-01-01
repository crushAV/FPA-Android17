package fpa.core.module;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import dalvik.system.PathClassLoader;
import sun.misc.CompoundEnumeration;

/**
 * 模块自身的类来自模块 APK（PathClassLoader），wrapper 由父加载器提供；
 * 模块资源与 APK 内 STORED 的原生库从这个 APK 读取。
 *
 * <p>Android 14 起不允许以「当前 uid 可写」的 dex 文件作为 dexPath
 * （{@code SecurityException: Writable dex file ... is not allowed}），
 * 所以解包出来的模块 APK 必须先 chmod 0444，见 EmbeddedModuleProvider。
 */
public class ModuleClassLoader extends PathClassLoader {

    private static final String zipSeparator = "!/";

    private final String apkPath;
    private final List<String> nativeLibraryDirs;

    public ModuleClassLoader(String dexPath, String librarySearchPath, ClassLoader parent, String apkPath) {
        super(dexPath, librarySearchPath, parent);
        this.apkPath = apkPath;
        this.nativeLibraryDirs = splitLibraryPath(librarySearchPath);
    }

    private static List<String> splitLibraryPath(String librarySearchPath) {
        if (librarySearchPath == null || librarySearchPath.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> dirs = new ArrayList<>();
        for (String part : librarySearchPath.split(File.pathSeparator)) {
            if (!part.isEmpty()) {
                dirs.add(part);
            }
        }
        return dirs;
    }

    @Override
    public String findLibrary(String libraryName) {
        String fileName = System.mapLibraryName(libraryName);
        for (String dir : nativeLibraryDirs) {
            if (dir.contains(zipSeparator)) {
                String[] split = dir.split(zipSeparator, 2);
                String zipDir = split[1];
                if (!zipDir.endsWith("/")) {
                    zipDir = zipDir + "/";
                }
                String entryName = zipDir + fileName;
                try (ZipFile zipFile = new ZipFile(split[0])) {
                    ZipEntry entry = zipFile.getEntry(entryName);
                    if (entry != null && entry.getMethod() == ZipEntry.STORED) {
                        return split[0] + zipSeparator + entryName;
                    }
                } catch (IOException ignored) {
                }
            } else if (new File(dir, fileName).isFile()) {
                return new File(dir, fileName).getPath();
            }
        }
        return super.findLibrary(libraryName);
    }

    @Override
    public InputStream getResourceAsStream(String name) {
        // 先把资源完整读进内存再关 ZipFile：直接返回 ZipFile 的流会让每个 ZipFile 都不释放，
        // 资源读取次数多了会耗尽进程 fd。
        try (ZipFile zipFile = new ZipFile(apkPath)) {
            ZipEntry entry = zipFile.getEntry(name);
            if (entry != null) {
                try (InputStream in = zipFile.getInputStream(entry)) {
                    return new java.io.ByteArrayInputStream(fpa.utils.DataUtils.readAllBytes(in));
                }
            }
        } catch (IOException ignored) {
        }
        return super.getResourceAsStream(name);
    }

    @Override
    protected URL findResource(String name) {
        try (ZipFile zipFile = new ZipFile(apkPath)) {
            if (zipFile.getEntry(name) == null) {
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

    @Override
    protected Enumeration<URL> findResources(String name) {
        List<URL> urls = new ArrayList<>();
        URL url = findResource(name);
        if (url != null) {
            urls.add(url);
        }
        return Collections.enumeration(urls);
    }

    @Override
    public Enumeration<URL> getResources(String name) throws IOException {
        ClassLoader bootLoader = Object.class.getClassLoader();
        @SuppressWarnings("unchecked")
        Enumeration<URL>[] resources = (Enumeration<URL>[]) new Enumeration<?>[]{
                bootLoader != null ? bootLoader.getResources(name) : null,
                findResources(name),
                getParent() == null ? null : getParent().getResources(name)};
        return new CompoundEnumeration<>(resources);
    }
}
