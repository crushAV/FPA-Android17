package fpa.core.entry;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Member;

import fpa.hook.FPAHook;
import fpa.hook.FPAHookDispatcher;
import top.canyie.pine.Pine;
import top.canyie.pine.callback.MethodHook;

/**
 * PineBridge 桥接类，负责连接不同层级的调用逻辑。
 */
public class PineBridge extends FPAHook{
    /**
     * 处理hook相关逻辑。
     */
    @Override
    public boolean hook(Member executable) {

        Pine.hook(executable, new MethodHook() {
            /**
             * 处理beforeCall相关逻辑。
             */
            @Override
            public void beforeCall(Pine.CallFrame callFrame) throws Throwable {
                boolean[] originalCalled = new boolean[1];
                FPAHook.FPAParam param = new FPAHook.FPAParam() {
                    /**
                     * 获取Result相关信息。
                     */
                    @Override
                    public Object getResult() {
                        return callFrame.getResult();
                    }

                    /**
                     * 设置Result相关状态。
                     */
                    @Override
                    public void setResult(Object result) {
                        markResolved();
                        callFrame.setResult(result);
                        if (!originalCalled[0]) {
                            setSkipped(true);
                        }
                    }

                    /**
                     * 设置Throwable相关状态。
                     */
                    @Override
                    public void setThrowable(Throwable throwable) {
                        markResolved();
                        callFrame.setThrowable(throwable);
                        if (!originalCalled[0] && throwable != null) {
                            setSkipped(true);
                        }
                    }

                    /**
                     * 获取Throwable相关信息。
                     */
                    @Override
                    public Throwable getThrowable() {
                        return callFrame.getThrowable();
                    }

                    /**
                     * 处理invokeOriginalMethod相关逻辑。
                     */
                    @Override
                    protected Object invokeOriginalMethod() throws Throwable {
                        originalCalled[0] = true;
                        setSkipped(false);
                        try {
                            Object result = callFrame.invokeOriginalMethod();
                            callFrame.setResult(result);
                            callFrame.setThrowable(null);
                            return result;
                        } catch (InvocationTargetException targetException) {
                            Throwable throwable = targetException.getTargetException();
                            callFrame.setThrowable(throwable);
                            throw throwable;
                        }
                    }
                };

                param.args = callFrame.args;
                param.this0 = callFrame.thisObject;
                param.member = callFrame.method;
                param.target = executable;

                FPAHookDispatcher.dispatch(param);
                if (!originalCalled[0] && !param.isResolved() && !param.isSkipped() && param.getThrowable() == null) {
                    param.proceed();
                }

                if (param.getThrowable() != null) {
                    throw param.getThrowable();
                }
            }

            /**
             * 处理afterCall相关逻辑。
             */
            @Override
            public void afterCall(Pine.CallFrame callFrame) {
            }
        });
        return true;
    }

    /**
     * 处理deopt相关逻辑。
     */
    @Override
    public void deopt(Member executable) throws UnsupportedOperationException {
        Pine.decompile(executable, true);
    }

    /**
     * 处理invoke相关逻辑。
     */
    @Override
    public Object invoke(Member member, Object this0, Object... args) throws InvocationTargetException, IllegalArgumentException, IllegalAccessException {
        return Pine.invokeOriginalMethod(member, this0, args);
    }
}
