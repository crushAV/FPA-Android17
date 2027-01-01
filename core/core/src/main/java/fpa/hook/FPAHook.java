package fpa.hook;

import android.util.Log;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Member;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * FPAHook Hook 实现，负责相关拦截与分发逻辑。
 */
public abstract class FPAHook {
    private static final String FRAMEWORK_LOG_MODULE = "_framework";
    /**
     * 处理hook相关逻辑。
     */
    public abstract boolean hook(Member executable);
    /**
     * 处理deopt相关逻辑。
     */
    public abstract void deopt(Member executable) throws UnsupportedOperationException;
    /**
     * 处理invoke相关逻辑。
     */
    public abstract Object invoke(Member member, Object this0, Object... args) throws InvocationTargetException, IllegalArgumentException, IllegalAccessException;
    private static FPAHook sFPAHook;
    private static final Set<Member> hookedMethods = ConcurrentHashMap.newKeySet();

    /**
     * 处理doHook相关逻辑。
     */
    public static FPAUnhook doHook(Member member, int priority, FPACallback callback) {
        FPAHookDispatcher.DispatchParam param = new FPAHookDispatcher.DispatchParam();
        param.priority = priority;
        param.callback = callback;
        if (doHook0(member)) {
            FPAHookDispatcher.sortAndAdd(member, param);
            return new FPAUnhook() {
                /**
                 * 处理unhook相关逻辑。
                 */
                @Override
                public void unhook() {
                    FPAHookDispatcher.removeParam(member, param);
                }

                /**
                 * 获取Target相关信息。
                 */
                @Override
                public Member getTarget() {
                    return member;
                }
            };
        }else {
            FPAHook.log0("FPAHook", "doHook failed: " + member);
            return null;
        }

    }
    /**
     * 处理doHook0相关逻辑。
     */
    private static synchronized boolean doHook0(Member executable) {
        if (sFPAHook == null) {
            return false;
        }
        if (hookedMethods.contains(executable)) {
            return true;
        }
        if (sFPAHook.hook(executable)) {
            hookedMethods.add(executable);
            return true;
        }
        return false;
    }
    /**
     * 处理invoke0相关逻辑。
     */
    public static Object invoke0(Member member, Object this0, Object... args) throws InvocationTargetException, IllegalArgumentException, IllegalAccessException {
        if (sFPAHook == null) {
            throw new UnsupportedOperationException("hook core is not ready");
        }
        return sFPAHook.invoke(member, this0, args);
    }

    /**
     * 处理invoke0相关逻辑。
     */
    public static Object invoke0(Member member, int maxPriority, Object this0, Object... args) throws InvocationTargetException, IllegalArgumentException, IllegalAccessException {
        if (sFPAHook == null) {
            throw new UnsupportedOperationException("hook core is not ready");
        }
        return FPAHookDispatcher.invoke(member, maxPriority, this0, args);
    }
    /**
     * 处理deopt0相关逻辑。
     */
    public static void deopt0(Member executable) throws UnsupportedOperationException {
        if (sFPAHook == null) {
            throw new UnsupportedOperationException("hook core is not ready");
        }
        sFPAHook.deopt(executable);
    }
    /**
     * 设置FPAHook相关状态。
     */
    public static void setFPAHook(FPAHook hook) {
        sFPAHook = hook;
    }

    /**
     * 处理normalizeLogModulePackage相关逻辑。
     */
    public static String normalizeLogModulePackage(String modulePackageName) {
        if (modulePackageName == null || modulePackageName.trim().isEmpty()) {
            return FRAMEWORK_LOG_MODULE;
        }
        return modulePackageName.trim();
    }

    /**
     * 处理log0相关逻辑。
     */
    public static void log0(String tag, String msg) {
        logModule0(null, tag, msg);
    }

    /**
     * 处理logModule0相关逻辑。
     */
    public static void logModule0(String modulePackageName, String tag, String msg) {
        Log.i("FPA", "FPA LOG: " + tag + " -> " + msg);
        LogSupport.writeLine(normalizeLogModulePackage(modulePackageName), tag + " -> " + msg);
    }
    /**
     * 定义FPACallback相关能力约束。
     */
    public interface FPACallback{
        /**
         * 处理onHook相关回调。
         */
        void onHook(FPAParam param) throws Throwable;
    }
    /**
     * 负责FPAUnhook相关逻辑。
     */
    public abstract static class FPAUnhook {
        /**
         * 处理unhook相关逻辑。
         */
        abstract public void unhook();
        /**
         * 获取Target相关信息。
         */
        abstract public Member getTarget();
    }
    /**
     * 负责FPAParam相关逻辑。
     */
    public abstract static class FPAParam {
        private ProceedImpl proceedImpl;
        private boolean skipped;
        private boolean resolved;

        /**
         * 获取Result相关信息。
         */
        abstract public Object getResult();
        /**
         * 设置Result相关状态。
         */
        abstract public void setResult(Object result);
        /**
         * 设置Throwable相关状态。
         */
        abstract public void setThrowable(Throwable throwable);
        /**
         * 获取Throwable相关信息。
         */
        abstract public Throwable getThrowable();
        /**
         * 处理invokeOriginalMethod相关逻辑。
         */
        protected abstract Object invokeOriginalMethod() throws Throwable;

        public Object this0;
        public Object[] args;
        public Member member;
        public Member target;

        public Object[] context;

        /**
         * 处理proceed相关逻辑。
         */
        public final Object proceed() throws Throwable {
            resolved = true;
            if (proceedImpl == null) {
                return invokeOriginalMethod();
            }
            return proceedImpl.proceed();
        }

        /**
         * 判断Skipped相关状态。
         */
        public final boolean isSkipped() {
            return skipped;
        }

        /**
         * 设置Skipped相关状态。
         */
        protected final void setSkipped(boolean skipped) {
            this.skipped = skipped;
        }

        /**
         * 处理markResolved相关逻辑。
         */
        protected final void markResolved() {
            resolved = true;
        }

        /**
         * 判断Resolved相关状态。
         */
        public final boolean isResolved() {
            return resolved;
        }

        /**
         * 处理replaceProceedImpl相关逻辑。
         */
        final ProceedImpl replaceProceedImpl(ProceedImpl next) {
            ProceedImpl previous = proceedImpl;
            proceedImpl = next;
            return previous;
        }

        /**
         * 定义ProceedImpl相关能力约束。
         */
        interface ProceedImpl {
            /**
             * 处理proceed相关逻辑。
             */
            Object proceed() throws Throwable;
        }
    }
}
