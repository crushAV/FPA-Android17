package fpa.core.module;

import java.util.List;

/**
 * 定义IModuleProvider相关能力约束。
 */
public interface IModuleProvider {
    /**
     * 获取Modules相关信息。
     */
    List<RemoteModule> getModules();
}
