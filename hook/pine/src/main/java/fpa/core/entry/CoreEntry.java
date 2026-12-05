package fpa.core.entry;

import java.io.File;

import fpa.hook.FPAHelper;
import fpa.hook.FPAHook;
import top.canyie.pine.Pine;
import top.canyie.pine.PineConfig;

/**
 * CoreEntry 入口类，负责初始化或启动流程。
 */
public class CoreEntry {
    /**
     * 处理InitHookCore相关逻辑。
     */
    public static void InitHookCore() throws Exception {

        PineConfig.libLoader = () -> {
            try {
                String path = FPAHelper.extractSo("hook_core.so");
                System.load(path);
                new File(path).delete();
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        };

        FPAHook.setFPAHook(new PineBridge());
        Pine.disableProfileSaver();
        Pine.setJitCompilationAllowed(false);
    }
}
