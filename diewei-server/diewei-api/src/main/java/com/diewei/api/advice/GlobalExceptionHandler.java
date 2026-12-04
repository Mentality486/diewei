package com.diewei.api.advice;

import com.diewei.common.api.ApiResponse;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.api.RequestIdHolder;
import com.diewei.common.api.ValidationDetail;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.NoHandlerFoundException;

import java.util.List;

/**
 * 全局异常处理（MODULE_DESIGN §8）。
 *
 * <p>四类分支严格对应文档：
 * <ol>
 *   <li>{@link BizException} —— 预期内的业务失败，按错误码映射 HTTP 状态，不打 error 日志；</li>
 *   <li>{@link MethodArgumentNotValidException} / {@link BindException} —— 参数校验失败，返回
 *       {@code 1001} 且带字段级明细；</li>
 *   <li>{@code AccessDeniedException} —— 权限不足，{@code 1003}；</li>
 *   <li>兜底 {@link Exception} —— {@code 1099}，<b>只记日志与 requestId，不回显堆栈</b>。</li>
 * </ol>
 *
 * <p><b>为什么兜底分支不回显 message</b>：异常 message 可能含 SQL 片段、内网地址、
 * 甚至模型密钥的局部；这些信息对客户端无用，对攻击者有用。客户端只拿 requestId 去报障。
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /**
     * 业务异常。
     *
     * <p>{@link BizException#payload()} 会原样放进响应体 {@code data}：
     * 有些错误码必须带结构化附加信息（如 {@code 1103} 的 {@code lockedUntil}），
     * 塞进 {@code message} 会让客户端只能正则抠字符串。
     */
    @ExceptionHandler(BizException.class)
    public ResponseEntity<ApiResponse<Object>> handleBiz(BizException e) {
        // 业务异常是预期路径（如"额度不足"），用 warn 且不打堆栈，否则日志被淹没
        if (isServerSide(e.errorCode())) {
            log.warn("业务异常 code={} msg={} requestId={}",
                    e.errorCode().code(), e.displayMessage(), RequestIdHolder.current());
        }
        return build(e.errorCode(), e.displayMessage(), e.payload());
    }

    /** 参数校验失败（@RequestBody + @Valid）。 */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<ValidationDetail>> handleValidation(MethodArgumentNotValidException e) {
        return build(ErrorCode.INVALID_PARAM, "参数校验失败",
                ValidationDetail.of(toDetail(e.getBindingResult().getFieldErrors())));
    }

    /** 参数绑定失败（@ModelAttribute / 表单）。 */
    @ExceptionHandler(BindException.class)
    public ResponseEntity<ApiResponse<ValidationDetail>> handleBind(BindException e) {
        return build(ErrorCode.INVALID_PARAM, "参数校验失败",
                ValidationDetail.of(toDetail(e.getBindingResult().getFieldErrors())));
    }

    /** 缺少必填查询参数。 */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiResponse<ValidationDetail>> handleMissingParam(
            MissingServletRequestParameterException e) {
        ValidationDetail detail = ValidationDetail.of(List.of(
                new ValidationDetail.FieldError(e.getParameterName(), "缺少必填参数")));
        return build(ErrorCode.INVALID_PARAM, "参数校验失败", detail);
    }

    /** 参数类型不匹配，如把 "abc" 传给 Long id。 */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiResponse<ValidationDetail>> handleTypeMismatch(
            MethodArgumentTypeMismatchException e) {
        ValidationDetail detail = ValidationDetail.of(List.of(
                new ValidationDetail.FieldError(e.getName(), "参数格式不正确")));
        return build(ErrorCode.INVALID_PARAM, "参数校验失败", detail);
    }

    /** 请求体无法解析（JSON 语法错误、字段类型不符）。 */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponse<Void>> handleUnreadable(HttpMessageNotReadableException e) {
        // 不回显 e.getMessage()：Jackson 的消息会带上原始 JSON 片段，可能含隐私
        return build(ErrorCode.INVALID_PARAM, "请求体格式不正确", null);
    }

    /** Content-Type 不支持。 */
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleMediaType(HttpMediaTypeNotSupportedException e) {
        return build(ErrorCode.UNSUPPORTED_MEDIA_TYPE, null, null);
    }

    /**
     * HTTP 方法不支持。
     *
     * <p>契约里<b>没有</b> 405 对应的业务错误码（{@code ERROR_CODES.md} 111 个码中无此项），
     * 所以借用 {@code 1001 INVALID_PARAM} 承载，用真实的 405 作为 HTTP 状态。
     * 这样客户端仍能从错误码分支里统一处理「请求不合法」，又不会看到一个编造的码。
     */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleMethod(HttpRequestMethodNotSupportedException e) {
        return buildWithStatus(405, ErrorCode.INVALID_PARAM, "不支持的请求方法", null);
    }

    /** 上传文件超过限制。 */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiResponse<Void>> handleUploadSize(MaxUploadSizeExceededException e) {
        return build(ErrorCode.PAYLOAD_TOO_LARGE, null, null);
    }

    /** 路径不存在。 */
    @ExceptionHandler(NoHandlerFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNoHandler(NoHandlerFoundException e) {
        return build(ErrorCode.NOT_FOUND, null, null);
    }

    /**
     * 权限不足。
     *
     * <p>用 {@code ExceptionHandler} 而非导入 Spring Security 类型：本类在 {@code api} 模块，
     * 直接依赖 {@code AccessDeniedException} 会让 api 模块耦合 Spring Security。
     * 用类名判断保持解耦。
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleAny(Exception e, HttpServletRequest request) {
        // 按类名识别 Spring Security 的 AccessDeniedException / AuthenticationException
        String type = e.getClass().getName();
        if ("org.springframework.security.access.AccessDeniedException".equals(type)) {
            return build(ErrorCode.FORBIDDEN, null, null);
        }
        if ("org.springframework.security.core.AuthenticationException".equals(type)) {
            return build(ErrorCode.UNAUTHENTICATED, null, null);
        }

        // 兜底：记录完整堆栈供排查，但只把 requestId 返回给客户端
        log.error("未预期异常 requestId={} path={}",
                RequestIdHolder.current(), request.getRequestURI(), e);
        return build(ErrorCode.INTERNAL_ERROR, null, null);
    }

    private static List<ValidationDetail.FieldError> toDetail(List<FieldError> errors) {
        return errors.stream()
                .map(fe -> new ValidationDetail.FieldError(
                        fe.getField(),
                        fe.getDefaultMessage() == null ? "参数不合法" : fe.getDefaultMessage()))
                .toList();
    }

    private static boolean isServerSide(ErrorCode code) {
        int status = code.httpStatusValue();
        return status >= 500;
    }

    private static <T> ResponseEntity<ApiResponse<T>> build(ErrorCode code, String message, T data) {
        return buildWithStatus(code.httpStatusValue(), code, message, data);
    }

    /** 指定 HTTP 状态（错误码自身的状态不适用时用，如 405）。 */
    private static <T> ResponseEntity<ApiResponse<T>> buildWithStatus(
            int status, ErrorCode code, String message, T data) {
        String msg = (message == null || message.isBlank()) ? code.message() : message;
        // data 必须原样带出去：1103 的 lockedUntil、1201 的 current/limit、
        // 1204 的 expected/actual 都在 ErrorCode 的契约里写明要放在 data。
        // 早先这里调的是 fail(code, msg)（两参版），data 被静默吞掉。
        ApiResponse<T> body = ApiResponse.fail(code, msg, data);
        return ResponseEntity.status(status).body(body);
    }
}
