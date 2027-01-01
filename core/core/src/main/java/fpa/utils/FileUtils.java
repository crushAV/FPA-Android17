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

package fpa.utils;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * FileUtils 工具类，负责通用辅助逻辑。
 */
public class FileUtils {
    /**
     * 处理write相关逻辑。
     */
    public static void write(String path, byte[] b){
        File mFile = new File(path);
        File parent = mFile.getParentFile();
        if (parent != null && !parent.exists()){
            parent.mkdirs();
        }
        try (FileOutputStream fos = new FileOutputStream(mFile)) {
            fos.write(b);
        }catch (IOException ioe){
            throw new RuntimeException(ioe);
        }
    }
    /**
     * 处理write相关逻辑。
     */
    public static void write(String path, String s){
        write(path, s.getBytes(StandardCharsets.UTF_8));
    }
    /**
     * 原子写入：先写同目录临时文件，再 rename 覆盖目标，避免其他进程读到半截内容。
     */
    public static void writeAtomic(String path, byte[] b){
        File target = new File(path);
        File parent = target.getParentFile();
        if (parent != null && !parent.exists()){
            parent.mkdirs();
        }
        File tmp = parent != null
                ? new File(parent, target.getName() + ".tmp." + android.os.Process.myPid()
                + "." + Thread.currentThread().getId() + "." + System.nanoTime())
                : new File(target.getPath() + ".tmp." + android.os.Process.myPid()
                + "." + Thread.currentThread().getId() + "." + System.nanoTime());
        try {
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(b);
                try {
                    fos.getFD().sync();
                } catch (IOException ignored) {
                }
            }
            if (!tmp.renameTo(target)) {
                // 某些文件系统不支持 rename 覆盖，再尝试一次先删后改名
                if (target.exists() && !target.delete()) {
                    throw new IOException("cannot replace " + target);
                }
                if (!tmp.renameTo(target)) {
                    throw new IOException("cannot rename " + tmp + " to " + target);
                }
            }
        } catch (IOException ioe) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            throw new RuntimeException(ioe);
        }
    }
    /**
     * 处理write相关逻辑。
     */
    public static void writeAtomic(String path, String s){
        writeAtomic(path, s.getBytes(StandardCharsets.UTF_8));
    }
    /**
     * 读取Bytes相关内容。
     */
    public static byte[] readBytes(String path){
        File mFile = new File(path);
        if(!mFile.exists() || !mFile.isFile()){
            return null;
        }
        try (java.io.FileInputStream fis = new java.io.FileInputStream(mFile)) {
            return DataUtils.readAllBytes(fis);
        }catch (IOException ioe){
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
     * 判断PathWriteable相关状态。
     */
    public static boolean isPathWriteable(String path){
        File file = new File(path);
        if (file.isFile()){
            return false;
        }else if (!file.exists()){
            return file.mkdirs();
        }
        File testFile = new File(file,".write.checker");
        if (testFile.exists()){
            return testFile.delete();
        }
        try {
            if (!testFile.createNewFile())return false;
            return testFile.delete();
        } catch (IOException e) {
            return false;
        }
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
        if (files == null) return !file.exists();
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
        if (parent != null && !parent.exists()){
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
            try (java.io.FileInputStream fis = new java.io.FileInputStream(fromFile);
                 FileOutputStream fos = new FileOutputStream(toFile)) {
                byte[] b = new byte[8192];
                int len;
                while ((len = fis.read(b)) != -1){
                    fos.write(b,0,len);
                }
            }catch (IOException ignored){ }
        }
    }

}
