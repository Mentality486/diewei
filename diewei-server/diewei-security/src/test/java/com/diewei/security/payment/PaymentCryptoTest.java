package com.diewei.security.payment;

import com.diewei.common.port.PaymentGatewayException;
import org.junit.jupiter.api.Test;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link PaymentCrypto} 的对称/非对称加解密与签名单测。
 *
 * <p>这些不是「样例数据比对」，而是<b>数学自洽性</b>检查：签名能被自己的公钥验过、
 * 被篡改的报文验不过、GCM 解密能还原明文、错误密钥/错 AAD 会失败。
 * 支付链路一旦这里出错，表现是「渠道一直说验签失败」或「回调解不出单号」，
 * 线上极难排查，所以必须有单测兜住。
 */
class PaymentCryptoTest {

    @Test
    void rsaSignAndVerifyRoundTrip() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        KeyPair pair = gen.generateKeyPair();

        String content = "POST\n/v3/pay/transactions/native\n1700000000\nnonce123\n{\"a\":1}\n";
        String signature = PaymentCrypto.signSha256(pair.getPrivate(), content);

        assertThat(signature).isNotBlank();
        assertThat(PaymentCrypto.verifySha256(pair.getPublic(), content, signature)).isTrue();
        // 篡改一个字符就不该验过
        assertThat(PaymentCrypto.verifySha256(pair.getPublic(), content + "x", signature)).isFalse();
        // 空签名不崩、返回 false
        assertThat(PaymentCrypto.verifySha256(pair.getPublic(), content, "")).isFalse();
    }

    @Test
    void aesGcmDecryptRoundTrip() throws Exception {
        byte[] key = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8); // 32 字节
        String plaintext = "{\"trade_state\":\"SUCCESS\",\"out_trade_no\":\"PO20261208120000ABCDEF12\"}";
        String aad = "transaction";
        String nonce = "abcdefghijkl"; // 12 字节

        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce.getBytes(StandardCharsets.UTF_8)));
        cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
        String cipherB64 = Base64.getEncoder().encodeToString(cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8)));

        String decrypted = PaymentCrypto.aesGcmDecrypt(
                new String(key, StandardCharsets.UTF_8), aad, nonce, cipherB64);
        assertThat(decrypted).isEqualTo(plaintext);

        // 错 AAD -> 失败并抛 PaymentGatewayException
        assertThatThrownBy(() -> PaymentCrypto.aesGcmDecrypt(
                new String(key, StandardCharsets.UTF_8), "wrong", nonce, cipherB64))
                .isInstanceOf(PaymentGatewayException.class);
    }

    @Test
    void loadPrivateKeyRejectsGarbage() {
        assertThatThrownBy(() -> PaymentCrypto.loadPrivateKey(java.nio.file.Path.of("/nonexistent/key.pem")))
                .isInstanceOf(PaymentGatewayException.class);
    }
}
