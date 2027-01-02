package fpa.core.signbypass;

/**
 * 单个签名绕过等级的启用逻辑。
 */
public interface SignBypassLevel {
    /**
     * @return true 当前档位已生效（或有意只保留 Java 层）；false 关键 native 重定向失败。
     */
    boolean enable() throws Exception;
}
