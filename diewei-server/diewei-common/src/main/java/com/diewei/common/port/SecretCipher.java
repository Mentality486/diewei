package com.diewei.common.port;

/**
 * 对称加解密端口：只用于「必须能还原」的密钥材料（用户自带 API Key 等）。
 *
 * <p><b>为什么不给通用 encrypt/decrypt 语义</b>：这个方法只能用于密钥这种
 * 「整块、短、必须原样还原」的数据。把通用加解密暴露出去，迟早有人拿它
 * 加密正文——那会绕开对象存储、绕开全文检索、也让「删除即物理删除」失效。
 * 方法名带 {@code Secret} 是刻意的约束。
 *
 * <p><b>密文格式</b>：实现负责把 IV、密文、认证标签打包成单串（base64）。
 * 调用方不做拼接——让调用方拼格式意味着每个调用点都可能拼错，
 * 而解密失败在密钥场景下是很晚才会被发现的问题。
 */
public interface SecretCipher {

    /**
     * 加密。
     *
     * @param plaintext 明文，不得为空
     * @return 自包含密文（含 IV 与认证标签），可安全落库
     * @throws IllegalStateException 主密钥缺失或配置非法
     */
    String encrypt(String plaintext);

    /**
     * 解密。
     *
     * @param ciphertext {@link #encrypt(String)} 的产物
     * @return 明文
     * @throws IllegalStateException 主密钥缺失；密文被篡改或被别的密钥加密
     */
    String decrypt(String ciphertext);

    /**
     * 主密钥是否可用。配置缺失时为 false——此时 BYOK 相关端点必须直接拒绝
     * （1612），而不是拿一个空密钥去加密。
     */
    boolean isConfigured();
}
