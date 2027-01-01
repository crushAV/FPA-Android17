package fpa.core.remote;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * 负责RemotePreferences相关逻辑。
 */
final class RemotePreferences implements SharedPreferences {
    private final Context context;
    private final String modulePackageName;
    private final String group;
    private final CopyOnWriteArraySet<OnSharedPreferenceChangeListener> listeners = new CopyOnWriteArraySet<>();

    /**
     * 初始化RemotePreferences实例。
     */
    RemotePreferences(Context context, String modulePackageName, String group) {
        this.context = context;
        this.modulePackageName = modulePackageName;
        this.group = group;
    }

    /**
     * 获取Snapshot相关信息。
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> getSnapshot() {
        Bundle bundle = RemoteAccessBridge.requestRemotePreferences(context, modulePackageName, group);
        if (bundle == null) {
            return new LinkedHashMap<>();
        }
        Object serializable = bundle.getSerializable(RemoteAccessBridge.KEY_PREF_MAP);
        if (serializable instanceof Map<?, ?> map) {
            LinkedHashMap<String, Object> result = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (entry.getKey() instanceof String key) {
                    result.put(key, entry.getValue());
                }
            }
            return result;
        }
        Bundle values = bundle.getBundle(RemoteAccessBridge.KEY_PREF_BUNDLE);
        if (values == null) {
            return new LinkedHashMap<>();
        }
        LinkedHashMap<String, Object> result = new LinkedHashMap<>();
        for (String key : values.keySet()) {
            result.put(key, values.get(key));
        }
        return result;
    }

    /**
     * 获取All相关信息。
     */
    @Override
    public Map<String, ?> getAll() {
        return new HashMap<>(getSnapshot());
    }

    /**
     * 获取String相关信息。
     */
    @Override
    public String getString(String key, String defValue) {
        Object value = getSnapshot().get(key);
        return value instanceof String ? (String) value : defValue;
    }

    /**
     * 获取StringSet相关信息。
     */
    @Override
    @SuppressWarnings("unchecked")
    public Set<String> getStringSet(String key, Set<String> defValues) {
        Object value = getSnapshot().get(key);
        if (value instanceof Set<?> set) {
            HashSet<String> result = new HashSet<>();
            for (Object item : set) {
                result.add(String.valueOf(item));
            }
            return result;
        }
        if (value instanceof Iterable<?> iterable) {
            HashSet<String> result = new HashSet<>();
            for (Object item : iterable) {
                result.add(String.valueOf(item));
            }
            return result;
        }
        return defValues;
    }

    /**
     * 获取Int相关信息。
     */
    @Override
    public int getInt(String key, int defValue) {
        Object value = getSnapshot().get(key);
        return value instanceof Number ? ((Number) value).intValue() : defValue;
    }

    /**
     * 获取Long相关信息。
     */
    @Override
    public long getLong(String key, long defValue) {
        Object value = getSnapshot().get(key);
        return value instanceof Number ? ((Number) value).longValue() : defValue;
    }

    /**
     * 获取Float相关信息。
     */
    @Override
    public float getFloat(String key, float defValue) {
        Object value = getSnapshot().get(key);
        return value instanceof Number ? ((Number) value).floatValue() : defValue;
    }

    /**
     * 获取Boolean相关信息。
     */
    @Override
    public boolean getBoolean(String key, boolean defValue) {
        Object value = getSnapshot().get(key);
        return value instanceof Boolean ? (Boolean) value : defValue;
    }

    /**
     * 处理contains相关逻辑。
     */
    @Override
    public boolean contains(String key) {
        return getSnapshot().containsKey(key);
    }

    /**
     * 处理edit相关逻辑。
     */
    @Override
    public Editor edit() {
        return new EditorImpl();
    }

    /**
     * 处理registerOnSharedPreferenceChangeListener相关逻辑。
     */
    @Override
    public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) {
        if (listener != null) {
            listeners.add(listener);
        }
    }

    /**
     * 处理unregisterOnSharedPreferenceChangeListener相关逻辑。
     */
    @Override
    public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) {
        if (listener != null) {
            listeners.remove(listener);
        }
    }

    /**
     * 负责EditorImpl相关逻辑。
     */
    private final class EditorImpl implements Editor {
        private final Bundle putBundle = new Bundle();
        private final LinkedHashSet<String> deleteKeys = new LinkedHashSet<>();
        private boolean clear;

        private void markPut(String key) {
            deleteKeys.remove(key);
        }

        /**
         * 处理putString相关逻辑。
         */
        @Override
        public Editor putString(String key, String value) {
            if (value == null) {
                return remove(key);
            }
            markPut(key);
            putBundle.putString(key, value);
            return this;
        }

        /**
         * 处理putStringSet相关逻辑。
         */
        @Override
        public Editor putStringSet(String key, Set<String> values) {
            if (values == null) {
                return remove(key);
            }
            markPut(key);
            putBundle.putStringArrayList(key, new ArrayList<>(values));
            return this;
        }

        /**
         * 处理putInt相关逻辑。
         */
        @Override
        public Editor putInt(String key, int value) {
            markPut(key);
            putBundle.putInt(key, value);
            return this;
        }

        /**
         * 处理putLong相关逻辑。
         */
        @Override
        public Editor putLong(String key, long value) {
            markPut(key);
            putBundle.putLong(key, value);
            return this;
        }

        /**
         * 处理putFloat相关逻辑。
         */
        @Override
        public Editor putFloat(String key, float value) {
            markPut(key);
            putBundle.putFloat(key, value);
            return this;
        }

        /**
         * 处理putBoolean相关逻辑。
         */
        @Override
        public Editor putBoolean(String key, boolean value) {
            markPut(key);
            putBundle.putBoolean(key, value);
            return this;
        }

        /**
         * 处理remove相关逻辑。
         */
        @Override
        public Editor remove(String key) {
            putBundle.remove(key);
            deleteKeys.add(key);
            return this;
        }

        /**
         * 处理clear相关逻辑。
         */
        @Override
        public Editor clear() {
            clear = true;
            putBundle.clear();
            deleteKeys.clear();
            return this;
        }

        /**
         * 处理commit相关逻辑。
         */
        @Override
        public boolean commit() {
            Bundle diff = new Bundle();
            diff.putBoolean(RemoteAccessBridge.KEY_PREF_DIFF_CLEAR, clear);
            if (!deleteKeys.isEmpty()) {
                diff.putStringArrayList(RemoteAccessBridge.KEY_PREF_DIFF_DELETE, new ArrayList<>(deleteKeys));
            }
            diff.putBundle(RemoteAccessBridge.KEY_PREF_DIFF_PUT, new Bundle(putBundle));
            boolean success = RemoteAccessBridge.updateRemotePreferences(context, modulePackageName, group, diff);
            if (success) {
                Set<String> changedKeys = new HashSet<>(putBundle.keySet());
                changedKeys.addAll(deleteKeys);
                notifyListeners(changedKeys, clear);
            }
            return success;
        }

        /**
         * 处理apply相关逻辑。
         */
        @Override
        public void apply() {
            commit();
        }

        /**
         * 处理notifyListeners相关逻辑。
         */
        private void notifyListeners(Set<String> changedKeys, boolean cleared) {
            if (listeners.isEmpty()) {
                return;
            }
            for (String key : changedKeys) {
                for (OnSharedPreferenceChangeListener listener : listeners) {
                    listener.onSharedPreferenceChanged(RemotePreferences.this, key);
                }
            }
            if (cleared) {
                for (OnSharedPreferenceChangeListener listener : listeners) {
                    listener.onSharedPreferenceChanged(RemotePreferences.this, null);
                }
            }
        }
    }
}


