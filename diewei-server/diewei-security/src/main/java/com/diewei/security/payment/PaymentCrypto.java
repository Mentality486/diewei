package com.diewei.security.payment;

import com.diewei.common.port.PaymentGatewayException;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/**
 * 支付通道用到的密码学工具：PEM 读写、RSA-SHA256 签名/验签、AES-256-GCM 解密。
 *
 * <p><b>为什么自己解析 PEM</b>：微信/支付宝商户后台给的是 PEM 文件（PKCS8 或 PKCS1 私钥、
 * X.509 公钥或平台证书）。JDK 原生只认 PKCS8 与 X.509，PKCS1 私钥需要 BouncyCastle 的
 * ASN.1 解析——项目已依赖 {@code bcprov-jdk18on}（与 security 模块同在），故直接支持两种私钥格式，
 * 免得运维拿到 PKCS1 就报「无法解析私钥」。
 *
 * <p>所有方法都是无状态静态方法，便于单元测试直接对着 {@code PaymentCryptoTest} 断言。
 */
public final class PaymentCrypto {

    private PaymentCrypto() {
    }

    /** 读 PEM 私钥（PKCS8 {@code BEGIN PRIVATE KEY} 或 PKCS1 {@code BEGIN RSA PRIVATE KEY}）。 */
    public static PrivateKey loadPrivateKey(Path path) {
        try {
            String pem = Files.readString(path, StandardCharsets.US_ASCII);
            byte[] der = derOf(pem);
            KeyFactory kf = KeyFactory.getInstance("RSA");
            if (pem.contains("BEGIN RSA PRIVATE KEY")) {
                // PKCS1：用 BouncyCastle 解出 CRT 参数再拼成 PKCS8 语义的 key
                org.bouncycastle.asn1.pkcs.RSAPrivateKey rsa =
                        org.bouncycastle.asn1.pkcs.RSAPrivateKey.getInstance(der);
                java.security.spec.RSAPrivateCrtKeySpec spec = new java.security.spec.RSAPrivateCrtKeySpec(
                        rsa.getModulus(), rsa.getPublicExponent(), rsa.getPrivateExponent(),
                        rsa.getPrime1(), rsa.getPrime2(), rsa.getExponent1(),
                        rsa.getExponent2(), rsa.getCoefficient());
                return kf.generatePrivate(spec);
            }
            return kf.generatePrivate(new PKCS8EncodedKeySpec(der));
        } catch (Exception e) {
            throw new PaymentGatewayException("读取私钥失败：" + path + "（" + e.getClass().getSimpleName() + "）", e);
        }
    }

    /** 读 PEM 公钥（{@code BEGIN PUBLIC KEY}）或平台证书（{@code BEGIN CERTIFICATE}）。 */
    public static PublicKey loadPublicKey(Path path) {
        try {
            String pem = Files.readString(path, StandardCharsets.US_ASCII);
            if (pem.contains("BEGIN CERTIFICATE")) {
                CertificateFactory cf = CertificateFactory.getInstance("X.509");
                X509Certificate cert = (X509Certificate) cf.generateCertificate(
                        new java.io.ByteArrayInputStream(pem.getBytes(StandardCharsets.US_ASCII)));
                return cert.getPublicKey();
            }
            return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(derOf(pem)));
        } catch (Exception e) {
            throw new PaymentGatewayException("读取公钥失败：" + path + "（" + e.getClass().getSimpleName() + "）", e);
        }
    }

    /** RSA-SHA256 签名，返回 Base64。 */
    public static String signSha256(PrivateKey key, String content) {
        try {
            Signature sig = Signature.getInstance("SHA256withRSA");
            sig.initSign(key);
            sig.update(content.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(sig.sign());
        } catch (Exception e) {
            throw new PaymentGatewayException("签名失败：" + e.getClass().getSimpleName(), e);
        }
    }

    /** RSA-SHA256 验签。任何异常（含 Base64 非法）都视为验签失败，返回 false，不抛。 */
    public static boolean verifySha256(PublicKey key, String content, String signatureBase64) {
        if (signatureBase64 == null || signatureBase64.isBlank()) {
            return false;
        }
        try {
            Signature sig = Signature.getInstance("SHA256withRSA");
            sig.initVerify(key);
            sig.update(content.getBytes(StandardCharsets.UTF_8));
            return sig.verify(Base64.getDecoder().decode(signatureBase64));
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * AES-256-GCM 解密（微信回调 resource 字段）。
     *
     * @param apiV3Key       32 字节密钥（UTF-8 原样，不做 Base64）
     * @param associatedData 附加认证数据（可为空字符串）
     * @param nonce          12 字节随机串
     * @param ciphertextB64  Base64 密文（末尾 16 字节是 GCM tag）
     */
    public static String aesGcmDecrypt(String apiV3Key, String associatedData, String nonce,
                                       String ciphertextB64) {
        try {
            byte[] key = apiV3Key.getBytes(StandardCharsets.UTF_8);
            if (key.length != 32) {
                throw new PaymentGatewayException("APIv3 密钥长度不是 32 字节");
            }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE,
                    new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(128, nonce.getBytes(StandardCharsets.UTF_8)));
            if (associatedData != null && !associatedData.isEmpty()) {
                cipher.updateAAD(associatedData.getBytes(StandardCharsets.UTF_8));
            }
            byte[] plain = cipher.doFinal(Base64.getDecoder().decode(ciphertextB64));
            return new String(plain, StandardCharsets.UTF_8);
        } catch (PaymentGatewayException e) {
            throw e;
        } catch (Exception e) {
            throw new PaymentGatewayException("回调解密失败：" + e.getClass().getSimpleName(), e);
        }
    }

    private static byte[] derOf(String pem) {
        String base64 = pem.replaceAll("-----BEGIN [^-]+-----", "")
                .replaceAll("-----END [^-]+-----", "")
                .replaceAll("\\s", "");
        return Base64.getDecoder().decode(base64);
    }
}
