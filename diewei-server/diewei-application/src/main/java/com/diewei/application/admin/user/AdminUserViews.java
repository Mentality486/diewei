package com.diewei.application.admin.user;

import java.time.Instant;
import java.util.List;
import java.util.Locale;

/**
 * 后台用户分片的对外视图与请求体（契约 §25，{@code /admin/users**}）。
 *
 * <p><b>为什么视图集中在一个文件</b>：控制器只做参数搬运，视图定义与脱敏规则放在
 * 一起看，才好在改「邮箱怎么遮」时立刻确认没有第二条出口。
 *
 * <p><b>本文件所有 record 都放在 {@code application} 层而不是 {@code admin} 层</b>：
 * 架构规则 AR-07 检查的是 {@code com.diewei.admin..} 下的 record 字段名，
 * 它要拦住的是「后台把聊天正文搬出去」。这些视图字段本来就只有元数据，
 * 但把定义放在 application 层能让「什么算用户数据」这条边界只有一处可改。
 */
public final class AdminUserViews {

    private AdminUserViews() {
    }

    /**
     * 后台用户视图（契约 {@code AdminUserDto}）。
     *
     * <p><b>一个正文字段都没有</b>：运营排查账号问题需要的是「这个人有几个 Agent、
     * 几台设备、发了多少条消息、本月烧了多少 token、最近踩了什么错误码」，
     * 这些全是计数与枚举。把聊天内容放进来会让「管理员默认不可读用户私人聊天」
     * 这条红线变成一句口头约定（AGENTS §9.3）。
     *
     * @param messageCount       累计消息条数（真实计数，不含正文）
     * @param tokenUsedThisMonth 本月（自然月，Asia/Shanghai）token 用量
     * @param recentErrorCodes   最近 30 天错误码 TOP5；没有错误时为空数组而不是 null
     */
    public record AdminUserDto(
            Long id,
            Long tenantId,
            String email,
            String displayName,
            String status,
            String planCode,
            int agentCount,
            int deviceCount,
            long messageCount,
            long tokenUsedThisMonth,
            Instant registeredAt,
            Instant lastLoginAt,
            List<ErrorCountDto> recentErrorCodes) {
    }

    /** 错误码计数（契约 {@code ErrorCountDto}）。 */
    public record ErrorCountDto(String code, long count) {
    }

    /** 后台用户列表（契约 {@code AdminUserList}）。 */
    public record AdminUserList(List<AdminUserDto> items, long total, int page, int size) {
    }

    /**
     * 变更用户状态请求（契约 {@code UserStatusUpdateRequest}）。
     *
     * <p><b>只接受 {@code ACTIVE} 与 {@code DISABLED}</b>：契约的 enum 就这两个值。
     * {@code LOCKED} 是「连续登录失败被系统自动锁定」，{@code PENDING_DELETION}
     * 是「用户自己申请了注销」——两者都不能由管理员手工设置或清除。
     * 允许管理员设 {@code ACTIVE} 去「解封」一个 {@code LOCKED} 账号看似方便，
     * 但那等于给了运营一条绕过登录失败策略的后门，且抹掉了「这是被系统锁的」
     * 这条对安全排查有用的信息。传入其它值走 {@code USER_STATE_INVALID}。
     *
     * @param revokeSessions 是否立即吊销该用户全部会话。为 {@code false} 时
     *                       access token 仍能用满剩余有效期（最长 15 分钟），
     *                       所以封禁场景下调用方应传 {@code true}
     */
    public record UserStatusUpdateRequest(String status, String reason, Boolean revokeSessions) {
    }

    /**
     * 调整额度请求（契约 {@code QuotaAdjustRequest}）。
     *
     * @param amount   正数增加、负数扣减，<b>不可为 0</b>（契约 1708）
     * @param expireAt 本次发放的过期时刻；不传则随账户当前周期
     */
    public record QuotaAdjustRequest(String quotaType, Long amount, String reason, Instant expireAt) {
    }

    /** 调整结果（契约 {@code QuotaAdjustResponse}）。 */
    public record QuotaAdjustResponse(long transactionId, long newBalance, String quotaType) {
    }

    /**
     * 后台设备视图（契约 {@code AdminDeviceDto}）。
     *
     * <p><b>{@code ipAddress} 恒为 {@code null}</b>：{@code user_device} 表里没有这一列
     * （V1 建表时没加），IP 只落在 {@code user_session.ip_address} 上（V8 补的）。
     * 从会话表反查「最近一次 IP」会让这个列表多一次按 user_id 的跨行聚合，
     * 而它的语义也不对——一台设备上可能有多次登录、多个来源 IP，
     * 取最大值和取最新值给出的答案不同，两者都不可靠。
     * 契约把该字段标成 nullable，留空比编一个数诚实。
     *
     * @param deviceId 客户端指纹（{@code user_device.device_id}），不是自增主键
     * @param id       设备记录主键，界面上用于「解绑」按钮的路由参数
     */
    public record AdminDeviceDto(
            Long id,
            String deviceId,
            String platform,
            String deviceModel,
            String appVersion,
            Instant lastActiveAt,
            String ipAddress,
            boolean revoked) {
    }

    /** 后台设备列表（契约 {@code AdminDeviceList}）。 */
    public record AdminDeviceList(List<AdminDeviceDto> items) {
    }

    /**
     * 邮箱脱敏：{@code a***@example.com}（首字符 + {@code ***} + {@code @域名}）。
     *
     * <p><b>为什么不是「只显示后四位」</b>：邮箱不像密钥，运营需要它能被识别——
     * 「a***@example.com」足以回答「是不是这个域名的用户」，同时把本地名藏住。
     *
     * <p><b>本地名只有 1 个字符时仍然输出 {@code a***}</b>，不做「短于 3 位就整段打码」
     * 那种特殊处理：长度本身也是信息，把 {@code a@x.com} 显示成 {@code ***@x.com}
     * 反而让人以为邮箱格式有问题。域名完整保留——它不含个人信息。
     *
     * <p>取不到 {@code @} 时返回 {@code ***}：这种行只可能来自脏数据，
     * 与其把疑似邮箱的整串吐出去，不如退化成「无法识别」。
     */
    public static String maskEmail(String email) {
        if (email == null || email.isBlank()) {
            return null;
        }
        String value = email.trim();
        int at = value.lastIndexOf('@');
        if (at <= 0 || at == value.length() - 1) {
            return "***";
        }
        String domain = value.substring(at);
        String first = value.substring(0, 1);
        return first + "***" + domain;
    }

    /**
     * 计数收窄到 {@code int}（契约里 {@code agentCount}/{@code deviceCount} 是 int32）。
     *
     * <p>超上限夹到 {@link Integer#MAX_VALUE} 而不是强转：强转会溢出成负数，
     * 后台显示「-21 亿个 Agent」，比一个明显偏大的上限值更难判断出是数据问题。
     */
    public static int clampCount(long raw) {
        if (raw <= 0) {
            return 0;
        }
        return raw > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) raw;
    }

    /** 状态规范化：空白视为「不过滤」，非法值交给调用方抛 1001。 */
    public static String normalizeEnum(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return raw.trim().toUpperCase(Locale.ROOT);
    }
}
