package cc.hicore.xp102;

import java.lang.reflect.Executable;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import android.util.Log;

import fpa.hook.FPAHook;
import io.github.libxposed.api.XposedInterface;

public class L102BImpl implements XposedInterface.HookBuilder {
    private final Executable origin;
    private final String modulePackageName;
    private final ModuleHookManager hookManager;
    private int priority = XposedInterface.PRIORITY_DEFAULT;
    private XposedInterface.ExceptionMode exceptionMode = XposedInterface.ExceptionMode.DEFAULT;
    private String id;

    public L102BImpl(Executable origin, String modulePackageName, ModuleHookManager hookManager) {
        this.origin = origin;
        this.modulePackageName = modulePackageName;
        this.hookManager = hookManager;
    }

    @Override
    public XposedInterface.HookBuilder setPriority(int priority) {
        this.priority = priority;
        return this;
    }

    @Override
    public XposedInterface.HookBuilder setExceptionMode(XposedInterface.ExceptionMode mode) {
        this.exceptionMode = mode;
        return this;
    }

    @Override
    public XposedInterface.HookBuilder setId(String id) {
        this.id = id;
        return this;
    }

    @Override
    public XposedInterface.HookHandle intercept(XposedInterface.Hooker hooker) {
        if (hooker == null) {
            throw new IllegalArgumentException("hooker cannot be null");
        }

        if (id != null && hookManager != null) {
            HookHandleImpl existing = hookManager.findById(origin, id);
            if (existing != null) {
                HookHandleImpl handle = createHandle(hooker);
                existing.unhook();
                return handle;
            }
        }

        return createHandle(hooker);
    }

    private HookHandleImpl createHandle(XposedInterface.Hooker hooker) {
        XposedInterface.ExceptionMode mode = resolveExceptionMode();
        FPAHook.FPAUnhook unhook = FPAHook.doHook(origin, priority, param -> {
            ChainImpl chain = new ChainImpl(param);
            invokeHooker(hooker, chain, mode);
        });

        if (unhook == null) {
            throw new IllegalStateException("Hook failed for: " + origin);
        }

        HookHandleImpl handle = new HookHandleImpl(origin, id, priority, exceptionMode,
                modulePackageName, unhook, hookManager);

        if (hookManager != null) {
            hookManager.register(origin, id, handle);
        }

        return handle;
    }

    private XposedInterface.ExceptionMode resolveExceptionMode() {
        return exceptionMode == XposedInterface.ExceptionMode.DEFAULT
                ? XposedInterface.ExceptionMode.PROTECTIVE
                : exceptionMode;
    }

    private void invokeHooker(XposedInterface.Hooker hooker, ChainImpl chain,
                              XposedInterface.ExceptionMode mode) throws Throwable {
        try {
            Object result = hooker.intercept(chain);
            chain.param.setResult(result);
        } catch (Throwable throwable) {
            if (mode == XposedInterface.ExceptionMode.PASSTHROUGH) {
                throw throwable;
            }
            FPAHook.logModule0(modulePackageName, "XP102", Log.getStackTraceString(throwable));
            if (!chain.proceedCalled) {
                try {
                    chain.param.proceed();
                } catch (Throwable proceedThrowable) {
                    chain.param.setThrowable(proceedThrowable);
                }
            }
        }
    }

    public class ChainImpl implements XposedInterface.Chain {
        private final FPAHook.FPAParam param;
        private Object thisObject;
        private Object[] args;
        private boolean proceedCalled = false;

        public ChainImpl(FPAHook.FPAParam param) {
            this.param = param;
            this.thisObject = param.this0;
            this.args = param.args;
        }

        @Override
        public Executable getExecutable() {
            return origin;
        }

        @Override
        public Object getThisObject() {
            return thisObject;
        }

        @Override
        public List<Object> getArgs() {
            return args == null ? Collections.emptyList() : Collections.unmodifiableList(Arrays.asList(args));
        }

        @Override
        public Object getArg(int index) throws IndexOutOfBoundsException, ClassCastException {
            return args[index];
        }

        @Override
        public Object proceed() throws Throwable {
            proceedCalled = true;
            param.this0 = thisObject;
            param.args = args;
            return param.proceed();
        }

        @Override
        public Object proceed(Object[] args) throws Throwable {
            this.args = args;
            return proceed();
        }

        @Override
        public Object proceedWith(Object thisObject) throws Throwable {
            this.thisObject = thisObject;
            return proceed();
        }

        @Override
        public Object proceedWith(Object thisObject, Object[] args) throws Throwable {
            this.thisObject = thisObject;
            this.args = args;
            return proceed();
        }
    }
}
