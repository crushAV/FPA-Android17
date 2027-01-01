package fpa.core.signbypass;

/**
 * 过签引擎插件接口：每个引擎独立实现档位校验、默认档位与等级实例化。
 * 由 {@link BypassEngineRegistry} 统一按 id 注册，{@link SignBypass} 通过工厂加载。
 */
interface SignBypassEngine {
    int id();

    String name();

    int defaultType();

    boolean isTypeSupported(int type);

    int coerceType(int type);

    /** 创建指定档位的启用器；type=0 或非法时返回 null。 */
    SignBypassLevel create(int type);
}
