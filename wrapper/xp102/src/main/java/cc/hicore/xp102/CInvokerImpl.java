package cc.hicore.xp102;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;

import fpa.core.InvokeHelper;
import fpa.hook.FPAHook;
import io.github.libxposed.api.XposedInterface;

public class CInvokerImpl<T> implements XposedInterface.CtorInvoker<T> {
	private XposedInterface.Invoker.Type type = XposedInterface.Invoker.Type.Chain.FULL;
	private final Constructor<T> constructor;

	public CInvokerImpl(Constructor<T> constructor) {
		this.constructor = constructor;
	}

	@Override
	public CInvokerImpl<T> setType(XposedInterface.Invoker.Type type) {
		this.type = type;
		return this;
	}

	@Override
	public Object invoke(Object thisObject, Object... args) throws InvocationTargetException, IllegalAccessException {
		if (type instanceof XposedInterface.Invoker.Type.Chain chainType) {
			return FPAHook.invoke0(constructor, chainType.maxPriority(), thisObject, args);
		}
		return FPAHook.invoke0(constructor, thisObject, args);
	}

	@Override
	public Object invokeSpecial(Object thisObject, Object... args) throws InvocationTargetException, IllegalAccessException {
		return new InvokeHelper(constructor).invokeSpecial(thisObject, args);
	}

	@Override
	public T newInstance(Object... args) throws InvocationTargetException, IllegalAccessException, InstantiationException {
		return constructor.newInstance(args);
	}

	@Override
	public <U> U newInstanceSpecial(Class<U> subClass, Object... args) throws InvocationTargetException, IllegalAccessException, InstantiationException {
		throw new UnsupportedOperationException("newInstanceSpecial is not supported yet");
	}
}
