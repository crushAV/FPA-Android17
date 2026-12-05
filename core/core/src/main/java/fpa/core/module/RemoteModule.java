package fpa.core.module;

/**
 * 负责RemoteModule相关逻辑。
 */
public class RemoteModule {
    public String packageName;
    public String apkPath;
    public int useApiLevel;

    /**
     * 处理toString相关逻辑。
     */
    @Override
    public String toString() {
        return "RemoteModule{" +
                "packageName='" + packageName + '\'' +
                ", apkPath='" + apkPath + '\'' +
                ", useApiLevel=" + useApiLevel +
                '}';
    }
}
