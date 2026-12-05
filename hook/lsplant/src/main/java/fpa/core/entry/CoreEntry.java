package fpa.core.entry;

import java.io.File;

import fpa.hook.FPAHelper;
import fpa.hook.FPAHook;

/**
 * CoreEntry 入口类，负责初始化或启动流程。
 */
public class CoreEntry {
    /**
     * 处理InitHookCore相关逻辑。
     */
    public static void InitHookCore() throws Exception {
        String path = FPAHelper.extractSo("hook_core.so");
        System.load(path);
        NativeHookBridge.disableProfileSaver();
        new File(path).delete();
        FPAHook.setFPAHook(new HookBridge.HookApi());
    }
}
