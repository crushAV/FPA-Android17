package io.github.libxposed.api;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.util.Objects;

import fpa.core.InvokeHelper;
import fpa.hook.FPAHook;

public class CInvokerImpl<T> implements XposedInterface.CtorInvoker<T> {
	private Type type = Type.ORIGIN;
	private final Constructor<T> constructor;

	public CInvokerImpl(Constructor<T> constructor) {
		this.constructor = Objects.requireNonNull(constructor, "constructor");
	}

	@Override
	public CInvokerImpl<T> setType(Type type) {
		this.type = type;
		return this;
	}

	@Override
	public Object invoke(Object thisObject, Object... args) throws InvocationTargetException, IllegalArgumentException, IllegalAccessException {
		return FPAHook.invoke0(constructor, thisObject, args);
	}

	@Override
	public Object invokeSpecial(Object thisObject, Object... args) throws InvocationTargetException, IllegalArgumentException, IllegalAccessException {
		return new InvokeHelper(constructor).invokeSpecial(thisObject, args);
	}

	@Override
	public T newInstance(Object... args) throws InvocationTargetException, IllegalArgumentException, IllegalAccessException, InstantiationException {
		return constructor.newInstance(args);
	}

	@Override
	public <U> U newInstanceSpecial(Class<U> subClass, Object... args) throws InvocationTargetException, IllegalArgumentException, IllegalAccessException, InstantiationException {
		throw new UnsupportedOperationException("newInstanceSpecial is not supported yet");
	}
}
