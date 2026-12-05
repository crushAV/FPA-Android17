package fun.itf;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Member;

public abstract class FPAHook {
    public abstract FPAUnhook hook(Member executable, int priority, FPACallback callback);
    public abstract void deopt(Member executable) throws UnsupportedOperationException;
    public abstract void invoke(Member member, Object this0, Object... args) throws InvocationTargetException, IllegalArgumentException, IllegalAccessException;
    public abstract void log(String msg);
    public abstract static class FPAUnhook {
        abstract public void unhook();
    }
    public interface FPACallback{
        void after();
        void before();
    }
    private static FPAHook sFPAHook;
    public static void setFPAHook(FPAHook hook) {
        sFPAHook = hook;
    }


    public static void dispatchBefore(FPAParam param) {

    }
    public static void dispatchAfter(FPAParam param) {

    }
    public abstract static class FPAParam {
        abstract public Object getResult();
        abstract public void setResult(Object result);
        abstract public void setThrowable(Throwable throwable);
        abstract public Throwable getThrowable();

        public Object this0;
        public Object[] args;
        public Member member;
    }
}
