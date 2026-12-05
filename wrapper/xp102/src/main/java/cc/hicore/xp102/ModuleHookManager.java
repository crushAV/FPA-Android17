package cc.hicore.xp102;

import java.lang.reflect.Executable;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

class ModuleHookManager {
    private final ConcurrentHashMap<String, HookHandleImpl> idHooks = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<HookHandleImpl> allHooks = new CopyOnWriteArrayList<>();

    private String makeKey(Executable executable, String id) {
        return executable.toGenericString() + ":" + id;
    }

    HookHandleImpl findById(Executable executable, String id) {
        if (id == null) return null;
        return idHooks.get(makeKey(executable, id));
    }

    void register(Executable executable, String id, HookHandleImpl handle) {
        if (!allHooks.contains(handle)) {
            allHooks.add(handle);
        }
        if (id != null) {
            idHooks.put(makeKey(executable, id), handle);
        }
    }

    void unregister(HookHandleImpl handle) {
        allHooks.remove(handle);
        if (handle.getId() != null) {
            idHooks.remove(makeKey(handle.getExecutable(), handle.getId()), handle);
        }
    }

    List<HookHandleImpl> getAllHooks() {
        return new ArrayList<>(allHooks);
    }

    void unhookAll() {
        for (HookHandleImpl handle : allHooks) {
            handle.unhook();
        }
        allHooks.clear();
        idHooks.clear();
    }
}
