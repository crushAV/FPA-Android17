package fpa.hook;

import android.os.Environment;
import android.text.TextUtils;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;

/**
 * 负责LogSupport相关逻辑。
 */
public class LogSupport {
    private static final long MAX_LOG_FILE_SIZE = 16L * 1024L * 1024L;
    private static final SimpleDateFormat format = new SimpleDateFormat("'['yyyy-MM-dd'T'HH:mm:ss.SSS']'");
    /**
     * 写入Line相关内容。
     */
    public static synchronized void writeLine(String line){
        writeLine(null, line);
    }

    /**
     * 写入Line相关内容。
     */
    public static synchronized void writeLine(String modulePackageName, String line){
        try {
            String newLine = format.format(System.currentTimeMillis()) + " " + line + "\n";
            File file = getLogFile(modulePackageName, newLine.getBytes().length);
            if (file != null){
                FileOutputStream fos = new FileOutputStream(file, true);
                fos.write(newLine.getBytes());
                fos.close();
            }
        }catch (Throwable t){
            t.printStackTrace();
        }

    }

    /**
     * 获取LogFile相关信息。
     */
    private static File getLogFile(String modulePackageName, int appendSize){
        if (TextUtils.isEmpty(AppEnv.packageName)) {
            return null;
        }
        File storageRoot = Environment.getExternalStorageDirectory();
        if (storageRoot == null) {
            return null;
        }
        String normalizedModule = FPAHook.normalizeLogModulePackage(modulePackageName);
        File logDir = new File(storageRoot, "Android/media/" + AppEnv.packageName + "/.logs/" + normalizedModule);
        if (!logDir.exists() && !logDir.mkdirs()) {
            return null;
        }
        for (int index = 0; index < Integer.MAX_VALUE; index++) {
            File candidate = new File(logDir, index == 0 ? "logs.log" : "logs_" + index + ".log");
            if (!candidate.exists()) {
                return candidate;
            }
            if (candidate.length() + appendSize <= MAX_LOG_FILE_SIZE) {
                return candidate;
            }
        }
        return null;
    }
}
