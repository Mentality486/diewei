package com.diewei.common.context;

import com.alibaba.ttl.TransmittableThreadLocal;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;

/**
 * 租户上下文。租户过滤的唯一来源。
 *
 * <p><b>为什么放在 {@code common}</b>：{@code domain} 的 Mapper 要读 {@code tenantId} 做行级过滤，
 * 而写入方是 {@code security} 的过滤器。若放在 {@code security} 会形成
 * {@code domain → security → domain} 的循环依赖（ARCHITECTURE §4.1 / AD-02）。
 *
 * <p><b>为什么用 {@link TransmittableThreadLocal}</b>：Boot 3 开启虚拟线程后，
 * 请求可能在线程池线程间切换；普通 {@code ThreadLocal} 会丢失上下文或串号。
 * TTL 会在提交任务时捕获并回放上下文。
 *
 * <p><b>必须在 {@code finally} 中 {@link #clear()}</b>：线程会被复用，
 * 不清理等于把上一个请求的租户带给下一个请求——这是最严重的数据越权。
 */
public final class TenantContext {

    private static final TransmittableThreadLocal<TenantPrincipal> HOLDER =
            new TransmittableThreadLocal<>();

    private TenantContext() {
    }

    /**
     * 写入身份。由 {@code AdminOrUserTokenFilter} 在鉴权通过后调用。
     *
     * <p>不在这里动 MDC：{@code requestId} 的生命周期由 {@code RequestIdFilter} 独占管理，
     * 两处都写会让「谁负责清理」变得模糊，实际后果是内层过滤器清理后外层日志丢字段。
     *
     * @param principal 已验签的身份
     */
    public static void set(TenantPrincipal principal) {
        HOLDER.set(principal);
    }

    /**
     * 取当前身份，缺失即抛 {@link ErrorCode#UNAUTHENTICATED}。
     *
     * <p>为什么缺失时抛异常而不是返回 {@code null}：返回 null 会让每个调用方都要判空，
     * 漏判一处就是一次越权；在入口处快速失败更安全。
     *
     * @return 当前身份
     * @throws BizException 无认证上下文
     */
    public static TenantPrincipal require() {
        TenantPrincipal p = HOLDER.get();
        if (p == null) {
            throw new BizException(ErrorCode.UNAUTHENTICATED, "缺少认证上下文");
        }
        return p;
    }

    /**
     * 取当前身份，可能为 {@code null}（供过滤器自身与无需登录的接口使用）。
     *
     * @return 当前身份或 {@code null}
     */
    public static TenantPrincipal peek() {
        return HOLDER.get();
    }

    /**
     * 便捷取租户 ID，缺失即抛 {@link ErrorCode#UNAUTHENTICATED}。
     *
     * @return 租户 ID
     */
    public static Long tenantId() {
        Long id = require().tenantId();
        if (id == null) {
            // 管理员上下文没有租户；管理员接口不应调用本方法
            throw new BizException(ErrorCode.FORBIDDEN, "当前身份不属于任何租户");
        }
        return id;
    }

    /**
     * 便捷取用户 ID，缺失即抛 {@link ErrorCode#UNAUTHENTICATED}。
     *
     * @return 用户 ID
     */
    public static Long userId() {
        return require().userId();
    }

    /**
     * 清理上下文。<b>必须</b>在过滤器的 {@code finally} 中调用。
     *
     * <p>只清自己的 ThreadLocal，不碰 MDC——{@code requestId} 由
     * {@code RequestIdFilter} 独占负责（它是最外层，清理时机最晚）。
     */
    public static void clear() {
        HOLDER.remove();
    }
}
