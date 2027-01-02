package fpa.core.signbypass;

import java.util.Locale;

/**
 * 过签引擎/档位的语义别名解析。纯 Java、无 Android 依赖，便于单测与打包期复用。
 * 数值档位仍写入 config.json 的 bypass_sign_engine / bypass_sign_type；
 * 同时写入 bypass_sign_alias，启动时优先按别名解析并校验组合合法性。
 */
public final class BypassAlias {
    public static final int ENGINE_FPA = 0;
    public static final int ENGINE_NPATCH = 1;
    public static final int ENGINE_XPATCH = 2;
    public static final int ENGINE_GOTBINDER = 3;

    private static final int TYPE_DISABLE = 0;
    private static final int TYPE_SECCOMP = 1;
    private static final int TYPE_HOOK = 2;
    private static final int TYPE_MIX = 3;
    private static final int TYPE_PLT = 4;
    private static final int TYPE_STRONG = 5;

    private BypassAlias() {
    }

    public static int resolveEngine(String alias) {
        if (alias == null) return -1;
        String a = alias.trim().toLowerCase(Locale.ROOT).replace('-', '_');
        return switch (a) {
            case "fpa", "default" -> ENGINE_FPA;
            case "npatch", "np" -> ENGINE_NPATCH;
            case "xpatch", "xp" -> ENGINE_XPATCH;
            case "gotbinder", "got_binder", "binder_safe" -> ENGINE_GOTBINDER;
            default -> -1;
        };
    }

    public static boolean isLegalCombination(int engine, int type) {
        return switch (engine) {
            case ENGINE_FPA -> (type >= TYPE_DISABLE && type <= TYPE_MIX) || type == TYPE_STRONG;
            case ENGINE_NPATCH -> type >= TYPE_DISABLE && type <= TYPE_PLT;
            case ENGINE_XPATCH -> type >= TYPE_DISABLE && type <= TYPE_PLT;
            case ENGINE_GOTBINDER -> type == TYPE_SECCOMP;
            default -> false;
        };
    }

    /** 把语义别名解析成指定引擎的数值档位；未知或该引擎不支持时返回 -1。 */
    public static int resolveType(int engine, String alias) {
        if (alias == null) return -1;
        String a = alias.trim().toLowerCase(Locale.ROOT).replace('-', '_');
        int type;
        switch (engine) {
            case ENGINE_FPA -> {
                type = switch (a) {
                    case "off", "none", "disable", "disabled" -> TYPE_DISABLE;
                    case "seccomp", "seccomp_only", "basic" -> TYPE_SECCOMP;
                    case "hook", "hook_only", "dobby" -> TYPE_HOOK;
                    case "mix", "full" -> TYPE_MIX;
                    case "strong", "max", "strong_android17", "android17" -> TYPE_STRONG;
                    default -> -1;
                };
            }
            case ENGINE_NPATCH -> {
                type = switch (a) {
                    case "off", "none", "disable", "disabled" -> TYPE_DISABLE;
                    case "basic", "seccomp_only", "seccomp" -> TYPE_SECCOMP;
                    case "high", "hook_only", "dobby" -> TYPE_HOOK;
                    case "extreme", "mix", "full" -> TYPE_MIX;
                    case "seccomp_v", "seccomp_plt", "plt" -> TYPE_PLT;
                    default -> -1;
                };
            }
            case ENGINE_XPATCH -> {
                type = switch (a) {
                    case "seccomp", "seccomp_only", "basic" -> TYPE_SECCOMP;
                    case "hook", "hook_only", "dobby" -> TYPE_HOOK;
                    case "mix", "full" -> TYPE_MIX;
                    case "plt", "got_plt", "got_plt_only" -> TYPE_PLT;
                    case "off", "none", "disable", "disabled" -> TYPE_DISABLE;
                    default -> -1;
                };
            }
            case ENGINE_GOTBINDER -> {
                type = ("binder_safe".equals(a) || "mix".equals(a) || "seccomp_only".equals(a)
                        || "seccomp".equals(a)) ? TYPE_SECCOMP : -1;
            }
            default -> type = -1;
        }
        return isLegalCombination(engine, type) ? type : -1;
    }

    /** 数值档位转稳定的语义别名（写入 config.json 的 bypass_sign_alias）。 */
    public static String describeType(int engine, int type) {
        if (!isLegalCombination(engine, type)) return "invalid";
        return switch (engine) {
            case ENGINE_FPA -> switch (type) {
                case TYPE_DISABLE -> "off";
                case TYPE_SECCOMP -> "seccomp_only";
                case TYPE_HOOK -> "hook_only";
                case TYPE_MIX -> "mix";
                case TYPE_STRONG -> "strong";
                default -> "invalid";
            };
            case ENGINE_NPATCH -> switch (type) {
                case TYPE_DISABLE -> "off";
                case TYPE_SECCOMP -> "basic";
                case TYPE_HOOK -> "high";
                case TYPE_MIX -> "extreme";
                default -> "seccomp_v";
            };
            case ENGINE_XPATCH -> switch (type) {
                case TYPE_DISABLE -> "off";
                case TYPE_SECCOMP -> "seccomp_only";
                case TYPE_HOOK -> "hook_only";
                case TYPE_MIX -> "mix";
                default -> "got_plt";
            };
            case ENGINE_GOTBINDER -> "binder_safe";
            default -> "invalid";
        };
    }

    public static String describeEngine(int engine) {
        return switch (engine) {
            case ENGINE_FPA -> "fpa";
            case ENGINE_NPATCH -> "npatch";
            case ENGINE_XPATCH -> "xpatch";
            case ENGINE_GOTBINDER -> "gotbinder";
            default -> "unknown";
        };
    }
}
