package cc.hicore.xp102;

import java.lang.reflect.Executable;

import fpa.hook.FPAHook;
import io.github.libxposed.api.XposedInterface;

public class HookHandleImpl implements XposedInterface.HookHandle {
    private final Executable executable;
    private final String id;
    private final int priority;
    private final XposedInterface.ExceptionMode exceptionMode;
    private final String modulePackageName;
    private volatile FPAHook.FPAUnhook unhookRef;
    private volatile boolean valid = true;
    private final ModuleHookManager hookManager;

    public HookHandleImpl(Executable executable, String id, int priority,
                          XposedInterface.ExceptionMode exceptionMode,
                          String modulePackageName,
                          FPAHook.FPAUnhook unhook, ModuleHookManager hookManager) {
        this.executable = executable;
        this.id = id;
        this.priority = priority;
        this.exceptionMode = exceptionMode;
        this.modulePackageName = modulePackageName;
        this.unhookRef = unhook;
        this.hookManager = hookManager;
    }

    @Override
    public Executable getExecutable() {
        return executable;
    }

    @Override
    public String getId() {
        return id;
    }

    @Override
    public XposedInterface.HookHandle replaceHook(XposedInterface.Hooker newHooker) {
        if (!valid) {
            throw new IllegalStateException("Hook handle is no longer valid");
        }
        if (newHooker == null) {
            throw new IllegalArgumentException("hooker cannot be null");
        }

        L102BImpl builder = new L102BImpl(executable, modulePackageName, hookManager);
        builder.setPriority(priority);
        builder.setExceptionMode(exceptionMode);
        if (id != null) {
            builder.setId(id);
        }
        HookHandleImpl newHandle = (HookHandleImpl) builder.intercept(newHooker);

        this.unhook();

        return newHandle;
    }

    @Override
    public void unhook() {
        if (!valid) return;
        valid = false;
        FPAHook.FPAUnhook u = unhookRef;
        if (u != null) {
            unhookRef = null;
            u.unhook();
        }
        if (hookManager != null) {
            hookManager.unregister(this);
        }
    }
}
