package com.diewei.api.billing;

import com.diewei.application.billing.PaymentOrderService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 支付回调（契约 §payments/notify）：{@code auth=NONE}，路径在 {@code PUBLIC_PATHS}。
 *
 * <p><b>应答体必须严格按渠道规定</b>，否则渠道会一直重试：
 * <ul>
 *   <li>微信 APIv3：成功 {@code {"code":"SUCCESS","message":"成功"}} + HTTP 200；
 *       失败要非 200 + {@code {"code":"FAIL","message":"..."}}；</li>
 *   <li>支付宝：成功返回纯文本 {@code success}；失败返回非 200 其它文本。</li>
 * </ul>
 * 因此本控制器<b>不走 {@code ApiResponse} 包装</b>——包装成 {@code {code,message,data}}
 * 会被渠道当成未知格式而无限重试。
 *
 * <p>处理结果由 {@link PaymentOrderService#handleNotify} 判定；这里是纯协议适配。
 */
@RestController
@RequestMapping("/api/v1/payments/notify")
@RequiredArgsConstructor
public class PaymentNotifyController {

    private final PaymentOrderService paymentOrderService;

    /** 微信支付回调。 */
    @PostMapping(value = "/wechat", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> wechat(HttpServletRequest request) {
        boolean ok = paymentOrderService.handleNotify("WECHAT", headersOf(request), readBody(request));
        if (ok) {
            return ResponseEntity.ok("{\"code\":\"SUCCESS\",\"message\":\"成功\"}");
        }
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body("{\"code\":\"FAIL\",\"message\":\"处理失败\"}");
    }

    /** 支付宝回调。 */
    @PostMapping(value = "/alipay", produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> alipay(HttpServletRequest request) {
        boolean ok = paymentOrderService.handleNotify("ALIPAY", headersOf(request), readBody(request));
        if (ok) {
            return ResponseEntity.ok("success");
        }
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("failure");
    }

    /** 兜底：未知渠道。 */
    @PostMapping(value = "/{channel}", produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> unknown(@PathVariable String channel) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body("unknown channel");
    }

    /**
     * 直接读原始请求体。
     *
     * <p>不用 {@code @RequestBody String}：支付宝回调是 {@code application/x-www-form-urlencoded}，
     * 交给消息转换器可能被解析成 {@code MultiValueMap}，拿不到「原样待验签字符串」。
     * 而验签必须对<b>原始字节</b>做，任何转码都可能改变签名结果。
     */
    private static String readBody(HttpServletRequest request) {
        try (java.io.InputStream in = request.getInputStream()) {
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            return "";
        }
    }

    private static Map<String, String> headersOf(HttpServletRequest request) {
        Map<String, String> map = new LinkedHashMap<>();
        for (String name : Collections.list(request.getHeaderNames())) {
            map.put(name, request.getHeader(name));
        }
        return map;
    }
}
