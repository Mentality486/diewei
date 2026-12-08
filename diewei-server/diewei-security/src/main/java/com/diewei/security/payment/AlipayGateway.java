package com.diewei.security.payment;

import com.diewei.common.port.PaymentGateway;
import com.diewei.common.port.PaymentGatewayException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import com.diewei.common.port.HttpTransport;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.time.Duration;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.StringJoiner;
import java.util.TreeMap;

/**
 * 支付宝「当面付 - 扫码支付（{@code alipay.trade.precreate}）」实现。
 *
 * <p>选 {@code precreate}（返回 {@code qr_code}）而非 {@code page.pay}：Web/后台演示没有
 * 跳转收银台的环境，二维码最直接；参数也最少（只需要 out_trade_no / total_amount / subject）。
 *
 * <p><b>签名</b>：把非空参数（sign 除外）按 key 升序拼成 {@code k1=v1&k2=v2}，
 * 用应用私钥 RSA-SHA256 签名，Base64 后作为 {@code sign}，{@code sign_type=RSA2}。
 * <b>回调验签</b>：同样规则（去掉 sign、sign_type）用支付宝公钥验证 {@code sign}。
 *
 * <p>支付宝金额单位是「元」（两位小数），本类在边界处换算成「分」，与平台内部一致。
 */
@Slf4j
public class AlipayGateway implements PaymentGateway {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final PaymentProperties.Alipay props;
    private final String notifyUrl;
    private final HttpTransport http;
    private final PrivateKey privateKey;
    private final PublicKey alipayPublicKey;

    public AlipayGateway(PaymentProperties properties, HttpTransport httpTransport) {
        this.props = properties.alipay();
        String url = props.notifyUrl();
        if ((url == null || url.isBlank()) && properties.notifyBaseUrl() != null) {
            url = trimSlash(properties.notifyBaseUrl()) + "/api/v1/payments/notify/alipay";
        }
        this.notifyUrl = url;
        this.http = httpTransport;
        PrivateKey pk = null;
        PublicKey pub = null;
        try {
            if (props.privateKeyPath() != null && !props.privateKeyPath().isBlank()) {
                pk = PaymentCrypto.loadPrivateKey(Path.of(props.privateKeyPath()));
            }
            if (props.alipayPublicKeyPath() != null && !props.alipayPublicKeyPath().isBlank()) {
                pub = PaymentCrypto.loadPublicKey(Path.of(props.alipayPublicKeyPath()));
            }
        } catch (RuntimeException e) {
            log.warn("支付宝密钥加载失败，通道将不可用：{}", e.getMessage());
        }
        this.privateKey = pk;
        this.alipayPublicKey = pub;
    }

    @Override
    public String channel() {
        return "ALIPAY";
    }

    @Override
    public boolean available() {
        return props.complete() && privateKey != null && alipayPublicKey != null && notifyUrl != null;
    }

    @Override
    public CreateOrderResult createOrder(CreateOrderCommand command) {
        try {
            String totalYuan = BigDecimal.valueOf(command.amountCents())
                    .movePointLeft(2).setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
            Map<String, Object> biz = new LinkedHashMap<>();
            biz.put("out_trade_no", command.orderNo());
            biz.put("total_amount", totalYuan);
            biz.put("subject", command.subject());

            Map<String, String> params = new TreeMap<>();
            params.put("app_id", props.appId());
            params.put("method", "alipay.trade.precreate");
            params.put("format", "JSON");
            params.put("charset", "utf-8");
            params.put("sign_type", "RSA2");
            params.put("timestamp", ZonedDateTime.now(SHANGHAI).format(TS));
            params.put("version", "1.0");
            params.put("notify_url", notifyUrl);
            params.put("biz_content", JSON.writeValueAsString(biz));

            String signContent = signContent(params);
            String sign = PaymentCrypto.signSha256(privateKey, signContent);
            params.put("sign", sign);

            String form = toForm(params);
            HttpTransport.Response response = http.post(
                    props.baseUrl(),
                    java.util.Map.of("Content-Type", "application/x-www-form-urlencoded;charset=utf-8"),
                    form, Duration.ofSeconds(10));
            if (response.status() / 100 != 2) {
                throw new PaymentGatewayException("支付宝下单失败 HTTP " + response.status()
                        + "：" + abbreviate(response.body()));
            }
            JsonNode node = JSON.readTree(response.body()).path("alipay_trade_precreate_response");
            String code = node.path("code").asText("");
            if (!"10000".equals(code)) {
                throw new PaymentGatewayException("支付宝下单返回失败 code=" + code
                        + " sub=" + node.path("sub_code").asText("")
                        + " msg=" + node.path("sub_msg").asText(node.path("msg").asText("")));
            }
            String qr = node.path("qr_code").asText(null);
            if (qr == null || qr.isBlank()) {
                throw new PaymentGatewayException("支付宝下单响应缺少 qr_code：" + abbreviate(response.body()));
            }
            return new CreateOrderResult(qr, response.body());
        } catch (PaymentGatewayException e) {
            throw e;
        } catch (Exception e) {
            throw new PaymentGatewayException("支付宝下单异常：" + e.getClass().getSimpleName() + " " + e.getMessage(), e);
        }
    }

    @Override
    public NotifyResult verifyNotify(Map<String, String> headers, String body) {
        try {
            Map<String, String> params = parseForm(body);
            String sign = params.get("sign");
            if (sign == null || sign.isBlank()) {
                return NotifyResult.fail("缺少支付宝 sign");
            }
            Map<String, String> forVerify = new TreeMap<>(params);
            forVerify.remove("sign");
            forVerify.remove("sign_type");
            String content = signContent(forVerify);
            if (!PaymentCrypto.verifySha256(alipayPublicKey, content, sign)) {
                return NotifyResult.fail("支付宝回调验签失败");
            }
            String tradeStatus = params.getOrDefault("trade_status", "");
            if (!"TRADE_SUCCESS".equals(tradeStatus) && !"TRADE_FINISHED".equals(tradeStatus)) {
                return NotifyResult.fail("交易状态非成功：" + tradeStatus);
            }
            String orderNo = params.get("out_trade_no");
            String tradeNo = params.get("trade_no");
            long cents = new BigDecimal(params.getOrDefault("total_amount", "0"))
                    .movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).longValueExact();
            return NotifyResult.ok(orderNo, tradeNo, cents, body);
        } catch (PaymentGatewayException e) {
            return NotifyResult.fail(e.reason());
        } catch (Exception e) {
            return NotifyResult.fail("支付宝回调解析异常：" + e.getClass().getSimpleName());
        }
    }

    /** 按支付宝规则生成待签名串：key 升序，跳过空值与 sign/sign_type。 */
    static String signContent(Map<String, String> params) {
        StringJoiner joiner = new StringJoiner("&");
        for (Map.Entry<String, String> e : new TreeMap<>(params).entrySet()) {
            String k = e.getKey();
            String v = e.getValue();
            if (k == null || v == null || v.isEmpty() || "sign".equals(k) || "sign_type".equals(k)) {
                continue;
            }
            joiner.add(k + "=" + v);
        }
        return joiner.toString();
    }

    private static String toForm(Map<String, String> params) {
        StringJoiner joiner = new StringJoiner("&");
        for (Map.Entry<String, String> e : params.entrySet()) {
            joiner.add(URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "="
                    + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8));
        }
        return joiner.toString();
    }

    private static Map<String, String> parseForm(String body) {
        Map<String, String> map = new LinkedHashMap<>();
        if (body == null || body.isBlank()) {
            return map;
        }
        for (String pair : body.split("&")) {
            int idx = pair.indexOf('=');
            if (idx <= 0) {
                continue;
            }
            String k = URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8);
            String v = URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8);
            map.put(k, v);
        }
        return map;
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
}
