package fpa.core.signbypass;

import fpa.core.diagnostics.DiagnosticEvents;
import fpa.hook.AppEnv;
import fpa.hook.FPAHook;

/**
 * 负责签名绕过等级的归一化、能力自检与分派。
 *
 * 各引擎的档位编号含义不同，由 {@link BypassEngineRegistry} 的插件按 engine 分派：
 * - FPA：0 none / 1 seccomp / 2 hook / 3 mix / 5 strong
 * - NPatch：0 关闭 / 1 basic / 2 high / 3 extreme / 4 seccomp
 * - XPatch：0 none / 1 seccomp / 2 dobby / 3 mix / 4 plt
 * - GOTBinder：1 binder_safe
 *
 * 生命周期：normalize → coerce → native 自检 → 不可用时记录错误码并降级 → enable → 结构化事件。
 */
public class SignBypass {
    /** 本次真正生效的引擎/档位，供诊断与自检展示。 */
    public static volatile int lastActiveEngine = AppEnv.BYPASS_ENGINE_FPA;
    public static volatile int lastActiveType = AppEnv.BYPASS_SIGN_DISABLE;
    public static volatile String lastDiagnosticCode = BypassEngineRegistry.ERR_NONE;

    /**
     * 归一化过签引擎，未知值回落到 FPA。
     */
    public static int normalizeEngine(int bypassSignEngine) {
        SignBypassEngine engine = BypassEngineRegistry.get(bypassSignEngine);
        return engine == null ? AppEnv.BYPASS_ENGINE_FPA : bypassSignEngine;
    }

    /**
     * 指定引擎是否支持该档位。
     */
    public static boolean isTypeSupported(int engine, int bypassSignType) {
        SignBypassEngine impl = BypassEngineRegistry.get(engine);
        return impl != null && impl.isTypeSupported(bypassSignType);
    }

    /**
     * 把档位收敛到指定引擎可用的范围，避免跨引擎切换后残留非法值。
     */
    public static int coerceType(int engine, int bypassSignType) {
        SignBypassEngine impl = BypassEngineRegistry.get(normalizeEngine(engine));
        return impl == null ? AppEnv.BYPASS_SIGN_SECCOMP : impl.coerceType(bypassSignType);
    }

    /** 指定引擎的默认档位。 */
    public static int defaultType(int engine) {
        SignBypassEngine impl = BypassEngineRegistry.get(normalizeEngine(engine));
        return impl == null ? AppEnv.BYPASS_SIGN_SECCOMP : impl.defaultType();
    }

    /**
     * 按当前配置启用对应引擎与等级的签名绕过。
     * 任何一步异常只记录诊断事件并降级/返回，不阻断目标应用启动。
     */
    public static void enable() {
        int requestedEngine = normalizeEngine(AppEnv.sign_bypass_engine);
        int requestedType = coerceType(requestedEngine, AppEnv.sign_bypass_type);
        if (requestedType == AppEnv.BYPASS_SIGN_DISABLE) {
            lastActiveEngine = requestedEngine;
            lastActiveType = 0;
            lastDiagnosticCode = BypassEngineRegistry.ERR_NONE;
            DiagnosticEvents.record("bypass", "engine_disabled", "ok",
                    "engine=" + requestedEngine + " type=0");
            FPAHook.log0("FPA", "bypass disabled by config");
            return;
        }

        FPAHook.log0("FPA", "bypass select engine=" + requestedEngine + " type=" + requestedType
                + " alias=" + BypassAlias.describeType(requestedEngine, requestedType));

        BypassEngineRegistry.Capabilities caps = BypassEngineRegistry.selfCheck();
        DiagnosticEvents.record("bypass", "self_check", caps.nativeLoaded ? "ok" : "degraded",
                "requestedEngine=" + requestedEngine + " requestedType=" + requestedType
                        + " caps=" + caps.raw);

        int[] resolved = resolveWithFallback(requestedEngine, requestedType, caps);
        int engine = resolved[0];
        int type = resolved[1];
        lastDiagnosticCode = errorCodeFor(engine, type, requestedEngine, requestedType, caps);
        if (!BypassEngineRegistry.ERR_NONE.equals(lastDiagnosticCode)) {
            DiagnosticEvents.record("bypass", "engine_fallback", "degraded",
                    "code=" + lastDiagnosticCode + " from=" + requestedEngine + "/" + requestedType
                            + " to=" + engine + "/" + type + " caps=" + caps.raw);
            FPAHook.log0("FPA", "bypass fallback code=" + lastDiagnosticCode
                    + " from engine=" + requestedEngine + " type=" + requestedType
                    + " to engine=" + engine + " type=" + type);
        }

        SignBypassEngine impl = BypassEngineRegistry.get(engine);
        SignBypassLevel level = impl == null ? null : impl.create(type);
        if (level == null) {
            lastActiveEngine = engine;
            lastActiveType = AppEnv.BYPASS_SIGN_DISABLE;
            DiagnosticEvents.record("bypass", "engine_unavailable", "failed",
                    "code=" + lastDiagnosticCode + " engine=" + engine
                            + " type=" + type);
            FPAHook.log0("FPA", "bypass engine unavailable code=" + lastDiagnosticCode
                    + " engine=" + engine + " type=" + type);
            return;
        }

        long start = System.currentTimeMillis();
        DiagnosticEvents.record("bypass", "engine_enable_start", "running",
                "engine=" + engine + " type=" + type + " alias=" + BypassAlias.describeType(engine, type)
                        + " enhanceMode=" + AppEnv.sign_bypass_enhance_mode
                        + " enhanceLevel=" + AppEnv.resolveSignBypassEnhanceLevel());
        try {
            boolean enabled = level.enable();
            if (!enabled) {
                if (BypassEngineRegistry.ERR_NONE.equals(lastDiagnosticCode)) {
                    lastDiagnosticCode = BypassEngineRegistry.ERR_ENGINE_EXCEPTION;
                }
                lastActiveEngine = engine;
                lastActiveType = AppEnv.BYPASS_SIGN_DISABLE;
                DiagnosticEvents.record("bypass", "engine_enable_failed", "failed",
                        "code=" + lastDiagnosticCode + " engine=" + engine
                                + " type=" + type + " reason=native_redirect_failed");
                FPAHook.log0("FPA", "bypass enable failed engine=" + engine + " type=" + type
                        + " code=" + lastDiagnosticCode);
                return;
            }
            lastActiveEngine = engine;
            lastActiveType = type;
            DiagnosticEvents.record("bypass", "engine_ready", "ok",
                    "engine=" + engine + " type=" + type + " alias="
                            + BypassAlias.describeType(engine, type)
                            + " enhanceMode=" + AppEnv.sign_bypass_enhance_mode
                            + " enhanceLevel=" + AppEnv.resolveSignBypassEnhanceLevel()
                            + " elapsedMs=" + (System.currentTimeMillis() - start));
        } catch (Throwable t) {
            lastActiveEngine = engine;
            lastActiveType = AppEnv.BYPASS_SIGN_DISABLE;
            lastDiagnosticCode = BypassEngineRegistry.ERR_ENGINE_EXCEPTION;
            DiagnosticEvents.record("bypass", "engine_enable_failed", "failed",
                    "code=" + BypassEngineRegistry.ERR_ENGINE_EXCEPTION + " engine=" + engine
                            + " type=" + type + " error=" + t.getClass().getName() + ": "
                            + t.getMessage());
            FPAHook.log0("FPA", "bypass enable failed engine=" + engine + " type=" + type
                    + " error=" + t);
        }
    }

    private static int[] resolveWithFallback(int engine, int type,
                                             BypassEngineRegistry.Capabilities caps) {
        if (caps.supports(engine, type)) {
            return new int[]{engine, type, 0};
        }
        // GOTBinder 依赖 binder 层能力，缺失时退回 FPA mix/seccomp。
        if (engine == AppEnv.BYPASS_ENGINE_GOTBINDER && !(caps.binder && caps.seccomp)) {
            if (caps.seccomp && caps.dobby) return new int[]{AppEnv.BYPASS_ENGINE_FPA, AppEnv.BYPASS_SIGN_MIX, 1};
            if (caps.seccomp) return new int[]{AppEnv.BYPASS_ENGINE_FPA, AppEnv.BYPASS_SIGN_SECCOMP, 1};
            return new int[]{engine, AppEnv.BYPASS_SIGN_DISABLE, 1};
        }
        // XPatch 2/3 依赖 dobby，缺失时退回 seccomp，再退回 PLT。
        if (engine == AppEnv.BYPASS_ENGINE_XPATCH && (type == 2 || type == 3) && !caps.dobby) {
            if (caps.seccomp) return new int[]{AppEnv.BYPASS_ENGINE_XPATCH, AppEnv.BYPASS_SIGN_SECCOMP, 1};
            if (caps.plt) return new int[]{AppEnv.BYPASS_ENGINE_XPATCH, AppEnv.BYPASS_SIGN_PLT, 1};
        }
        // XPatch seccomp 不可用但 PLT 可用时切 PLT。
        if (engine == AppEnv.BYPASS_ENGINE_XPATCH && type == AppEnv.BYPASS_SIGN_SECCOMP
                && !caps.seccomp && caps.plt) {
            return new int[]{AppEnv.BYPASS_ENGINE_XPATCH, AppEnv.BYPASS_SIGN_PLT, 1};
        }
        // FPA 2/3 依赖 dobby，缺失退回 seccomp；strong(5) 走 mix seccomp + binder，不依赖 dobby。
        if (engine == AppEnv.BYPASS_ENGINE_FPA && (type == AppEnv.BYPASS_SIGN_HOOK || type == AppEnv.BYPASS_SIGN_MIX)
                && !caps.dobby && caps.seccomp) {
            return new int[]{AppEnv.BYPASS_ENGINE_FPA, AppEnv.BYPASS_SIGN_SECCOMP, 1};
        }
        // NPatch 2/3 依赖 dobby，缺失退回 basic；4 依赖 user_notif，缺失退回 extreme。
        if (engine == AppEnv.BYPASS_ENGINE_NPATCH && (type == 2 || type == 3) && !caps.dobby
                && caps.seccomp) {
            return new int[]{AppEnv.BYPASS_ENGINE_NPATCH, AppEnv.BYPASS_SIGN_SECCOMP, 1};
        }
        if (engine == AppEnv.BYPASS_ENGINE_NPATCH && type == AppEnv.BYPASS_SIGN_PLT
                && !caps.userNotif && caps.dobby && caps.seccomp) {
            return new int[]{AppEnv.BYPASS_ENGINE_NPATCH, AppEnv.BYPASS_SIGN_MIX, 1};
        }
        // 兜底：至少退回 FPA seccomp；seccomp 都不可用时只能明确禁用，不能假装启用。
        if (!caps.nativeLoaded) {
            return new int[]{engine, type, 1};
        }
        if (!caps.seccomp) {
            return new int[]{engine, AppEnv.BYPASS_SIGN_DISABLE, 1};
        }
        return new int[]{AppEnv.BYPASS_ENGINE_FPA, AppEnv.BYPASS_SIGN_SECCOMP, 1};
    }

    private static String errorCodeFor(int engine, int type, int requestedEngine,
                                       int requestedType, BypassEngineRegistry.Capabilities caps) {
        if (!caps.nativeLoaded) return BypassEngineRegistry.ERR_NATIVE_MISSING;
        if (engine == requestedEngine && type == requestedType) {
            if (type == AppEnv.BYPASS_SIGN_DISABLE || caps.supports(engine, type)) {
                return BypassEngineRegistry.ERR_NONE;
            }
        }
        if (requestedEngine == AppEnv.BYPASS_ENGINE_GOTBINDER && !caps.binder) {
            return BypassEngineRegistry.ERR_BINDER_UNAVAILABLE;
        }
        if (requestedEngine == AppEnv.BYPASS_ENGINE_NPATCH && requestedType == 4 && !caps.userNotif) {
            return BypassEngineRegistry.ERR_USER_NOTIF_UNAVAILABLE;
        }
        if (requestedEngine == AppEnv.BYPASS_ENGINE_XPATCH
                && requestedType == AppEnv.BYPASS_SIGN_PLT && !caps.plt) {
            return BypassEngineRegistry.ERR_PLT_UNAVAILABLE;
        }
        if ((requestedEngine == AppEnv.BYPASS_ENGINE_FPA || requestedEngine == AppEnv.BYPASS_ENGINE_XPATCH
                || requestedEngine == AppEnv.BYPASS_ENGINE_NPATCH)
                && (requestedType == 2 || requestedType == 3) && !caps.dobby) {
            return BypassEngineRegistry.ERR_DOBBY_UNAVAILABLE;
        }
        return BypassEngineRegistry.ERR_SECCOMP_UNAVAILABLE;
    }
}
