package fpa.core.signbypass;

import fpa.core.NativeCalls;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 过签引擎注册表 + JNI_OnLoad 能力自检结果。
 * 引擎按配置 id 通过工厂加载；自检失败时由 SignBypass 按能力降级并记录明确错误码。
 */
public final class BypassEngineRegistry {
    public static final String ERR_NONE = "ERR_NONE";
    public static final String ERR_NATIVE_MISSING = "ERR_NATIVE_MISSING";
    public static final String ERR_SECCOMP_UNAVAILABLE = "ERR_SECCOMP_UNAVAILABLE";
    public static final String ERR_DOBBY_UNAVAILABLE = "ERR_DOBBY_UNAVAILABLE";
    public static final String ERR_PLT_UNAVAILABLE = "ERR_PLT_UNAVAILABLE";
    public static final String ERR_BINDER_UNAVAILABLE = "ERR_BINDER_UNAVAILABLE";
    public static final String ERR_USER_NOTIF_UNAVAILABLE = "ERR_USER_NOTIF_UNAVAILABLE";
    public static final String ERR_ENGINE_EXCEPTION = "ERR_ENGINE_EXCEPTION";
    public static final String ERR_ORIGIN_APK_MISSING = "ERR_ORIGIN_APK_MISSING";

    private static final Map<Integer, SignBypassEngine> ENGINES = new LinkedHashMap<>();
    private static volatile Capabilities cachedCapabilities;

    static {
        register(new FpaBypassEngine());
        register(new NpBypassEngine());
        register(new XpBypassEngine());
        register(new GotBinderBypassEngine());
    }

    private BypassEngineRegistry() {
    }

    private static void register(SignBypassEngine engine) {
        ENGINES.put(engine.id(), engine);
    }

    public static SignBypassEngine get(int engineId) {
        return ENGINES.get(engineId);
    }

    public static Iterable<SignBypassEngine> all() {
        return ENGINES.values();
    }

    /** 解析后的 native 能力自检结果。 */
    public static final class Capabilities {
        public final boolean nativeLoaded;
        public final boolean seccomp;
        public final boolean dobby;
        public final boolean plt;
        public final boolean binder;
        public final boolean userNotif;
        public final int apiLevel;
        public final String raw;

        Capabilities(boolean nativeLoaded, boolean seccomp, boolean dobby, boolean plt,
                     boolean binder, boolean userNotif, int apiLevel, String raw) {
            this.nativeLoaded = nativeLoaded;
            this.seccomp = seccomp;
            this.dobby = dobby;
            this.plt = plt;
            this.binder = binder;
            this.userNotif = userNotif;
            this.apiLevel = apiLevel;
            this.raw = raw;
        }

        public boolean supports(int engine, int type) {
            if (!nativeLoaded) return false;
            if (engine == BypassAlias.ENGINE_GOTBINDER) {
                return binder && seccomp;
            }
            if (engine == BypassAlias.ENGINE_XPATCH && type == 4) {
                return plt;
            }
            if (type == 0) return true;
            boolean needsDobby = (engine == BypassAlias.ENGINE_FPA && (type == 2 || type == 3))
                    || (engine == BypassAlias.ENGINE_XPATCH && (type == 2 || type == 3))
                    || (engine == BypassAlias.ENGINE_NPATCH && (type == 2 || type == 3));
            boolean needsSeccomp = engine != BypassAlias.ENGINE_XPATCH || type != 4;
            boolean needsUserNotif = engine == BypassAlias.ENGINE_NPATCH && type == 4;
            if (needsDobby && !dobby) return false;
            if (needsSeccomp && !seccomp) return false;
            if (needsUserNotif && !userNotif) return false;
            return true;
        }

        @Override
        public String toString() {
            return raw;
        }
    }

    /** 调用 native 自检并缓存；native 未加载时返回 nativeLoaded=false 的能力对象。 */
    public static Capabilities selfCheck() {
        Capabilities local = cachedCapabilities;
        if (local != null) {
            return local;
        }
        synchronized (BypassEngineRegistry.class) {
            if (cachedCapabilities != null) {
                return cachedCapabilities;
            }
            String raw;
            boolean loaded = true;
            try {
                raw = NativeCalls.self_check();
                if (raw == null) raw = "";
            } catch (Throwable t) {
                loaded = false;
                raw = "error=" + t.getClass().getSimpleName() + ":" + t.getMessage();
            }
            cachedCapabilities = parse(raw, loaded);
            return cachedCapabilities;
        }
    }

    public static void resetSelfCheckForTest() {
        cachedCapabilities = null;
    }

    static Capabilities parse(String raw, boolean loaded) {
        boolean seccomp = false, dobby = false, plt = false, binder = false, userNotif = false;
        int api = 0;
        if (raw != null) {
            for (String part : raw.split(";")) {
                String[] kv = part.split("=", 2);
                if (kv.length != 2) continue;
                String k = kv[0].trim();
                String v = kv[1].trim();
                boolean on = "1".equals(v) || "true".equalsIgnoreCase(v);
                switch (k) {
                    case "seccomp" -> seccomp = on;
                    case "dobby" -> dobby = on;
                    case "plt" -> plt = on;
                    case "binder" -> binder = on;
                    case "user_notif" -> userNotif = on;
                    case "api" -> {
                        try {
                            api = Integer.parseInt(v);
                        } catch (NumberFormatException ignored) {
                        }
                    }
                    default -> {
                    }
                }
            }
        }
        return new Capabilities(loaded, seccomp, dobby, plt, binder, userNotif, api, raw == null ? "" : raw);
    }
}
