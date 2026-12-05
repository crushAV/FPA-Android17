package fpa.core;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.WrongMethodTypeException;
import java.lang.reflect.Executable;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Objects;

/**
 * InvokeHelper 工具类，负责通用辅助逻辑。
 */
public final class InvokeHelper {
	private final Executable executable;

	/**
	 * 初始化InvokeHelper实例。
	 */
	public InvokeHelper(Executable executable) {
		this.executable = Objects.requireNonNull(executable, "executable");
	}

	/**
	 * 获取Executable相关信息。
	 */
	public Executable getExecutable() {
		return executable;
	}

	/**
	 * Invokes the special (non-virtual) method (or the constructor as a method) on a given object
	 * instance, similar to the functionality of {@code CallNonVirtual<type>Method} in JNI, which invokes
	 * an instance (nonstatic) method on a Java object. This method is useful when you need to call
	 * a specific method on an object, bypassing any overridden methods in subclasses and
	 * directly invoking the method defined in the specified class.
	 *
	 * <p>This method is useful when you need to call {@code super.xxx()} in a hooked constructor.</p>
	 *
	 * @param thisObject The {@code this} pointer
	 * @param args       The arguments used for the method call
	 * @return The result returned from the invoked method
	 * <p>For void methods and constructors, always returns {@code null}.</p>
	 * @see Method#invoke(Object, Object...)
	 */
	public Object invokeSpecial(Object thisObject, Object... args) throws InvocationTargetException, IllegalArgumentException, IllegalAccessException {
		return invokeSpecial(executable, thisObject, args);
	}

	/**
	 * 处理invokeSpecial相关逻辑。
	 */
	public static Object invokeSpecial(Executable executable, Object thisObject, Object... args) throws InvocationTargetException, IllegalArgumentException, IllegalAccessException {
		Objects.requireNonNull(executable, "executable");
		Objects.requireNonNull(thisObject, "thisObject");

		if (Modifier.isStatic(executable.getModifiers())) {
			throw new IllegalArgumentException("invokeSpecial does not support static executable: " + executable);
		}
		if (!executable.getDeclaringClass().isInstance(thisObject)) {
			throw new IllegalArgumentException("thisObject " + thisObject.getClass().getName() + " is not assignable to " + executable.getDeclaringClass().getName());
		}

		Object[] actualArgs = args == null ? new Object[0] : args;
		if (executable instanceof Method method) {
			MethodHandle handle = tryCreateSpecialHandle(method, thisObject);
			if (handle != null) {
				try {
					return handle.invokeWithArguments(actualArgs);
				} catch (IllegalArgumentException | ClassCastException | WrongMethodTypeException e) {
					throw e;
				} catch (Throwable throwable) {
					throw new InvocationTargetException(throwable);
				}
			}
		}
		return invokeSpecialNative(executable, thisObject, actualArgs);
	}

	/**
	 * 处理tryCreateSpecialHandle相关逻辑。
	 */
	private static MethodHandle tryCreateSpecialHandle(Method method, Object thisObject) throws IllegalAccessException {
		try {
			MethodHandles.Lookup lookup = createPrivateLookup(method.getDeclaringClass());
			if (lookup == null) {
				return null;
			}
			return lookup.unreflectSpecial(method, method.getDeclaringClass()).bindTo(thisObject);
		} catch (ReflectiveOperationException | UnsupportedOperationException | SecurityException ignored) {
			return null;
		}
	}

	/**
	 * 创建PrivateLookup相关内容。
	 */
	private static MethodHandles.Lookup createPrivateLookup(Class<?> declaringClass) throws ReflectiveOperationException {
		Method method = MethodHandles.class.getMethod("privateLookupIn", Class.class, MethodHandles.Lookup.class);
		return (MethodHandles.Lookup) method.invoke(null, declaringClass, MethodHandles.lookup());
	}

	/**
	 * 处理invokeSpecialNative相关逻辑。
	 */
	private static native Object invokeSpecialNative(Executable executable, Object thisObject, Object[] args) throws InvocationTargetException, IllegalArgumentException, IllegalAccessException;
}
