package com.diewei.security.payment;

import com.diewei.common.port.PaymentGateway;
import com.diewei.common.port.PaymentGatewayException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

import java.net.URI;
import com.diewei.common.port.HttpTransport;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Files;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 微信支付 APIv3「Native 下单」实现。
 *
 * <p>选择 Native（返回 {@code code_url} 由前端渲染二维码）而不是 JSAPI/APP：后台与 Web
 * 演示场景没有微信内浏览器环境，二维码最直接；APIv3 的签名/回调加密也是微信目前唯一的
 * 主推形态。
 *
 * <p><b>签名</b>：请求签名串为 {@code METHOD\nURL\nTIMESTAMP\nNONCE\nBODY\n}，
 * 用商户私钥做 RSA-SHA256，Base64 后放进 {@code Authorization: WECHATPAY2-SHA256-RSA2048 ...}。
 * <b>回调验签</b>：用微信支付平台公钥/证书验证 {@code Wechatpay-Signature}，签名串为
 * {@code TIMESTAMP\nNONCE\nBODY\n}；通过后用 APIv3 密钥 AES-256-GCM 解密 {@code resource}。
 *
 * <p>任何上游/网络/解析异常统一收敛成 {@link PaymentGatewayException}。
 */
@Slf4j
public class WechatPayGateway implements PaymentGateway {

    private static final String PATH_NATIVE = "/v3/pay/transactions/native";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";

    private final PaymentProperties.Wechat props;
    private final String notifyUrl;
    private final HttpTransport http;
    private final PrivateKey privateKey;
    private final PublicKey platformPublicKey;

    public WechatPayGateway(PaymentProperties properties, HttpTransport httpTransport) {
        this.props = properties.wechat();
        this.notifyUrl = resolveNotifyUrl(properties.notifyBaseUrl(), "/api/v1/payments/notify/wechat");
        this.http = httpTransport;
        PrivateKey pk = null;
        PublicKey pub = null;
        try {
            if (props.privateKeyPath() != null && !props.privateKeyPath().isBlank()) {
                pk = PaymentCrypto.loadPrivateKey(Path.of(props.privateKeyPath()));
            }
            if (props.platformPublicKeyPath() != null && !props.platformPublicKeyPath().isBlank()) {
                pub = PaymentCrypto.loadPublicKey(Path.of(props.platformPublicKeyPath()));
            }
        } catch (RuntimeException e) {
            log.warn("微信支付密钥加载失败，通道将不可用：{}", e.getMessage());
        }
        this.privateKey = pk;
        this.platformPublicKey = pub;
    }

    @Override
    public String channel() {
        return "WECHAT";
    }

    @Override
    public boolean available() {
        return props.complete() && privateKey != null && platformPublicKey != null && notifyUrl != null;
    }

    @Override
    public CreateOrderResult createOrder(CreateOrderCommand command) {
        try {
            Map<String, Object> amount = Map.of(
                    "total", command.amountCents(),
                    "currency", command.currency() == null ? "CNY" : command.currency());
            Map<String, Object> body = new java.util.LinkedHashMap<>();
            body.put("appid", props.appId());
            body.put("mchid", props.mchId());
            body.put("description", command.subject());
            body.put("out_trade_no", command.orderNo());
            body.put("notify_url", notifyUrl);
            body.put("amount", amount);
            String bodyJson = JSON.writeValueAsString(body);

            String timestamp = String.valueOf(System.currentTimeMillis() / 1000);
            String nonce = randomNonce();
            String message = "POST\n" + PATH_NATIVE + "\n" + timestamp + "\n" + nonce + "\n" + bodyJson + "\n";
            String signature = PaymentCrypto.signSha256(privateKey, message);
            String authorization = "WECHATPAY2-SHA256-RSA2048 mchid=\"" + props.mchId()
                    + "\",nonce_str=\"" + nonce + "\",signature=\"" + signature + "\""
                    + ",timestamp=\"" + timestamp + "\",serial_no=\"" + props.serialNo() + "\"";

            HttpTransport.Response response = http.post(
                    trimSlash(props.baseUrl()) + PATH_NATIVE,
                    java.util.Map.of(
                            "Content-Type", "application/json",
                            "Accept", "application/json",
                            "Authorization", authorization),
                    bodyJson, Duration.ofSeconds(10));
            if (response.status() / 100 != 2) {
                throw new PaymentGatewayException("微信下单失败 HTTP " + response.status()
                        + "：" + abbreviate(response.body()));
            }
            JsonNode node = JSON.readTree(response.body());
            String codeUrl = node.path("code_url").asText(null);
            if (codeUrl == null || codeUrl.isBlank()) {
                throw new PaymentGatewayException("微信下单响应缺少 code_url：" + abbreviate(response.body()));
            }
            return new CreateOrderResult(codeUrl, response.body());
        } catch (PaymentGatewayException e) {
            throw e;
        } catch (Exception e) {
            throw new PaymentGatewayException("微信下单异常：" + e.getClass().getSimpleName() + " " + e.getMessage(), e);
        }
    }

    @Override
    public NotifyResult verifyNotify(Map<String, String> headers, String body) {
        try {
            String timestamp = header(headers, "Wechatpay-Timestamp");
            String nonce = header(headers, "Wechatpay-Nonce");
            String signature = header(headers, "Wechatpay-Signature");
            if (timestamp == null || nonce == null || signature == null) {
                return NotifyResult.fail("缺少微信支付签名头");
            }
            String message = timestamp + "\n" + nonce + "\n" + body + "\n";
            if (!PaymentCrypto.verifySha256(platformPublicKey, message, signature)) {
                return NotifyResult.fail("微信支付回调验签失败");
            }
            JsonNode root = JSON.readTree(body);
            JsonNode resource = root.path("resource");
            String algorithm = resource.path("algorithm").asText("");
            if (!"AEAD_AES_256_GCM".equals(algorithm)) {
                return NotifyResult.fail("不支持的加密算法：" + algorithm);
            }
            String plain = PaymentCrypto.aesGcmDecrypt(
                    props.apiV3Key(),
                    resource.path("associated_data").asText(""),
                    resource.path("nonce").asText(),
                    resource.path("ciphertext").asText());
            JsonNode tx = JSON.readTree(plain);
            String state = tx.path("trade_state").asText("");
            String orderNo = tx.path("out_trade_no").asText(null);
            String tradeNo = tx.path("transaction_id").asText(null);
            long total = tx.path("amount").path("total").asLong(0L);
            if (!"SUCCESS".equals(state)) {
                return NotifyResult.fail("交易状态非 SUCCESS：" + state);
            }
            return NotifyResult.ok(orderNo, tradeNo, total, body);
        } catch (PaymentGatewayException e) {
            return NotifyResult.fail(e.reason());
        } catch (Exception e) {
            return NotifyResult.fail("微信回调解析异常：" + e.getClass().getSimpleName());
        }
    }

    private static String resolveNotifyUrl(String base, String path) {
        if (base != null && !base.isBlank()) {
            return trimSlash(base) + path;
        }
        return null;
    }

    private static String header(Map<String, String> headers, String name) {
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (e.getKey().toLowerCase(Locale.ROOT).equals(name.toLowerCase(Locale.ROOT))) {
                return e.getValue();
            }
        }
        return null;
    }

    private static String randomNonce() {
        StringBuilder sb = new StringBuilder(32);
        for (int i = 0; i < 32; i++) {
            sb.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return sb.toString();
    }

    private static String trimSlash(String s) {
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }

    private static String abbreviate(String s) {
        if (s == null) {
            return "";
        }
        return s.length() > 300 ? s.substring(0, 300) + "..." : s;
    }

    /** 供测试/探针调用：判断配置文件是否存在（不读内容）。 */
    static boolean fileExists(String path) {
        return path != null && Files.isReadable(Path.of(path));
    }

    /** 供单测构造使用：空的 header map。 */
    static Map<String, String> emptyHeaders() {
        return new HashMap<>();
    }

    static String base64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }
}
