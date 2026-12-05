package fpa.core.wrapper;

/**
 * 定义WrapperBridge相关能力约束。
 */
public interface WrapperBridge {
    /**
     * 处理postInit相关逻辑。
     */
    void postInit();
    /**
     * 加载Module相关内容。
     */
    void loadModule(String apkPath);
}
