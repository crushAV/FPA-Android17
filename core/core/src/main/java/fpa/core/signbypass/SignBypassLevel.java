package fpa.core.signbypass;

/**
 * 单个签名绕过等级的启用逻辑。
 */
interface SignBypassLevel {
    void enable() throws Exception;
}
