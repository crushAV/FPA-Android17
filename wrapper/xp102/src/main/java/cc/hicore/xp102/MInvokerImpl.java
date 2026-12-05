package cc.hicore.xp102;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import fpa.core.InvokeHelper;
import fpa.hook.FPAHook;
import io.github.libxposed.api.XposedInterface;

public class MInvokerImpl implements XposedInterface.Invoker<MInvokerImpl, Method> {
    private XposedInterface.Invoker.Type type = XposedInterface.Invoker.Type.Chain.FULL;
    private final Method executable;

    public MInvokerImpl(Method executable) {
        this.executable = executable;
    }

    @Override
    public MInvokerImpl setType(XposedInterface.Invoker.Type type) {
        this.type = type;
        return this;
    }

    @Override
    public Object invoke(Object thisObject, Object... args) throws InvocationTargetException, IllegalAccessException {
        if (type instanceof XposedInterface.Invoker.Type.Chain chainType) {
            return FPAHook.invoke0(executable, chainType.maxPriority(), thisObject, args);
        }
        return FPAHook.invoke0(executable, thisObject, args);
    }

    @Override
    public Object invokeSpecial(Object thisObject, Object... args) throws InvocationTargetException, IllegalAccessException {
        return new InvokeHelper(executable).invokeSpecial(thisObject, args);
    }
}
