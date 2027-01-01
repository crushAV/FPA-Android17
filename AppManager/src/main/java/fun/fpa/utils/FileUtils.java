/*
 *                               _ooOoo_
 *                              o8888888o
 *                              88" . "88
 *                              (| -_- |)
 *                              O\  =  /O
 *                           ____/`- -'\____
 *                         .'  \\|     |//  `.
 *                        /  \\|||  :  |||//  \
 *                       /  _||||| -:- |||||-  \
 *                       |   | \\\  -  /// |   |
 *                       | \_|  ''\- -/''  |   |
 *                       \  .-\__  `-`  ___/-. /
 *                     ___`. .'  / -.- \  `. . __
 *                  ."" '<  `.___\_<|>_/___.'  >'"".
 *                 | | :  `- \`.;`\ _ /`;.`/ - ` : | |
 *                 \  \ `-.   \_ __\ /__ _/   .-` /  /
 *            ======`-.____`-.___\_____/___.-`____.-'======
 *                               `=- -='
 *            ^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^
 *                       佛祖保佑        永无BUG
 *              佛曰:
 *                     写字楼里写字间，写字间里程序员；
 *                     程序人员写程序，又拿程序换酒钱。
 *                     酒醒只在网上坐，酒醉还来网下眠；
 *                     酒醉酒醒日复日，网上网下年复年。
 *                     但愿老死电脑间，不愿鞠躬老板前；
 *                     奔驰宝马贵者趣，公交自行程序员。
 *                     别人笑我忒疯癫，我笑自己命太贱；
 *                     不见满街漂亮妹，哪个归得程序员？
 */

package fun.fpa.utils;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * FileUtils 工具类，负责通用辅助逻辑。
 */
public class FileUtils {
    /**
     * 获取AndroidRuntimeSharedClean相关信息。
     */
    public static long getAndroidRuntimeSharedClean(String smapsPath) {
        try (BufferedReader reader = new BufferedReader(new FileReader(smapsPath))) {
            String line;
            boolean foundTarget = false;

            while ((line = reader.readLine()) != null) {
                // 第一行示例：
                // 7f8a74000000-7f8a74200000 r--p 00000000 fd:00 123456 /system/lib64/libandroid_runtime.so
                if (!foundTarget) {
                    if (line.contains("/system/lib64/libandroid_runtime.so") && line.contains("r--p")) {
                        // 找到目标段，接下来要读取该段内的 Shared_Dirty
                        foundTarget = true;
                    }
                } else {
                    // 在目标段中查找 Shared_Dirty
                    if (line.startsWith("Shared_Clean:")) {
                        String[] parts = line.trim().split("\\s+");
                        if (parts.length >= 2) {
                            return Long.parseLong(parts[1]); // 单位是 kB
                        }
                    }
                    // 如果遇到空行或下一个段落，说明没找到，退出
                    if (line.trim().isEmpty() || line.matches("^[0-9a-fA-F].*")) {
                        return -1;
                    }
                }
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
        return -1;
    }

    /**
     * 处理write相关逻辑。
     */
    public static void write(String path, byte[] b){
        writeAtomic(path, b);
    }
    /**
     * 处理write相关逻辑。
     */
    public static void write(String path, String s){
        writeAtomic(path, s);
    }
    /**
     * 原子写入文件：先写同目录临时文件并刷盘，再 rename 覆盖目标，避免写到一半被杀留下损坏文件。
     */
    public static void writeAtomic(String path, byte[] b) {
        if (b == null) {
            throw new IllegalArgumentException("write data is null");
        }
        File mFile = new File(path);
        File parent = mFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.exists()) {
            throw new RuntimeException("Failed to create parent dir: " + parent.getAbsolutePath());
        }
        File tmp = new File(parent, mFile.getName() + ".tmp." + System.nanoTime());
        boolean renamed = false;
        try {
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(b);
                fos.flush();
                try {
                    fos.getFD().sync();
                } catch (IOException ignored) {
                }
            }
            if (!tmp.renameTo(mFile)) {
                // 某些文件系统上 rename 不能覆盖已有文件，退回到删旧+改名
                if (mFile.exists() && !mFile.delete()) {
                    throw new IOException("Failed to delete existing file: " + mFile.getAbsolutePath());
                }
                if (!tmp.renameTo(mFile)) {
                    throw new IOException("Failed to rename temp file to: " + mFile.getAbsolutePath());
                }
            }
            renamed = true;
        } catch (IOException ioe) {
            throw new RuntimeException(ioe);
        } finally {
            if (!renamed && tmp.exists()) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        }
    }
    /**
     * 处理write相关逻辑。
     */
    public static void writeAtomic(String path, String s) {
        writeAtomic(path, s == null ? "".getBytes(StandardCharsets.UTF_8) : s.getBytes(StandardCharsets.UTF_8));
    }
    /**
     * 读取Bytes相关内容。
     */
    public static byte[] readBytes(String path){
        File mFile = new File(path);
        if(!mFile.exists() || !mFile.isFile()){
            return null;
        }
        try (FileInputStream fis = new FileInputStream(mFile)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int len;
            while ((len = fis.read(buf)) != -1) {
                out.write(buf, 0, len);
            }
            return out.toByteArray();
        } catch (IOException ioe){
            throw new RuntimeException(ioe);
        }
    }
    /**
     * 读取String相关内容。
     */
    public static String readString(String path){
        byte[] b = readBytes(path);
        if(b == null){
            return null;
        }
        return new String(b, StandardCharsets.UTF_8);
    }
    /**
     * 处理delete相关逻辑。
     */
    public static boolean delete(File file) {
        if (file == null) {
            return false;
        }
        if (file.isFile()){
            return file.delete();
        }
        File[] files = file.listFiles();
        if (files == null) return true;
        for (File f : files) {
            delete(f);
        }
        return file.delete();
    }

    /**
     * 处理copy相关逻辑。
     */
    public static void copy(String from, String to){
        File fromFile = new File(from);
        File toFile = new File(to);
        File parent = toFile.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        if (fromFile.isDirectory()){
            if (!toFile.exists()){
                toFile.mkdirs();
            }
            File[] files = fromFile.listFiles();
            if (files == null) return;
            for (File f : files){
                copy(f.getAbsolutePath(),to + File.separator + f.getName());
            }
        }else {
            try (FileInputStream fis = new FileInputStream(fromFile);
                 FileOutputStream fos = new FileOutputStream(toFile)) {
                // 1024 字节缓冲在大包上要上百万次系统调用，改 64KB。
                byte[] b = new byte[64 * 1024];
                int len;
                while ((len = fis.read(b)) != -1){
                    fos.write(b,0,len);
                }
                fos.flush();
            }catch (IOException e){
                // 复制失败不能静默：否则会留下不完整文件，安装时报“安装包有问题”。
                throw new IllegalStateException("复制失败: " + from + " -> " + to, e);
            }
        }
    }

}
