





package fun.fpa.utils.async;

/**
 * 定义XAsyncCallVoid相关能力约束。
 */
public interface XAsyncCallVoid<TYPE> {
    /**
     * 处理call相关逻辑。
     */
    void call(TYPE t);
}
