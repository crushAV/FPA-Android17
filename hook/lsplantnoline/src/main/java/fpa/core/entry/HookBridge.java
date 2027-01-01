package fpa.core.entry;

import android.util.Log;

import java.lang.reflect.Executable;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import fpa.hook.FPAHook;
import fpa.hook.FPAHookDispatcher;

/**
 * HookBridge 桥接类，负责连接不同层级的调用逻辑。
 */
public class HookBridge {
    private static final Map<Executable, HookCallback> hookMap = new ConcurrentHashMap<>();
    /**
     * 负责HookApi相关逻辑。
     */
    public static class HookApi extends FPAHook{
        /**
         * 处理hook相关逻辑。
         */
        @Override
        public boolean hook(Member executable) {
            return NativeHookBridge.hookMethod((Executable) executable, HookCallback.class);
        }

        /**
         * 处理deopt相关逻辑。
         */
        @Override
        public void deopt(Member executable) throws UnsupportedOperationException {
            NativeHookBridge.deopt((Executable) executable);
        }

        /**
         * 处理invoke相关逻辑。
         */
        @Override
        public Object invoke(Member member, Object this0, Object... args) throws InvocationTargetException, IllegalArgumentException, IllegalAccessException {
            HookCallback callback = hookMap.get(member);
            if (callback == null){
                return NativeHookBridge.nativeInvoke((Executable) member, this0, args);
            }else {
                return NativeHookBridge.nativeInvoke(callback.backup, this0, args);
            }
        }
    }

    /**
     * 负责HookCallback相关逻辑。
     */
    public static class HookCallback {
        private final boolean isStatic;
        private final Class<?> returnType;
        private final Executable target;
        public Executable backup;
        /**
         * 初始化HookCallback实例。
         */
        public HookCallback(Executable executable){
            hookMap.put(executable, this);
            this.target = executable;
            this.isStatic = Modifier.isStatic(executable.getModifiers());

            if (executable instanceof Method){
                Method method = (Method) executable;
                this.returnType = method.getReturnType();
            }else {
                this.returnType = null;
            }
        }
        /**
         * 处理callback相关逻辑。
         */
        public Object callback(Object[] args) throws Throwable{
            Object[] replaceResult = new Object[2];
            boolean[] originalCalled = new boolean[1];
            FPAHook.FPAParam param = new FPAHook.FPAParam() {
                /**
                 * 获取Result相关信息。
                 */
                @Override
                public Object getResult() {
                    return replaceResult[0];
                }

                /**
                 * 设置Result相关状态。
                 */
                @Override
                public void setResult(Object result) {
                    markResolved();
                    replaceResult[0] = result;
                    if (!originalCalled[0]) {
                        setSkipped(true);
                    }
                    replaceResult[1] = null;
                }

                /**
                 * 设置Throwable相关状态。
                 */
                @Override
                public void setThrowable(Throwable throwable) {
                    markResolved();
                    replaceResult[1] = throwable;
                    if (!originalCalled[0] && throwable != null) {
                        setSkipped(true);
                    }
                }

                /**
                 * 获取Throwable相关信息。
                 */
                @Override
                public Throwable getThrowable() {
                    return (Throwable) replaceResult[1];
                }

                /**
                 * 处理invokeOriginalMethod相关逻辑。
                 */
                @Override
                protected Object invokeOriginalMethod() throws Throwable {
                    originalCalled[0] = true;
                    setSkipped(false);
                    try {
                        Object result = NativeHookBridge.nativeInvoke(backup, this0, args);
                        replaceResult[0] = result;
                        replaceResult[1] = null;
                        return result;
                    } catch (InvocationTargetException targetException) {
                        Throwable throwable = targetException.getTargetException();
                        replaceResult[1] = throwable;
                        throw throwable;
                    }
                }
            };

            param.member = target;
            param.target = target;

            if (isStatic){
                param.this0 = null;
                param.args = args;
            }else {
                param.this0 = args[0];
                param.args = new Object[args.length - 1];
                for (int i = 0; i < args.length - 1; i++) {
                    param.args[i] = args[i + 1];
                }
            }

            FPAHookDispatcher.dispatch(param);
            if (!originalCalled[0] && !param.isResolved() && !param.isSkipped() && param.getThrowable() == null) {
                param.proceed();
            }

            if (param.getThrowable() != null){
                throw param.getThrowable();
            }else {
                return param.getResult();
            }
        }
    }
}
