package io.github.libxposed.api;

import android.util.Log;

import java.lang.reflect.Executable;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import fpa.hook.FPAHook;

public class L101BImpl implements XposedInterface.HookBuilder {
    private int priority = 50;
    private Executable origin;
    private final String modulePackageName;
    private XposedInterface.ExceptionMode exceptionMode = XposedInterface.ExceptionMode.DEFAULT;
    public L101BImpl(Executable origin, String modulePackageName) {
        this.origin = origin;
        this.modulePackageName = modulePackageName;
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
    public XposedInterface.HookHandle intercept(XposedInterface.Hooker hooker) {
        XposedInterface.ExceptionMode mode = exceptionMode == XposedInterface.ExceptionMode.DEFAULT
                ? XposedInterface.ExceptionMode.PROTECTIVE
                : exceptionMode;
        FPAHook.FPAUnhook unhook = FPAHook.doHook(origin, priority, param -> {
            ChainImpl chain = new ChainImpl(param);
            try {
                Object result = hooker.intercept(chain);
                param.setResult(result);
            } catch (Throwable throwable) {
                if (mode == XposedInterface.ExceptionMode.PASSTHROUGH) {
                    throw throwable;
                }
                FPAHook.logModule0(modulePackageName, "XP101", Log.getStackTraceString(throwable));
                if (!chain.proceedCalled) {
                    try {
                        param.proceed();
                    } catch (Throwable proceedThrowable) {
                        param.setThrowable(proceedThrowable);
                    }
                }
            }
        });
        return new XposedInterface.HookHandle() {
            private boolean unhooked;

            @Override
            public Executable getExecutable() {
                return origin;
            }

            @Override
            public void unhook() {
                if (!unhooked) {
                    unhooked = true;
                    unhook.unhook();
                }
            }
        };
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
