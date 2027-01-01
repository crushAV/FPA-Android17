package fpa.core.reflect;

import java.lang.reflect.Constructor;
import java.util.Arrays;

import fpa.hook.AppEnv;


/**
 * 负责XClass相关逻辑。
 */
public class XClass {
    /**
     * 处理load相关逻辑。
     */
    public static Class<?> load(String name) throws ClassNotFoundException {
        Class<?> findResult = null;
        try {
            findResult = AppEnv.appClassLoader.loadClass(name);
        } catch (Exception ignored) { }
        if (findResult == null){
            return Class.forName(name);
        }
        return findResult;
    }
    /**
     * 加载Ex相关内容。
     */
    public static Class loadEx(String name){
        try {
            return load(name);
        }catch (Exception e){
            return null;
        }
    }
    /**
     * 获取Init相关信息。
     */
    public static Constructor<?> getInit(Class<?> clz, Class<?>... paramTypes) throws NoSuchMethodException {
        Loop:
        for (Constructor<?> con : clz.getDeclaredConstructors()) {
            Class<?>[] CheckParam = con.getParameterTypes();
            if (CheckParam.length != paramTypes.length) continue;
            for (int i = 0; i < paramTypes.length; i++) {
                if (!checkClass(CheckParam[i], paramTypes[i])) {
                    continue Loop;
                }
            }
            con.setAccessible(true);
            return con;
        }
        throw new NoSuchMethodException("No Instance for " + clz + "[" + Arrays.toString(paramTypes) + "]");
    }
    /**
     * 获取Init2相关信息。
     */
    public static Constructor<?> getInit2(Class<?> clz, int paramTypesCount) throws NoSuchMethodException {
        for (Constructor<?> con : clz.getDeclaredConstructors()) {
            Class<?>[] CheckParam = con.getParameterTypes();
            if (CheckParam.length != paramTypesCount) continue;
            con.setAccessible(true);
            return con;
        }
        throw new NoSuchMethodException("No Instance for " + clz+"[" + paramTypesCount + "]");
    }
    /**
     * 处理newInstance相关逻辑。
     */
    public static <T> T newInstance(Class<?> clz, Object... params) throws Exception {
        Class<?>[] paramTypes = new Class[params.length];
        for (int i = 0; i < params.length; i++) {
            if (params[i] == null){
                paramTypes[i] = null;
            }else {
                paramTypes[i] = params[i].getClass();
            }

        }
        return newInstance(clz, paramTypes, params);
    }
    /**
     * 处理newInstance相关逻辑。
     */
    public static <T> T newInstance(Class<?> clz, Class<?>[] paramTypes, Object... params) throws Exception {
        return (T) getInit(clz, paramTypes).newInstance(params);
    }
    /**
     * 处理checkClass相关逻辑。
     */
    public static boolean checkClass(Class<?> clz, Class<?> convert) {
        if (clz == null || convert == null) return true;
        if (clz.equals(convert)) return true;
        if (clz.isAssignableFrom(hasType(convert))) return true;
        return clz.isAssignableFrom(convert);
    }
    /**
     * 判断是否具备Type相关条件。
     */
    private static Class<?> hasType(Class<?> clz) {
        try {

            if (clz.equals(Boolean.class)) return boolean.class;
            if (clz.equals(Integer.class)) return int.class;
            if (clz.equals(Long.class)) return long.class;
            if (clz.equals(Byte.class)) return byte.class;
            if (clz.equals(Short.class)) return short.class;
            if (clz.equals(Float.class)) return float.class;
            if (clz.equals(Double.class)) return double.class;
            if (clz.equals(Character.class)) return char.class;
            return clz;
        } catch (Exception e) {
            return null;
        }
    }
    /**
     * 处理newInstanceByRandomParam相关逻辑。
     */
    public static <T> T newInstanceByRandomParam(Class<?> clz, Object... params) throws Exception {
        Constructor<?> realCons = null;
        for (Constructor<?> constructor : clz.getDeclaredConstructors()){
            if (constructor.getParameterCount() >= params.length){
                realCons = constructor;
            }
        }
        if (realCons != null){
            Class<?>[] types = realCons.getParameterTypes();
            Object[] invokeParam = new Object[types.length];
            System.arraycopy(params, 0, invokeParam, 0, params.length);
            for (int i = params.length; i < types.length; i++) {
                if (types[i].isPrimitive()) {
                    if (types[i] == boolean.class) invokeParam[i] = false;
                    else if (types[i] == char.class) invokeParam[i] = (char) 0;
                    else if (types[i] == byte.class) invokeParam[i] = (byte) 0;
                    else if (types[i] == short.class) invokeParam[i] = (short) 0;
                    else if (types[i] == int.class) invokeParam[i] = 0;
                    else if (types[i] == long.class) invokeParam[i] = 0L;
                    else if (types[i] == float.class) invokeParam[i] = 0f;
                    else if (types[i] == double.class) invokeParam[i] = 0d;
                }
            }
            realCons.setAccessible(true);
            return (T) realCons.newInstance(invokeParam);
        }
        throw new RuntimeException("No Instance for " + clz + ",param count more than: " + params.length);

    }
}
