package de.robv.android.xposed.reflect;

import java.lang.reflect.Array;

public class ArrayUtils {
    public static boolean isSameLength(final Class<?>[] array1, final Class<?>[] array2) {
        return getLength(array1) == getLength(array2);
    }

    public static int getLength(final Object array) {
        return array != null ? Array.getLength(array) : 0;
    }

    public static Class<?>[] nullToEmpty(final Class<?>[] array) {
        if (array == null) {
            return new Class[0];
        }
        return array;
    }

}
