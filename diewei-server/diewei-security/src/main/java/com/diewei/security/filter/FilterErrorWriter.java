package com.diewei.security.filter;

import com.diewei.common.api.ErrorCode;
import com.diewei.common.api.RequestIdHolder;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.Map;

/**
 * 过滤器内直接写错误响应。
 *
 * <p><b>为什么不抛异常交给 {@code @RestControllerAdvice}</b>：过滤器在 DispatcherServlet
 * 之前执行，{@code @ExceptionHandler} 根本看不到它抛出的异常，最后会变成容器默认的 HTML 错误页，
 * 客户端拿不到统一响应体。所以过滤器里的错误必须自己写。
 *
 * <p>这里手写 JSON 而不是注入 Jackson：过滤器早于 Spring 容器完全就绪（且可能被并发调用），
 * 只写固定四个字段，手写比引入序列化器更可控。
 *
 * <p>公开（{@code public}）是因为 {@code ratelimit} 包也要用它——限流的 429 与鉴权的 401
 * 必须是同一个响应形状，否则客户端要为两种错误写两套解析。
 */
public final class FilterErrorWriter {

    private FilterErrorWriter() {
    }

    /**
     * 写统一错误响应。
     *
     * @param response 响应
     * @param code     错误码
     * @param message  提示文案；{@code null} 用错误码默认文案
     */
    public static void write(HttpServletResponse response, ErrorCode code, String message) throws IOException {
        write(response, code, message, Map.of());
    }

    /**
     * 写统一错误响应，并附加响应头。
     *
     * @param extraHeaders 额外响应头（如限流的 {@code Retry-After}）；{@code null} 视为空
     */
    public static void write(HttpServletResponse response, ErrorCode code, String message,
                             Map<String, String> extraHeaders) throws IOException {
        if (response.isCommitted()) {
            // 已经有人开始写响应了，再写会抛 IllegalStateException，掩盖真实原因
            return;
        }
        response.setStatus(code.httpStatusValue());
        response.setContentType("application/json;charset=UTF-8");
        if (extraHeaders != null) {
            extraHeaders.forEach(response::setHeader);
        }
        String msg = (message == null || message.isBlank()) ? code.message() : message;
        response.getWriter().write(
                "{\"code\":\"" + code.code() + "\""
                        + ",\"message\":\"" + esc(msg) + "\""
                        + ",\"data\":null"
                        + ",\"requestId\":\"" + esc(RequestIdHolder.current()) + "\"}");
    }

    /** 写统一错误响应，使用错误码默认文案。 */
    public static void write(HttpServletResponse response, ErrorCode code) throws IOException {
        write(response, code, code.message());
    }

    private static String esc(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }
}
