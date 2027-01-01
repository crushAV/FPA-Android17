package fpa.core;

import android.os.Build;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import fpa.hook.FPAHook;
import fpa.utils.DataUtils;

/**
 * FPAClassLoaderBridge 桥接类，负责连接不同层级的调用逻辑。
 */
public class FPAClassLoaderBridge {
    private static final String zipSeparator = "!/";
    /**
     * 加载ApkFile相关内容。
     */
    public static ClassLoader loadApkFile(String apkPath){
        try {
            ArrayList<byte[]> dexFiles = new ArrayList<>();
            try (ZipInputStream zis = new ZipInputStream(new FileInputStream(apkPath))) {
                ZipEntry entry;
                while ((entry = zis.getNextEntry()) != null) {
                    if (entry.getName().startsWith("classes") && entry.getName().endsWith(".dex")) {
                        dexFiles.add(DataUtils.readAllBytes(zis));
                    }
                }
            }
            return loadBytesDexFile(apkPath, dexFiles.toArray(new byte[0][]));
        }catch (Exception e){
            FPAHook.log0("FPA","load module from " + apkPath + " failed, " + Log.getStackTraceString(e));
            return null;
        }
    }
    /**
     * 加载BytesDexFile相关内容。
     */
    public static ClassLoader loadBytesDexFile(String apkPath, byte[]... dexFiles){
        ByteBuffer[] dexes = new ByteBuffer[dexFiles.length];
        for (int i = 0; i < dexFiles.length; i++) {
            dexes[i] = ByteBuffer.wrap(dexFiles[i]);
        }
        String[] abis = Build.SUPPORTED_ABIS;
        if (abis == null || abis.length == 0) {
            abis = new String[]{"arm64-v8a"};
        }
        StringBuilder libraryPath = new StringBuilder();
        for (String abi : abis) {
            if (libraryPath.length() > 0) {
                libraryPath.append(File.pathSeparator);
            }
            libraryPath.append(apkPath).append(zipSeparator).append("lib/").append(abi).append('/');
        }
        return new FPAClassLoader(dexes, libraryPath.toString(), FPAClassLoader.class.getClassLoader(), apkPath);
    }
}
