package fun.fpa.utils;

import android.util.Log;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;

/**
 * 负责SimpleDetect相关逻辑。
 */
public class SimpleDetect {
    static {
        System.loadLibrary("fpa");
    }
    /**
     * 处理detect相关逻辑。
     */
    public static native boolean detect();
    /**
     * 处理doStat相关逻辑。
     */
    public static native void doStat(int ppid);
    /**
     * 处理deteteLogcat相关逻辑。
     */
    public static boolean deteteLogcat(){
        doStat(getParentPid());
        String logcat = getLogcatInfo();
        String[] lines = logcat.split("\n");
        for (String line : lines) {
            if (line.contains("audit(") &&
                    line.contains("{ getattr }") &&
                    (line.contains("tcontext=u:r:su:s0") || line.contains("tcontext=u:r:magisk:s0"))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 获取LogcatInfo相关信息。
     */
    private static String getLogcatInfo(){
        StringBuilder builder = new StringBuilder();
        try {
            Process proc = Runtime.getRuntime().exec("logcat -d");
            new Thread(()->{
                InputStream stream = proc.getInputStream();
                byte[] buffer = new byte[1024];
                int len;
                try {
                    while ((len = stream.read(buffer)) != -1){
                        builder.append(new String(buffer, 0, len));
                    }
                }catch (Exception e){}
            }).start();
            proc.waitFor();
        }catch (Exception e){}
        return builder.toString();

    }
    /**
     * 获取ParentPid相关信息。
     */
    private static int getParentPid() {
        int ppid = -1;
        int pid = android.os.Process.myPid(); // 当前进程 PID
        String path = "/proc/" + pid + "/status";

        try (BufferedReader reader = new BufferedReader(new FileReader(path))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("PPid:")) {
                    String[] parts = line.trim().split("\\s+");
                    if (parts.length >= 2) {
                        ppid = Integer.parseInt(parts[1]);
                        break;
                    }
                }
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
        return ppid;
    }
}
