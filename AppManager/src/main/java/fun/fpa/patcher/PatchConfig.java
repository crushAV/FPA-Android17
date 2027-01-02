package fun.fpa.patcher;

import java.util.List;

/**
 * PatchConfig 配置类，负责承载或管理相关配置。
 */
public class PatchConfig {
    public static final int HOOK_CORE_LSPLANT = 0;
    public static final int HOOK_CORE_PINE = 1;
    public static final int HOOK_CORE_LSPLANT_NOINLINE = 2;

    /** 过签引擎。各引擎的档位各自独立，由 bypass_sign_type 在引擎内解释。 */
    public static final int BYPASS_ENGINE_FPA = 0;
    public static final int BYPASS_ENGINE_NPATCH = 1;
    public static final int BYPASS_ENGINE_XPATCH = 2;
    /** Binder 层过签：拦截 libbinder ioctl，原地改写 PM 查询应答。 */
    public static final int BYPASS_ENGINE_GOTBINDER = 3;

    public static final int BYPASS_SIGN_DISABLE = 0;
    public static final int BYPASS_SIGN_SECCOMP = 1;
    public static final int BYPASS_SIGN_HOOK = 2;
    public static final int BYPASS_SIGN_MIX = 3;

    /** XPatch 引擎独有的 GOT/PLT 档，FPA 引擎没有对应实现。 */
    public static final int BYPASS_SIGN_PLT = 4;
    /** FPA 强档：mix seccomp + 原地 binder + 完整 Java 覆盖（Android 17 推荐）。 */
    public static final int BYPASS_SIGN_STRONG = 5;

    /** 过签增强模式：auto 按引擎自动选择 / on 强制全量 / off 关闭。 */
    public String bypass_sign_enhance_mode = "auto";

    public SignConfig signaturePath;
    public String sourceApkPath;
    public List<String> splitApkPaths;
    public String targetApkPath;


    public String packageName;
    public long patch_version_code;
    public int hook_core = HOOK_CORE_LSPLANT;
    public int bypass_sign_engine = BYPASS_ENGINE_FPA;
    public int bypass_sign_type = BYPASS_SIGN_SECCOMP;

    public boolean inject_file_provider;

    /** 独立模式：补丁包不依赖 FPA 管理器运行，可以不选任何模块。 */
    public boolean standalone;

    /** 内置模块：随补丁包一起分发、运行时从包内加载。 */
    public final List<EmbeddedModule> embeddedModules = new java.util.ArrayList<>();

    /**
     * 一个要内置进补丁包的模块。
     */
    public static class EmbeddedModule {
        public String packageName;
        public String apkPath;
        public int apiLevel;

        public EmbeddedModule(String packageName, String apkPath, int apiLevel) {
            this.packageName = packageName;
            this.apkPath = apkPath;
            this.apiLevel = apiLevel;
        }
    }

    protected byte[] patched_axml;
    protected String old_appComponentName;
    protected String old_sign;
    /** 抖音档把注入点从 appComponentFactory 换成了 application，需要记住原名。 */
    protected String old_application_name;
    public boolean useDynamicLoader;
    public long real_version_code;

    public String extra_app_apk_path;

    /**
     * 本配置是否需要把原包（fpa/source.apk）嵌进产物。
     * 逻辑需与运行时 AppEnv.needsOriginApk() 保持一致。
     */
    public boolean needsOriginApk() {
        if (useDynamicLoader) {
            return true;
        }
        return bypass_sign_type > BYPASS_SIGN_DISABLE;
    }

    public static int normalizeHookCore(int hookCore) {
        return switch (hookCore) {
            case HOOK_CORE_LSPLANT, HOOK_CORE_PINE, HOOK_CORE_LSPLANT_NOINLINE -> hookCore;
            default -> HOOK_CORE_LSPLANT;
        };
    }

    public static int normalizeBypassEngine(int bypassEngine) {
        return switch (bypassEngine) {
            case BYPASS_ENGINE_FPA, BYPASS_ENGINE_NPATCH,
                 BYPASS_ENGINE_XPATCH, BYPASS_ENGINE_GOTBINDER -> bypassEngine;
            default -> BYPASS_ENGINE_FPA;
        };
    }

    /**
     * 归一化档位。档位编号在不同引擎下含义不同，必须跟引擎一起收敛。
     * 无引擎上下文时（旧产物字段缺省），按 FPA 引擎处理。
     */
    public static int normalizeBypassSignType(int bypassSignType) {
        return coerceBypassType(BYPASS_ENGINE_FPA, bypassSignType);
    }

    /**
     * 归一化档位：先按引擎校验，再在引擎内收敛。
     */
    public static int normalizeBypassSignType(int engine, int bypassSignType) {
        return coerceBypassType(normalizeBypassEngine(engine), bypassSignType);
    }

    /** 各引擎支持的档位，用于接口校验与配置页联动。 */
    public static boolean isBypassTypeSupported(int engine, int bypassSignType) {
        return switch (engine) {
            // FPA：none / seccomp / hook / mix / strong
            case BYPASS_ENGINE_FPA -> (bypassSignType >= BYPASS_SIGN_DISABLE
                    && bypassSignType <= BYPASS_SIGN_MIX)
                    || bypassSignType == BYPASS_SIGN_STRONG;
            // NPatch：lv0 none / lv1 basic / lv2 high / lv3 extreme / lv4 seccomp
            case BYPASS_ENGINE_NPATCH -> bypassSignType >= BYPASS_SIGN_DISABLE
                    && bypassSignType <= BYPASS_SIGN_PLT;
            // XPatch：0 none / 1 seccomp / 2 dobby / 3 mix / 4 plt（对齐上游 normalizeType 0..4）
            case BYPASS_ENGINE_XPATCH -> bypassSignType >= BYPASS_SIGN_DISABLE
                    && bypassSignType <= BYPASS_SIGN_PLT;
            // GOTBinder：mix 档的修复版，seccomp + 安全的 binder 改写，只有一个档位
            case BYPASS_ENGINE_GOTBINDER -> bypassSignType == BYPASS_SIGN_SECCOMP;
            default -> false;
        };
    }

    /** 把档位收敛到指定引擎可用的范围，避免跨引擎切换后残留非法值。 */
    public static int coerceBypassType(int engine, int bypassSignType) {
        if (isBypassTypeSupported(engine, bypassSignType)) {
            return bypassSignType;
        }
        return defaultBypassType(engine);
    }

    /** 指定引擎的默认档位。 */
    public static int defaultBypassType(int engine) {
        return BYPASS_SIGN_SECCOMP;
    }

    /** 归一化过签增强模式，未知值回落到 auto。 */
    public static String normalizeBypassEnhanceMode(String mode) {
        if (mode == null) return "auto";
        String normalized = mode.trim().toLowerCase(java.util.Locale.ROOT);
        return switch (normalized) {
            case "off", "on", "auto" -> normalized;
            default -> "auto";
        };
    }

    /**
     * 语义别名解析（与 core 的 BypassAlias 表保持一致）。
     * 例如 seccomp_only / hook_only / mix / got_plt / binder_safe，
     * 打包与启动配置同时写数值档位和 bypass_sign_alias，避免跨引擎语义混淆。
     * 未知或该引擎不支持的别名返回 -1。
     */
    public static int resolveBypassAlias(int engine, String alias) {
        if (alias == null) return -1;
        String a = alias.trim().toLowerCase(java.util.Locale.ROOT).replace('-', '_');
        int type;
        switch (normalizeBypassEngine(engine)) {
            case BYPASS_ENGINE_FPA -> {
                type = switch (a) {
                    case "off", "none", "disable", "disabled" -> BYPASS_SIGN_DISABLE;
                    case "seccomp", "seccomp_only", "basic" -> BYPASS_SIGN_SECCOMP;
                    case "hook", "hook_only", "dobby" -> BYPASS_SIGN_HOOK;
                    case "mix", "full" -> BYPASS_SIGN_MIX;
                    case "strong", "max", "strong_android17", "android17" -> BYPASS_SIGN_STRONG;
                    default -> -1;
                };
            }
            case BYPASS_ENGINE_NPATCH -> {
                type = switch (a) {
                    case "off", "none", "disable", "disabled" -> BYPASS_SIGN_DISABLE;
                    case "basic", "seccomp_only", "seccomp" -> BYPASS_SIGN_SECCOMP;
                    case "high", "hook_only", "dobby" -> BYPASS_SIGN_HOOK;
                    case "extreme", "mix", "full" -> BYPASS_SIGN_MIX;
                    case "seccomp_v", "seccomp_plt", "plt" -> BYPASS_SIGN_PLT;
                    default -> -1;
                };
            }
            case BYPASS_ENGINE_XPATCH -> {
                type = switch (a) {
                    case "seccomp", "seccomp_only", "basic" -> BYPASS_SIGN_SECCOMP;
                    case "hook", "hook_only", "dobby" -> BYPASS_SIGN_HOOK;
                    case "mix", "full" -> BYPASS_SIGN_MIX;
                    case "plt", "got_plt", "got_plt_only" -> BYPASS_SIGN_PLT;
                    case "off", "none", "disable", "disabled" -> BYPASS_SIGN_DISABLE;
                    default -> -1;
                };
            }
            case BYPASS_ENGINE_GOTBINDER -> {
                type = ("binder_safe".equals(a) || "mix".equals(a)
                        || "seccomp_only".equals(a) || "seccomp".equals(a))
                        ? BYPASS_SIGN_SECCOMP : -1;
            }
            default -> type = -1;
        }
        return isBypassTypeSupported(engine, type) ? type : -1;
    }

    public static String describeBypassEngine(int engine) {
        return switch (normalizeBypassEngine(engine)) {
            case BYPASS_ENGINE_FPA -> "fpa";
            case BYPASS_ENGINE_NPATCH -> "npatch";
            case BYPASS_ENGINE_XPATCH -> "xpatch";
            case BYPASS_ENGINE_GOTBINDER -> "gotbinder";
            default -> "fpa";
        };
    }

    /** 数值档位转稳定语义别名，写入 config.json 的 bypass_sign_alias。 */
    public static String describeBypassAlias(int engine, int type) {
        if (!isBypassTypeSupported(engine, type)) {
            return "invalid";
        }
        return switch (engine) {
            case BYPASS_ENGINE_FPA -> switch (type) {
                case BYPASS_SIGN_DISABLE -> "off";
                case BYPASS_SIGN_SECCOMP -> "seccomp_only";
                case BYPASS_SIGN_HOOK -> "hook_only";
                case BYPASS_SIGN_MIX -> "mix";
                case BYPASS_SIGN_STRONG -> "strong";
                default -> "invalid";
            };
            case BYPASS_ENGINE_NPATCH -> switch (type) {
                case BYPASS_SIGN_DISABLE -> "off";
                case BYPASS_SIGN_SECCOMP -> "basic";
                case BYPASS_SIGN_HOOK -> "high";
                case BYPASS_SIGN_MIX -> "extreme";
                default -> "seccomp_v";
            };
            case BYPASS_ENGINE_XPATCH -> switch (type) {
                case BYPASS_SIGN_DISABLE -> "off";
                case BYPASS_SIGN_SECCOMP -> "seccomp_only";
                case BYPASS_SIGN_HOOK -> "hook_only";
                case BYPASS_SIGN_MIX -> "mix";
                default -> "got_plt";
            };
            case BYPASS_ENGINE_GOTBINDER -> "binder_safe";
            default -> "invalid";
        };
    }

    /**
     * 打包阶段静态校验 engine + type 组合；非法直接抛异常终止 Patch，不再静默收敛。
     */
    public static void validateBypassCombination(int engine, int type) {
        int normalizedEngine = normalizeBypassEngine(engine);
        if (normalizedEngine != engine || !isBypassTypeSupported(engine, type)) {
            throw new IllegalArgumentException("非法过签组合: engine=" + engine + " type=" + type
                    + "（可用组合见 PatchConfig.isBypassTypeSupported）");
        }
    }
}
