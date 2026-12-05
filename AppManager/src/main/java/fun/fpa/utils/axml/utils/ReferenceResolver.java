package fun.fpa.utils.axml.utils;

/**
 * 定义ReferenceResolver相关能力约束。
 */
public interface ReferenceResolver {

    /**
     * 处理resolve相关逻辑。
     */
    int resolve(ValueChunk value, String ref);

}
