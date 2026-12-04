package com.diewei.security.crypto;

import com.diewei.common.port.SecretCipher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * AES-256-GCM 实现。
 *
 * <p><b>为什么是 GCM 而不是 CBC</b>：CBC 没有认证标签，密文被改动不会报错，
 * 解出来是乱码——密钥场景下「解出来是乱码」比「解密失败」危险得多，因为
 * 调用方会把乱码当密钥发出去，然后在很远的日志里才暴露。GCM 解不开就是解不开。
 *
 * <p><b>主密钥从环境变量读，永不落库</b>（契约明确要求）。{@code AES_MASTER_KEY}
 * 接受两种形态：64 位 hex 或 base64 编码的 32 字节。缺失时 {@link #isConfigured()}
 * 返回 false，BYOK 端点据此回 1612，而不是拿空密钥去加密。
 *
 * <p><b>密钥轮换</b>：密文头一个字节是版本号（当前 1），将来换密钥时可以
 * 「旧版本密文用旧密钥解、写出新版本」，不用停机刷全表。没用上之前，
 * 这个字节的代价可以忽略。
 *
 * <p>密文布局：{@code [1 字节版本][12 字节 IV][密文][16 字节 GCM tag]}，整体 base64。
 * 固定 12 字节 IV 长度是因为 GCM 对其它长度的 IV 会进入不同的 GHASH 派生路径，
 * 兼容性差且没有安全收益。
 */
@Component
public class AesGcmSecretCipher implements SecretCipher {

    private static final Logger log = LoggerFactory.getLogger(AesGcmSecretCipher.class);

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final byte VERSION = 1;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int KEY_BYTES = 32;

    private final SecretKey key;
    private final SecureRandom random = new SecureRandom();

    public AesGcmSecretCipher(@Value("${diewei.crypto.aes-master-key:${AES_MASTER_KEY:}}") String masterKey) {
        this.key = parseKey(masterKey);
        if (key == null) {
            log.warn("AES_MASTER_KEY 未配置或格式非法：BYOK 相关接口将一律返回 1612（BYOK_NOT_ENABLED）。"
                    + "生产环境必须通过环境变量注入 32 字节密钥（64 位 hex 或 base64）。");
        }
    }

    /**
     * 解析主密钥。合法形态：64 位 hex、base64 的 32 字节。
     *
     * <p>不做「短密钥补零」这种事：补零让一个 8 位密码变成 32 字节密钥，
     * 看起来配好了，实际熵只有密码那么多，而且没人会再回来改。
     */
    private static SecretKey parseKey(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        byte[] bytes;
        if (trimmed.matches("[0-9a-fA-F]{64}")) {
            bytes = hexToBytes(trimmed);
        } else {
            try {
                bytes = Base64.getDecoder().decode(trimmed);
            } catch (IllegalArgumentException e) {
                log.error("AES_MASTER_KEY 既不是 64 位 hex 也不是合法 base64，长度={}", trimmed.length());
                return null;
            }
        }
        if (bytes.length != KEY_BYTES) {
            log.error("AES_MASTER_KEY 解码后是 {} 字节，AES-256 要求 32 字节", bytes.length);
            return null;
        }
        return new SecretKeySpec(bytes, "AES");
    }

    private static byte[] hexToBytes(String hex) {
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    @Override
    public boolean isConfigured() {
        return key != null;
    }

    @Override
    public String encrypt(String plaintext) {
        if (key == null) {
            throw new IllegalStateException("AES_MASTER_KEY 未配置");
        }
        if (plaintext == null || plaintext.isEmpty()) {
            throw new IllegalArgumentException("待加密内容不能为空");
        }
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] sealed = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            ByteBuffer buf = ByteBuffer.allocate(1 + IV_BYTES + sealed.length);
            buf.put(VERSION).put(iv).put(sealed);
            return Base64.getEncoder().encodeToString(buf.array());
        } catch (Exception e) {
            // 不把 e.getMessage() 透出去：GCM 的异常消息可能带上 provider 细节
            throw new IllegalStateException("加密失败：" + e.getClass().getSimpleName(), e);
        }
    }

    @Override
    public String decrypt(String ciphertext) {
        if (key == null) {
            throw new IllegalStateException("AES_MASTER_KEY 未配置");
        }
        if (ciphertext == null || ciphertext.isEmpty()) {
            throw new IllegalArgumentException("密文不能为空");
        }
        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(ciphertext);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("密文不是合法 base64");
        }
        if (raw.length < 1 + IV_BYTES + 1) {
            throw new IllegalStateException("密文长度非法：" + raw.length);
        }
        byte version = raw[0];
        if (version != VERSION) {
            // 将来加版本时在这里分派；现在明确报错而不是硬解
            throw new IllegalStateException("不支持的密文版本：" + version);
        }
        try {
            byte[] iv = new byte[IV_BYTES];
            System.arraycopy(raw, 1, iv, 0, IV_BYTES);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] plain = cipher.doFinal(raw, 1 + IV_BYTES, raw.length - 1 - IV_BYTES);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (Exception e) {
            // 密钥换过、密文被改、或换了环境变量：都无法区分，统一报「解不开」
            throw new IllegalStateException("解密失败（密文损坏或主密钥已更换）", e);
        }
    }
}
