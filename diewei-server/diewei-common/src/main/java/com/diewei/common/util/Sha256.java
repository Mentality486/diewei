package com.diewei.common.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * SHA-256 十六进制摘要。
 *
 * <p>用于「只存哈希不存原文」的场合：refresh token、重置令牌、`subject_hash`。
 *
 * <p><b>为什么不用 {@code DigestUtils}</b>：那是 commons-codec，为一个三行的工具类引入
 * 一个新依赖不值得；JDK 自带 {@link MessageDigest} 完全够用。
 *
 * <p><b>这里的哈希不是密码哈希</b>。SHA-256 对高熵随机串（refresh token）是安全的，
 * 因为攻击者无法穷举；对用户密码则<b>不可以</b>——密码哈希必须慢，走 Argon2id。
 */
public final class Sha256 {

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private Sha256() {
    }

    /**
     * 计算 SHA-256 并输出小写十六进制。
     *
     * @param input 待摘要文本（UTF-8）
     * @return 64 个字符的十六进制串
     */
    public static String hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            char[] out = new char[digest.length * 2];
            for (int i = 0; i < digest.length; i++) {
                int v = digest[i] & 0xFF;
                out[i * 2] = HEX[v >>> 4];
                out[i * 2 + 1] = HEX[v & 0x0F];
            }
            return new String(out);
        } catch (NoSuchAlgorithmException e) {
            // 每个 JVM 都必须提供 SHA-256；走到这里说明运行环境被裁剪过
            throw new IllegalStateException("当前 JVM 不支持 SHA-256", e);
        }
    }
}
