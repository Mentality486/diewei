package com.diewei.security.crypto;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AES-256-GCM 加解密的边界行为。
 *
 * <p>挑这几条的理由：密钥这条路一旦出错，出错方式是<b>静默</b>的——
 * 密钥配错时 {@code isConfigured()} 返回 false，所有 BYOK 请求都变成
 * 1612「服务端未启用自带 Key」，用户会去翻功能开关，而真正的原因是
 * 环境变量少了 3 个字符。所以「非法密钥必须被识别成未配置」这件事
 * 值得单独钉住。
 */
class AesGcmSecretCipherTest {

    /** 32 字节的 base64（43 字符，带一个 = 补齐到 44）。 */
    private static final String KEY_B64 = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes());

    private static AesGcmSecretCipher cipher(String masterKey) {
        return new AesGcmSecretCipher(masterKey);
    }

    // ------------------------------------------------------------------
    // 密钥形态
    // ------------------------------------------------------------------

    @Test
    @DisplayName("base64 的 32 字节密钥可用")
    void acceptsBase64Key() {
        AesGcmSecretCipher c = cipher(KEY_B64);
        assertTrue(c.isConfigured());
    }

    @Test
    @DisplayName("64 位 hex 密钥可用")
    void acceptsHexKey() {
        AesGcmSecretCipher c = cipher("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef");
        assertTrue(c.isConfigured());
    }

    @Test
    @DisplayName("缺失/空白/非法密钥一律视为未配置，绝不拿空密钥去加密")
    void rejectsMissingOrInvalidKey() {
        assertFalse(cipher(null).isConfigured());
        assertFalse(cipher("").isConfigured());
        assertFalse(cipher("   ").isConfigured());
        // 26 字符的占位值——docker/.env.example 里原本就是这个长度
        assertFalse(cipher("change-me-32-bytes-base64").isConfigured());
        // 合法 base64 但解出来不是 32 字节
        assertFalse(cipher(Base64.getEncoder().encodeToString("short".getBytes())).isConfigured());
    }

    @Test
    @DisplayName("未配置时 encrypt/decrypt 抛 IllegalStateException，而不是产出可用的假密文")
    void unconfiguredThrows() {
        AesGcmSecretCipher c = cipher(null);
        assertThrows(IllegalStateException.class, () -> c.encrypt("sk-abc"));
        assertThrows(IllegalStateException.class, () -> c.decrypt("whatever"));
    }

    // ------------------------------------------------------------------
    // 往返与随机性
    // ------------------------------------------------------------------

    @Test
    @DisplayName("加密后可解回原文（含中文与特殊字符）")
    void roundTrip() {
        AesGcmSecretCipher c = cipher(KEY_B64);
        for (String plain : new String[]{"sk-abc123", "含中文的密钥说明", "a".repeat(512), "!@#$%^&*()_+-="}) {
            assertEquals(plain, c.decrypt(c.encrypt(plain)), "往返失败：" + plain);
        }
    }

    @Test
    @DisplayName("同一明文两次加密结果不同（IV 随机），但都能解回同一原文")
    void ivIsRandom() {
        AesGcmSecretCipher c = cipher(KEY_B64);
        String a = c.encrypt("sk-same-plaintext");
        String b = c.encrypt("sk-same-plaintext");
        assertNotEquals(a, b, "两次加密相同明文必须不同——否则能看出两个 Key 是否相同");
        assertEquals("sk-same-plaintext", c.decrypt(a));
        assertEquals("sk-same-plaintext", c.decrypt(b));
    }

    @Test
    @DisplayName("密文不含明文片段")
    void ciphertextDoesNotLeakPlaintext() {
        AesGcmSecretCipher c = cipher(KEY_B64);
        String plain = "sk-very-secret-value-1234";
        String encrypted = c.encrypt(plain);
        assertFalse(encrypted.contains("sk-very"), "密文里不能出现明文前缀");
        assertFalse(encrypted.contains("1234"), "密文里不能出现明文后缀");
    }

    @Test
    @DisplayName("密文长度 = 1 版本字节 + 12 IV + 明文 + 16 tag，再 base64")
    void ciphertextLayout() {
        AesGcmSecretCipher c = cipher(KEY_B64);
        String plain = "0123456789"; // 10 字节
        String encrypted = c.encrypt(plain);
        byte[] raw = Base64.getDecoder().decode(encrypted);
        assertEquals(1 + 12 + 10 + 16, raw.length);
        assertEquals(1, raw[0], "首字节是版本号");
    }

    // ------------------------------------------------------------------
    // 损坏与换钥
    // ------------------------------------------------------------------

    @Test
    @DisplayName("密文被篡改：GCM 认证失败，抛异常而不是返回乱码")
    void tamperedCiphertextFails() {
        AesGcmSecretCipher c = cipher(KEY_B64);
        byte[] raw = Base64.getDecoder().decode(c.encrypt("sk-tamper-me"));
        raw[raw.length - 1] ^= 0x01; // 翻转 tag 的最后一字节
        String tampered = Base64.getEncoder().encodeToString(raw);
        assertThrows(IllegalStateException.class, () -> c.decrypt(tampered),
                "篡改必须解不开——CBC 那种「解出乱码」会把乱码当密钥发出去");
    }

    @Test
    @DisplayName("换了主密钥：旧密文解不开（报错而非静默给出错误明文）")
    void wrongKeyFails() {
        AesGcmSecretCipher a = cipher(KEY_B64);
        AesGcmSecretCipher b = cipher(Base64.getEncoder()
                .encodeToString("ffffffffffffffffffffffffffffffff".getBytes()));
        String encrypted = a.encrypt("sk-secret");
        assertThrows(IllegalStateException.class, () -> b.decrypt(encrypted));
    }

    @Test
    @DisplayName("不支持的密文版本号：明确报错，不硬解")
    void unsupportedVersionFails() {
        AesGcmSecretCipher c = cipher(KEY_B64);
        byte[] raw = Base64.getDecoder().decode(c.encrypt("sk-x"));
        raw[0] = 9;
        String bad = Base64.getEncoder().encodeToString(raw);
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> c.decrypt(bad));
        assertTrue(e.getMessage().contains("版本"), "错误信息应指出是版本问题");
    }

    @Test
    @DisplayName("非 base64 密文：报错")
    void invalidBase64Fails() {
        AesGcmSecretCipher c = cipher(KEY_B64);
        assertThrows(IllegalStateException.class, () -> c.decrypt("not-base64!!!"));
    }

    @Test
    @DisplayName("空明文/空密文被拒（加密空串没有意义，且会掩盖调用方 bug）")
    void emptyInputsRejected() {
        AesGcmSecretCipher c = cipher(KEY_B64);
        assertThrows(IllegalArgumentException.class, () -> c.encrypt(""));
        assertThrows(IllegalArgumentException.class, () -> c.encrypt(null));
        assertThrows(IllegalArgumentException.class, () -> c.decrypt(""));
        assertThrows(IllegalArgumentException.class, () -> c.decrypt(null));
    }
}
