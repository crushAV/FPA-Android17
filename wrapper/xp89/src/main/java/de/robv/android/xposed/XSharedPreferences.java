package de.robv.android.xposed;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

import fpa.hook.AppEnv;
import fpa.utils.FileUtils;

public final class XSharedPreferences implements SharedPreferences {
    JSONObject localFile;
    String localPath;
    public XSharedPreferences(File prefFile) {
        try {
            localPath = AppEnv.baseApp.dataDir + "/sp/" + AppEnv.packageName + "/"+ prefFile.getName();
            localFile = new JSONObject(FileUtils.readString(localPath));
        }catch (Exception e){
            localFile = new JSONObject();
        }
    }

    public XSharedPreferences(String packageName) {
        try {
            localPath = AppEnv.baseApp.dataDir + "/sp/" + packageName;
            localFile = new JSONObject(FileUtils.readString(localPath));
        }catch (Exception e){
            localFile = new JSONObject();
        }
    }

    public XSharedPreferences(String packageName, String prefFileName) {
        try {
            localPath = AppEnv.baseApp.dataDir + "/sp/" + AppEnv.packageName + "/"+ prefFileName;
            localFile = new JSONObject(FileUtils.readString(localPath));
        }catch (Exception e){
            localFile = new JSONObject();
        }
    }

    public boolean makeWorldReadable() {
        return true;
    }

    public File getFile() {
        return new File(localPath);
    }

    public synchronized void reload() {

    }

    public synchronized boolean hasFileChanged() {
        return false;
    }

    /** @deprecated */
    @Deprecated
    public SharedPreferences.Editor edit() {
        return new Editor() {
            @Override
            public Editor putString(String key, String value) {
                try {
                    localFile.put(key, value);
                    return this;
                } catch (JSONException e) {
                    throw new RuntimeException(e);
                }
            }

            @Override
            public Editor putStringSet(String key, Set<String> values) {
                try {
                    JSONArray array = new JSONArray();
                    for (String value : values) {
                        array.put(value);
                    }
                    localFile.put(key, array);
                    return this;
                } catch (JSONException e) {
                    throw new RuntimeException(e);
                }
            }

            @Override
            public Editor putInt(String key, int value) {
                try {
                    localFile.put(key, value);
                } catch (JSONException e) {
                    throw new RuntimeException(e);
                }
                return this;
            }

            @Override
            public Editor putLong(String key, long value) {
                try {
                    localFile.put(key, value);
                } catch (JSONException e) {
                    throw new RuntimeException(e);
                }
                return this;
            }

            @Override
            public Editor putFloat(String key, float value) {
                try {
                    localFile.put(key, value);
                } catch (JSONException e) {
                    throw new RuntimeException(e);
                }
                return this;
            }

            @Override
            public Editor putBoolean(String key, boolean value) {
                try {
                    localFile.put(key, value);
                } catch (JSONException e) {
                    throw new RuntimeException(e);
                }
                return this;
            }

            @Override
            public Editor remove(String key) {
                localFile.remove(key);
                return this;
            }

            @Override
            public Editor clear() {
                localFile = new JSONObject();
                return this;
            }

            @Override
            public boolean commit() {
                FileUtils.write(localPath, localFile.toString());
                return true;
            }

            @Override
            public void apply() {
                commit();
            }
        };
    }

    /** @deprecated */
    @Deprecated
    public void registerOnSharedPreferenceChangeListener(SharedPreferences.OnSharedPreferenceChangeListener listener) {

    }

    /** @deprecated */
    @Deprecated
    public void unregisterOnSharedPreferenceChangeListener(SharedPreferences.OnSharedPreferenceChangeListener listener) {

    }

    public Map<String, ?> getAll() {
        HashMap<String, Object> map = new HashMap<>();
        try {
            Iterator<String> keys = localFile.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                map.put(key, localFile.get(key));
            }
        } catch (JSONException e) {
            throw new RuntimeException(e);
        }
        return map;
    }

    public String getString(String key, String defValue) {
        return localFile.optString(key, defValue);
    }

    public Set<String> getStringSet(String key, Set<String> defValues) {
        JSONArray array = localFile.optJSONArray(key);
        if (array == null) {
            return defValues;
        }
        Set<String> set = new HashSet<>();
        for (int i = 0; i < array.length(); i++) {
            set.add(array.optString(i));
        }
        return set;
    }

    public int getInt(String key, int defValue) {
        return localFile.optInt(key, defValue);
    }

    public long getLong(String key, long defValue) {
        return localFile.optLong(key, defValue);
    }

    public float getFloat(String key, float defValue) {
        return (float) localFile.optDouble(key, defValue);
    }

    public boolean getBoolean(String key, boolean defValue) {
        return localFile.optBoolean(key, defValue);
    }

    public boolean contains(String key) {
        return localFile.has(key);
    }
}