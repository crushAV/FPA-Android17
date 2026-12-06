package fpa.core.signbypass;

import fpa.hook.AppEnv;
import fpa.hook.FPAHook;

/**
 * 负责签名绕过等级的归一化与分发。
 *
 * 各引擎的档位编号含义不同，由 {@link #enable()} 按 engine 分派：
 * - FPA：0 none / 1 seccomp / 2 hook / 3 mix
 * - NPatch：0 关闭 / 1 basic / 2 high / 3 extreme / 4 seccomp
 * - XPatch：1 seccomp / 2 dobby / 3 mix / 4 plt
 */
public class SignBypass {
    /**
     * 归一化过签引擎，未知值回落到 FPA。
     */
    public static int normalizeEngine(int bypassSignEngine) {
        return switch (bypassSignEngine) {
            case AppEnv.BYPASS_ENGINE_FPA, AppEnv.BYPASS_ENGINE_NPATCH,
                 AppEnv.BYPASS_ENGINE_XPATCH, AppEnv.BYPASS_ENGINE_GOTBINDER -> bypassSignEngine;
            default -> AppEnv.BYPASS_ENGINE_FPA;
        };
    }

    /**
     * 指定引擎是否支持该档位。
     */
    public static boolean isTypeSupported(int engine, int bypassSignType) {
        return switch (engine) {
            case AppEnv.BYPASS_ENGINE_FPA ->
                    bypassSignType >= AppEnv.BYPASS_SIGN_DISABLE
                            && bypassSignType <= AppEnv.BYPASS_SIGN_MIX;
            case AppEnv.BYPASS_ENGINE_NPATCH ->
                    bypassSignType >= AppEnv.BYPASS_SIGN_DISABLE
                            && bypassSignType <= AppEnv.BYPASS_SIGN_PLT;
            case AppEnv.BYPASS_ENGINE_XPATCH ->
                    bypassSignType >= AppEnv.BYPASS_SIGN_SECCOMP
                            && bypassSignType <= AppEnv.BYPASS_SIGN_PLT;
            // GOTBinder：mix 档的修复版，seccomp + 安全的 binder 改写，只有一个档位
            case AppEnv.BYPASS_ENGINE_GOTBINDER -> bypassSignType == AppEnv.BYPASS_SIGN_SECCOMP;
            default -> false;
        };
    }

    /**
     * 把档位收敛到指定引擎可用的范围，避免跨引擎切换后残留非法值。
     */
    public static int coerceType(int engine, int bypassSignType) {
        return isTypeSupported(engine, bypassSignType) ? bypassSignType : defaultType(engine);
    }

    /** 指定引擎的默认档位。 */
    public static int defaultType(int engine) {
        return AppEnv.BYPASS_SIGN_SECCOMP;
    }

    /**
     * 按当前配置启用对应引擎与等级的签名绕过。
     */
    public static void enable() throws Exception {
        int engine = normalizeEngine(AppEnv.sign_bypass_engine);
        int type = coerceType(engine, AppEnv.sign_bypass_type);
        if (type == AppEnv.BYPASS_SIGN_DISABLE) {
            FPAHook.log0("FPA", "bypass disabled by config");
            return;
        }
        // 三个引擎互斥：每次只启用一个，避免两套 native 机制同时改写同一个 syscall。
        FPAHook.log0("FPA", "bypass select engine=" + engine + " type=" + type);
        SignBypassLevel bypassLevel = switch (engine) {
            case AppEnv.BYPASS_ENGINE_NPATCH -> NpSignBypass.create(type);
            case AppEnv.BYPASS_ENGINE_XPATCH -> XpSignBypass.create(type);
            case AppEnv.BYPASS_ENGINE_GOTBINDER -> new GotBinderSignBypass(type);
            default -> switch (type) {
                case AppEnv.BYPASS_SIGN_SECCOMP -> new LevelOneSignBypass();
                case AppEnv.BYPASS_SIGN_HOOK -> new LevelTwoSignBypass();
                case AppEnv.BYPASS_SIGN_MIX -> new MixSignBypass();
                default -> null;
            };
        };
        if (bypassLevel != null) {
            bypassLevel.enable();
        }
    }
}
