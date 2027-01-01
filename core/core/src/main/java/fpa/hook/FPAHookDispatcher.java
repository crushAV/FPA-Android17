package fpa.hook;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Member;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 负责FPAHookDispatcher相关逻辑。
 */
public class FPAHookDispatcher {
    /**
     * 负责DispatchParam相关逻辑。
     */
    public static class DispatchParam{
        public int priority;

        public FPAHook.FPACallback callback;
    }
    protected static final ConcurrentHashMap<Member, ArrayList<DispatchParam>> dispatchMap = new ConcurrentHashMap<>();

    /**
     * 处理sortAndAdd相关逻辑。
     */
    public static void sortAndAdd(Member target, DispatchParam dispatchParam){

        ArrayList<DispatchParam> list = dispatchMap.computeIfAbsent(target, k -> new ArrayList<>());
        synchronized (list){
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i).priority < dispatchParam.priority) {
                    list.add(i, dispatchParam);
                    return;
                }
            }
            list.add(dispatchParam);
        }
    }
    /**
     * 移除Param相关内容。
     */
    public static void removeParam(Member target, DispatchParam dispatchParam){
        ArrayList<DispatchParam> list = dispatchMap.get(target);
        if (list != null) {
            synchronized (list){
                list.remove(dispatchParam);
            }
        }
    }

    /**
     * 处理invoke相关逻辑。
     */
    public static Object invoke(Member member, int maxPriority, Object this0, Object... args) throws InvocationTargetException, IllegalArgumentException, IllegalAccessException {
        ArrayList<DispatchParam> list = dispatchMap.get(member);
        if (list == null) {
            return FPAHook.invoke0(member, this0, args);
        }

        ArrayList<DispatchParam> callbacks = new ArrayList<>();
        synchronized (list) {
            for (DispatchParam dispatchParam : list) {
                if (dispatchParam.priority <= maxPriority) {
                    callbacks.add(dispatchParam);
                }
            }
        }
        if (callbacks.isEmpty()) {
            return FPAHook.invoke0(member, this0, args);
        }

        FPAHook.FPAParam param = new InvokeParam(member, this0, args);
        try {
            return dispatchInternal(param, callbacks, 0);
        } catch (InvocationTargetException | IllegalArgumentException | IllegalAccessException exception) {
            throw exception;
        } catch (Throwable throwable) {
            throw new InvocationTargetException(throwable);
        }
    }

    /**
     * 处理dispatch相关逻辑。
     */
    public static void dispatch(FPAHook.FPAParam param) throws Throwable {
        ArrayList<DispatchParam> list = dispatchMap.get(param.target);
        if (list != null) {
            ArrayList<DispatchParam> mirrorList;
            synchronized (list){
                mirrorList = new ArrayList<>(list);
            }
            dispatchInternal(param, mirrorList, 0);
        }
    }

    /**
     * 处理dispatchInternal相关逻辑。
     */
    private static Object dispatchInternal(FPAHook.FPAParam param, List<DispatchParam> callbacks, int index) throws Throwable {
        if (index >= callbacks.size()) {
            param.markResolved();
            return param.invokeOriginalMethod();
        }

        FPAHook.FPAParam.ProceedImpl previous = param.replaceProceedImpl(() -> dispatchInternal(param, callbacks, index + 1));
        try {
            callbacks.get(index).callback.onHook(param);
        } finally {
            param.replaceProceedImpl(previous);
        }

        if (!param.isResolved() && !param.isSkipped() && param.getThrowable() == null) {
            return dispatchInternal(param, callbacks, index + 1);
        }
        if (param.getThrowable() != null) {
            throw param.getThrowable();
        }
        return param.getResult();
    }

    /**
     * 负责InvokeParam相关逻辑。
     */
    private static class InvokeParam extends FPAHook.FPAParam {
        private Object result;
        private Throwable throwable;

        private InvokeParam(Member member, Object this0, Object[] args) {
            this.member = member;
            this.target = member;
            this.this0 = this0;
            this.args = args;
        }

        @Override
        public Object getResult() {
            return result;
        }

        @Override
        public void setResult(Object result) {
            this.result = result;
            setSkipped(true);
            markResolved();
        }

        @Override
        public void setThrowable(Throwable throwable) {
            this.throwable = throwable;
            markResolved();
        }

        @Override
        public Throwable getThrowable() {
            return throwable;
        }

        @Override
        protected Object invokeOriginalMethod() throws Throwable {
            Object value = FPAHook.invoke0(member, this0, args);
            this.result = value;
            return value;
        }
    }
}
