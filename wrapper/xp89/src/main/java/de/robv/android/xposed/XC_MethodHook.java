package de.robv.android.xposed;

import java.lang.reflect.Member;

import de.robv.android.xposed.callbacks.IXUnhook;
import fpa.hook.FPAHook;

public abstract class XC_MethodHook{
    public static final int PRIORITY_DEFAULT = 50;
    public static final int PRIORITY_HIGHEST = 100;


    @SuppressWarnings("deprecation")
    public XC_MethodHook() {
        super();
    }



    public int priority = 0;

    public XC_MethodHook(int priority) {
        this.priority = priority;
    }

    public void beforeHookedMethod(MethodHookParam param) throws Throwable {
    }

    public void afterHookedMethod(MethodHookParam param) throws Throwable {
    }

    public static final class MethodHookParam{
        private final FPAHook.FPAParam param;
        public MethodHookParam(FPAHook.FPAParam param) {
            this.param = param;
            method = param.member;
            thisObject = param.this0;
            args = param.args;
        }
        public Member method;
        public Object thisObject;
        public Object[] args;

        public Object getResult() {
            return param.getResult();
        }
        public void setResult(Object result) {
            param.setResult(result);
        }
        public Throwable getThrowable() {
            return param.getThrowable();
        }
        public boolean hasThrowable() {
            return param.getThrowable() != null;
        }
        public void setThrowable(Throwable throwable) {
            param.setThrowable(throwable);
        }
        public Object getResultOrThrowable() throws Throwable {
            if (param.getThrowable() != null) {
                throw param.getThrowable();
            }
            return param.getResult();
        }
    }

    public class Unhook implements IXUnhook<XC_MethodHook> {
        private final FPAHook.FPAUnhook hookMethod;

        public Unhook(FPAHook.FPAUnhook hookMethod) {
            this.hookMethod = hookMethod;
        }

        public Member getHookedMethod() {
            return hookMethod.getTarget();
        }

        @Override
        public XC_MethodHook getCallback() {
            return XC_MethodHook.this;
        }

        @SuppressWarnings("deprecation")
        @Override
        public void unhook() {
            hookMethod.unhook();
        }

    }
}
