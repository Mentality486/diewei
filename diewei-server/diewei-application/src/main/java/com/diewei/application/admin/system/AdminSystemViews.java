package com.diewei.application.admin.system;

import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.domain.system.entity.SystemConfig;
import com.diewei.domain.system.entity.SystemConfigHistory;
import com.diewei.domain.system.model.DashboardCountRow;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 后台系统域（数据总览 / 健康检查 / 系统配置 / 安全策略）的出口视图（第 9 批）。
 *
 * <p><b>为什么视图放在 {@code application} 而不是 {@code admin} 模块</b>：架构门禁
 * {@code ArchitectureTest.AR-07} 禁止 {@code com.diewei.admin..} 包下的 record 出现
 * {@code content / text / prompt} 这类字段名，而系统域的视图里有 {@code message}
 * （健康检查的组件说明、任务的错误摘要）。{@code message} 本身不在禁用清单里，
 * 但把视图放在应用层是既有分工（{@code AdminViews} / {@code AdminModelViews} 都在这里），
 * 控制器只负责「DTO → 应用层入参 → ApiResponse」，也就不必去赌下一个字段名是否越线。
 *
 * <p><b>契约字段名与库键名不一致的地方集中在这里映射</b>：安全策略的九个字段
 * （{@code passwordMinLength} / {@code loginLockMinutes} …）在 {@code system_config}
 * 里的键名是 {@code security.password_min_length} / {@code security.lock_minutes} 这类
 * 带前缀的点分形式。映射写在这个文件的常量里而不是散在 service 的两处分支里，
 * 是为了「读」和「写」永远用同一张表——两处各写一遍，第一次有人改一半就会出现
 * 读的是 A 键、写的是 B 键，配置改了但读不回来。
 */
public final class AdminSystemViews {

    /** 敏感配置读取时的占位串（与 {@link SystemConfig#SECRET_MASK} 同一来源）。 */
    public static final String SECRET_MASK = SystemConfig.SECRET_MASK;

    /** 解析/写出 JSON 型配置值用（IP 白名单是 JSON 数组）。 */
    private static final com.fasterxml.jackson.databind.ObjectMapper JSON =
            new com.fasterxml.jackson.databind.ObjectMapper();

    private AdminSystemViews() {
    }

    // =========================================================================
    // 数据总览
    // =========================================================================

    /**
     * 后台首屏的总览数字（契约 {@code DashboardOverviewDto}）。
     *
     * <p><b>{@code errorRateToday} 是 0~1 的比例而不是百分数</b>：契约字段说明写的是
     * 「今日错误率 0~1」，展示层自己乘 100。在传输层就乘好会让「前端再乘一次」
     * 变成 10000% 这类经典事故，而比例是唯一无歧义的口径。
     *
     * <p><b>分母为 0 时返回 0 而不是 {@code null} 或 1</b>：今天一条请求都没有时
     * 「错误率 0%」是唯一合理的读法；返回 {@code null} 会让前端显示「—」并诱使
     * 有人写成「无数据 = 100% 错误」的告警规则。
     */
    public record DashboardOverviewView(long userTotal,
                                        long userActiveToday,
                                        long agentTotal,
                                        long messageTotalToday,
                                        long tokenUsedToday,
                                        BigDecimal errorRateToday,
                                        int jobFailedCount,
                                        int pendingDeletionCount) {

        /**
         * 由聚合行组装，空值一律按 0 处理。
         *
         * <p><b>为什么接受 null 而不是要求 @NonNull</b>：{@code count(*)} 与
         * {@code COALESCE(SUM(...), 0)} 在数据库层面不会返回 null，但
         * 「今天还没有任何 {@code model_usage} 行」时子查询确实可能给出 null
         * （取决于驱动如何回填）。把判空放在这一处，比在每个调用点各判一次稳。
         */
        public static DashboardOverviewView of(DashboardCountRow row) {
            if (row == null) {
                return new DashboardOverviewView(0L, 0L, 0L, 0L, 0L,
                        BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP), 0, 0);
            }
            long messageTotal = orZero(row.getMessageTotalToday());
            long messageFailed = orZero(row.getMessageFailedToday());
            return new DashboardOverviewView(
                    orZero(row.getUserTotal()),
                    orZero(row.getUserActiveToday()),
                    orZero(row.getAgentTotal()),
                    messageTotal,
                    orZero(row.getTokenUsedToday()),
                    errorRateOf(messageFailed, messageTotal),
                    (int) orZero(row.getJobFailedCount()),
                    (int) orZero(row.getPendingDeletionCount()));
        }

        /**
         * 错误率 = 失败数 / 总数，保留 4 位小数。
         *
         * <p><b>保留 4 位而不是直接返回 double 除法结果</b>：契约类型是
         * {@code number}（无精度约束），但 {@code 1/3} 这类结果一旦以 0.3333333333333333
         * 下发，前端四舍五入后可能与后端的告警阈值判定差一个末位。定死 4 位
         * （即 0.01% 分辨率）比「谁的浮点运算先跑」更可复现。
         */
        public static BigDecimal errorRateOf(long failed, long total) {
            if (total <= 0) {
                return BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
            }
            return BigDecimal.valueOf(failed)
                    .divide(BigDecimal.valueOf(total), 4, RoundingMode.HALF_UP);
        }

        private static long orZero(Long value) {
            return value == null ? 0L : value;
        }
    }

    // =========================================================================
    // 健康检查
    // =========================================================================

    /** 组件名：postgres。 */
    public static final String COMPONENT_POSTGRES = "postgres";

    /** 组件名：redis。 */
    public static final String COMPONENT_REDIS = "redis";

    /** 组件名：object-storage。 */
    public static final String COMPONENT_OBJECT_STORAGE = "object-storage";

    /** 组件名：model-gateway。 */
    public static final String COMPONENT_MODEL_GATEWAY = "model-gateway";

    /** 组件状态：正常。 */
    public static final String STATUS_UP = "UP";

    /** 组件状态：部分失败。 */
    public static final String STATUS_DEGRADED = "DEGRADED";

    /** 组件状态：不可用。 */
    public static final String STATUS_DOWN = "DOWN";

    /**
     * 单个组件的探活结果（契约 {@code HealthComponentDto}）。
     *
     * <p>{@code latencyMs} 与 {@code message} 都是可选的：UP 的时候只需要耗时，
     * DOWN 的时候必须带一句人能看懂的原因（「连接被拒绝」比「DOWN」有用得多）。
     * 两者都不填也能序列化（全局 {@code default-property-inclusion: non_null} 会把
     * null 字段整个省掉），所以视图里用包装类型而不是基本类型。
     */
    public record HealthComponentView(String name,
                                      String status,
                                      Integer latencyMs,
                                      String message) {

        /** 探活成功。 */
        public static HealthComponentView up(String name, long latencyMs) {
            return new HealthComponentView(name, STATUS_UP, (int) Math.min(latencyMs, Integer.MAX_VALUE), null);
        }

        /** 探活失败：带上被截断的真实异常摘要，不用「未知错误」糊过去。 */
        public static HealthComponentView down(String name, long latencyMs, String message) {
            return new HealthComponentView(name, STATUS_DOWN,
                    (int) Math.min(latencyMs, Integer.MAX_VALUE), message);
        }
    }

    /**
     * 整体健康（契约 {@code HealthDto}）。
     *
     * <p><b>三档语义：全绿 UP / 部分失败 DEGRADED / 全挂 DOWN</b>。选「部分失败 =
     * DEGRADED」而不是「任一失败即 DOWN」：对象存储挂掉时聊天仍可用（只是不能传图），
     * 报 DOWN 会让运维在真正该睡觉的夜里被叫起来处理一件不影响主链路的事。
     * 反过来「全部 DOWN」必须报 DOWN，否则编排层永远不会重启容器。
     */
    public record HealthView(String status,
                             List<HealthComponentView> components,
                             Instant checkedAt) {

        /**
         * 由组件结果推出整体状态。
         *
         * <p>空列表按 DOWN：一个组件都没探到说明探活逻辑本身没跑起来，
         * 报 UP 等于「我什么都不知道但一切正常」。
         */
        public static HealthView of(List<HealthComponentView> components, Instant checkedAt) {
            List<HealthComponentView> items = components == null ? List.of() : List.copyOf(components);
            if (items.isEmpty()) {
                return new HealthView(STATUS_DOWN, items, checkedAt);
            }
            long downCount = items.stream().filter(c -> STATUS_DOWN.equals(c.status())).count();
            String status;
            if (downCount == 0) {
                status = STATUS_UP;
            } else if (downCount == items.size()) {
                status = STATUS_DOWN;
            } else {
                status = STATUS_DEGRADED;
            }
            return new HealthView(status, items, checkedAt);
        }
    }

    // =========================================================================
    // 系统配置
    // =========================================================================

    /** 配置项视图（契约 {@code ConfigItemDto}）。 */
    public record ConfigItemView(String configKey,
                                 String configValue,
                                 String valueType,
                                 String groupName,
                                 String description,
                                 @JsonProperty("isSecret") boolean isSecret,
                                 boolean editable,
                                 Instant updatedAt) {

        /**
         * 由实体转视图，{@code is_secret} 的项把值遮成 {@code ***}。
         *
         * <p><b>遮蔽发生在视图层而不是 service 层</b>：这是「唯一出口」原则——
         * 三个端点（列表、更新后回显、历史）都会返回配置项，任何一处忘了遮
         * 就是把密钥写进了响应体，而这类疏漏在代码评审里极难看出来
         * （两行之间只差一个 if）。塞进 {@code of(...)} 里，漏掉它就会编译不过。
         *
         * <p><b>遮蔽的是「下发」不是「存储」</b>：{@code history} 表里存的仍是真实旧值
         * 与新值，否则「改了什么」这条审计信息就没有意义。
         */
        public static ConfigItemView of(SystemConfig row) {
            boolean secret = Boolean.TRUE.equals(row.getIsSecret());
            return new ConfigItemView(
                    row.getConfigKey(),
                    secret ? SECRET_MASK : row.getConfigValue(),
                    row.getValueType(),
                    row.getGroupName(),
                    row.getDescription(),
                    secret,
                    Boolean.TRUE.equals(row.getEditable()),
                    row.getUpdatedAt());
        }
    }

    /** 配置项列表（契约 {@code ConfigList}）。 */
    public record ConfigList(List<ConfigItemView> items) {
    }

    /**
     * 单个待改配置项（契约 {@code ConfigPatchItem}）。
     *
     * <p>只有 {@code configKey} 与 {@code configValue} 两个字段——契约刻意没给
     * {@code valueType}/{@code isSecret}：这两个是「读」的语义，写入时由库里的现状决定，
     * 让客户端传进来就等于让客户端能改掉「这一项是不是敏感」这个判断。
     */
    public record ConfigPatchItemView(String configKey, String configValue) {
    }

    /**
     * 批量更新配置的入参（契约 {@code ConfigUpdateRequest}）。
     *
     * <p>不用 Bean Validation 注解：{@code diewei-application} 的 pom 没有
     * {@code spring-boot-starter-validation}，注解在这里不会生效——写了反而
     * 让人以为校验已经做了。校验写在 {@link AdminConfigService} 里并抛业务错误码，
     * 这样错误码与契约一致（2012 / 2008 / 2009），也不会出现「注解报 500」。
     */
    public record ConfigUpdateCommand(List<ConfigPatchItemView> items, String reason) {
    }

    /** 配置变更历史项（契约 {@code ConfigHistoryDto}）。 */
    public record ConfigHistoryItemView(Long id,
                                        String configKey,
                                        String oldValue,
                                        String newValue,
                                        Long changedBy,
                                        String changeReason,
                                        String requestId,
                                        Instant createdAt) {

        /**
         * 由历史实体转视图；{@code isSecret} 决定旧值与新值是否遮成 {@code ***}。
         *
         * <p><b>为什么需要外部传入 {@code isSecret}</b>：{@code system_config_history}
         * 上只有键名没有{@code is_secret} 标记（那张表是 append-only，不随主表变化
         * 而回填）。所以由 service 按主表当前标记判断，并且在配置项已被删除时
         * 保守地按「非敏感」展示——历史记录本来就是给管理员核账用的，
         * 一个已经不存在的键的历史值不会造成新的泄露。
         */
        public static ConfigHistoryItemView of(SystemConfigHistory row, boolean isSecret) {
            return new ConfigHistoryItemView(
                    row.getId(),
                    row.getConfigKey(),
                    isSecret ? SECRET_MASK : row.getOldValue(),
                    isSecret ? SECRET_MASK : row.getNewValue(),
                    row.getChangedBy(),
                    row.getChangeReason(),
                    row.getRequestId(),
                    row.getCreatedAt());
        }
    }

    /** 配置变更历史分页（契约 {@code ConfigHistoryList}）。 */
    public record ConfigHistoryList(List<ConfigHistoryItemView> items, long total, int page, int size) {

        public static ConfigHistoryList of(List<ConfigHistoryItemView> items, long total, int page, int size) {
            return new ConfigHistoryList(items == null ? List.of() : items, total, page, size);
        }
    }

    // =========================================================================
    // 安全策略
    // =========================================================================

    /**
     * 安全策略视图（契约 {@code SecurityPolicyDto}）。
     *
     * <p><b>九个字段里只有四个在 {@code system_config} 已有对应的 {@code security.*} 行</b>
     * （登录失败上限、锁定时长、access token 有效秒数、refresh token 有效天数）。
     * 库里另有 {@code security.deletion_grace_days} 一行，但契约这九个字段里没有
     * 「注销冷静期天数」，所以它不属于本视图——不要为了「库里有这个键」就硬塞进来，
     * 那会让契约多出一个前端不认识的字段。
     * 其余五个（密码最小长度、密码是否要求字母+数字、管理员会话时长、
     * 管理员 IP 白名单、敏感操作是否二次确认）在本批之前<b>没有任何配置载体</b>，
     * 它们此前硬编码在 {@code Passwords} 与 JWT 签发逻辑里。
     *
     * <p>这五处<b>本批只做读写、不接管既有的硬编码行为</b>：把它们接进校验链路
     * 属于「改认证语义」，会牵动登录、改密、重置密码三条路径与全部既有冒烟；
     * 而本批的边界是「后台看得见、改得动、改得着的地方落库并留审计」。
     * 把策略值原样返回、原样写库，是为了让第 10 批的页面与后续的语义接入
     * 有一个稳定的读写契约。**这一取舍必须在这里写明**，否则下一个人会以为
     * 「改了 passwordMinLength 怎么密码强度没变」是 bug。
     */
    public record SecurityPolicyView(int passwordMinLength,
                                     boolean passwordRequireLetterDigit,
                                     int loginFailLockThreshold,
                                     int loginLockMinutes,
                                     int accessTokenTtlSeconds,
                                     int refreshTokenTtlDays,
                                     int adminSessionTtlHours,
                                     List<String> adminIpWhitelist,
                                     boolean sensitiveOpRequireConfirm) {
    }

    // =========================================================================
    // 安全策略：契约字段名 ↔ 库键名的映射表
    // =========================================================================

    /** 登录失败次数上限，库键。 */
    public static final String KEY_LOGIN_FAIL_LIMIT = "security.login_fail_limit";

    /** 账号锁定时长（分钟），库键。 */
    public static final String KEY_LOCK_MINUTES = "security.lock_minutes";

    /** access token 有效时长（分钟），库键。 */
    public static final String KEY_ACCESS_TOKEN_TTL_MINUTES = "security.access_token_ttl_minutes";

    /** refresh token 有效时长（天），库键。 */
    public static final String KEY_REFRESH_TOKEN_TTL_DAYS = "security.refresh_token_ttl_days";

    /** 密码最小长度，库键（本批新增语义载体，库里可能尚无此行）。 */
    public static final String KEY_PASSWORD_MIN_LENGTH = "security.password_min_length";

    /** 密码是否要求字母+数字，库键（同上）。 */
    public static final String KEY_PASSWORD_REQUIRE_LETTER_DIGIT = "security.password_require_letter_digit";

    /** 管理员会话时长（小时），库键（同上）。 */
    public static final String KEY_ADMIN_SESSION_TTL_HOURS = "security.admin_session_ttl_hours";

    /** 管理员 IP 白名单（逗号分隔），库键（同上）。 */
    public static final String KEY_ADMIN_IP_WHITELIST = "security.admin_ip_whitelist";

    /** 敏感操作是否要求二次确认，库键（同上）。 */
    public static final String KEY_SENSITIVE_OP_REQUIRE_CONFIRM = "security.sensitive_op_require_confirm";

    /** 安全策略九键的库键全集（读时按这一组一次查回，避免九次单行查询）。 */
    public static final List<String> SECURITY_KEYS = List.of(
            KEY_PASSWORD_MIN_LENGTH,
            KEY_PASSWORD_REQUIRE_LETTER_DIGIT,
            KEY_LOGIN_FAIL_LIMIT,
            KEY_LOCK_MINUTES,
            KEY_ACCESS_TOKEN_TTL_MINUTES,
            KEY_REFRESH_TOKEN_TTL_DAYS,
            KEY_ADMIN_SESSION_TTL_HOURS,
            KEY_ADMIN_IP_WHITELIST,
            KEY_SENSITIVE_OP_REQUIRE_CONFIRM);

    /**
     * 库键 → 契约字段名的反向索引（写审计时把「改了哪个策略项」说成人话）。
     *
     * <p>用 {@code List} 的有序映射而不是 {@code Map}：九项的顺序与契约字段顺序一致，
     * 审计明细里按这个顺序列出来，人对账时不必在两条记录之间来回找。
     */
    public static final List<String[]> SECURITY_KEY_TO_FIELD = List.of(
            new String[]{KEY_PASSWORD_MIN_LENGTH, "passwordMinLength"},
            new String[]{KEY_PASSWORD_REQUIRE_LETTER_DIGIT, "passwordRequireLetterDigit"},
            new String[]{KEY_LOGIN_FAIL_LIMIT, "loginFailLockThreshold"},
            new String[]{KEY_LOCK_MINUTES, "loginLockMinutes"},
            new String[]{KEY_ACCESS_TOKEN_TTL_MINUTES, "accessTokenTtlSeconds"},
            new String[]{KEY_REFRESH_TOKEN_TTL_DAYS, "refreshTokenTtlDays"},
            new String[]{KEY_ADMIN_SESSION_TTL_HOURS, "adminSessionTtlHours"},
            new String[]{KEY_ADMIN_IP_WHITELIST, "adminIpWhitelist"},
            new String[]{KEY_SENSITIVE_OP_REQUIRE_CONFIRM, "sensitiveOpRequireConfirm"});

    /**
     * 库键名 → 契约字段名；查不到时返回原键名本身。
     *
     * <p>回退成原键名而不是 {@code null}：这个方法只用于把键名翻译成人话
     * （审计明细、日志），翻译不出来时保留原串仍能定位问题，返回 null 反而
     * 会让调用方在拼接时遇到空值。
     */
    public static String fieldOfKey(String configKey) {
        if (configKey == null) {
            return null;
        }
        for (String[] pair : SECURITY_KEY_TO_FIELD) {
            if (pair[0].equals(configKey)) {
                return pair[1];
            }
        }
        return configKey;
    }

    /** {@code security.access_token_ttl_minutes} 的单位是分钟，契约要秒。 */
    public static int minutesToSeconds(String value, int fallbackSeconds) {
        Integer minutes = parseIntOrNull(value);
        if (minutes == null) {
            return fallbackSeconds;
        }
        return minutes * 60;
    }

    /** {@code security.access_token_ttl_minutes} 的单位是分钟，契约给的秒要转回去。 */
    public static String secondsToMinutesValue(int seconds) {
        return String.valueOf(seconds / 60);
    }

    /** 解析整数，失败返回 null（配置项里的脏值不应让整页 500）。 */
    public static Integer parseIntOrNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Integer.valueOf(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 解析布尔，失败返回 null。 */
    public static Boolean parseBooleanOrNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String v = value.trim().toLowerCase(Locale.ROOT);
        if ("true".equals(v)) {
            return Boolean.TRUE;
        }
        if ("false".equals(v)) {
            return Boolean.FALSE;
        }
        return null;
    }

    // =========================================================================
    // 安全策略：写入口
    // =========================================================================

    /**
     * 安全策略更新入参（契约 {@code SecurityPolicyUpdateRequest}）。
     *
     * <p><b>九个业务字段全部是包装类型、全部可为 null</b>：{@code null} 表示
     * 「这次不改这一项」。契约把九个字段都标成可选，用基本类型会让「没传」
     * 与「传了 0」不可区分——把 {@code loginFailLockThreshold} 误当 0 传进去
     * 意味着「失败 0 次就锁定」，等于全员无法登录。
     *
     * <p>{@code reason} 必填（≥5 字符）：安全策略的改动比其他配置更需要解释，
     * 比如「把锁定时长从 15 分钟改成 1440 分钟」事后必须能查出原因。
     */
    public record SecurityPolicyCommand(Integer passwordMinLength,
                                        Boolean passwordRequireLetterDigit,
                                        Integer loginFailLockThreshold,
                                        Integer loginLockMinutes,
                                        Integer accessTokenTtlSeconds,
                                        Integer refreshTokenTtlDays,
                                        Integer adminSessionTtlHours,
                                        List<String> adminIpWhitelist,
                                        Boolean sensitiveOpRequireConfirm,
                                        String reason) {
    }

    /**
     * 解析 IP 白名单配置值。
     *
     * <p><b>兼容两种存法</b>：JSON 数组（{@code ["10.0.0.1","10.0.0.2"]}，本批写入用这种，
     * 因为 {@code value_type=JSON}）与早先可能存在的逗号分隔串。只认 JSON 会在
     * 遇到历史值时整页报错，只认逗号会在遇到本批写入的值时解析出一整个 JSON 串
     * 当成一条「IP」——两种都错，所以两种都试。
     *
     * <p>空值返回空列表而不是 null：契约说「空表示不限制」，前端拿到的应该是
     * 一个可以 <b>直接遍历</b> 的空数组，而不是需要先判空的 null。
     */
    public static List<String> parseIpWhitelist(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        String value = raw.trim();
        List<String> result = new ArrayList<>();
        if (value.startsWith("[")) {
            try {
                com.fasterxml.jackson.databind.JsonNode node = JSON.readTree(value);
                if (node != null && node.isArray()) {
                    for (com.fasterxml.jackson.databind.JsonNode item : node) {
                        if (item != null && item.isTextual() && !item.asText().isBlank()) {
                            result.add(item.asText().trim());
                        }
                    }
                    return result;
                }
            } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                // 落到了「看着像 JSON 但解析不了」的脏值。往下走逗号分隔的兜底分支，
                // 让它至少还能读出几条像样的条目，而不是整页 500。
                // 这个异常不往外抛是刻意的：一个坏掉的配置值不该让后台安全策略页打不开。
            }
        }
        for (String part : value.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                result.add(trimmed);
            }
        }
        return result;
    }

    /**
     * 把 IP 白名单序列化成库里的存储形态（JSON 数组字符串）。
     *
     * <p>用 JSON 而不是逗号分隔：{@code value_type} 声明为 JSON，写一个逗号串进去
     * 会让「为什么这行是 JSON 却不像 JSON」变成下一个人的疑问；而且 IPv6 地址里
     * 没有逗号，逗号分隔本身是安全的，但 JSON 能表达空数组与转义，边界更清楚。
     */
    public static String joinIpWhitelist(List<String> values) {
        List<String> cleaned = new ArrayList<>();
        if (values != null) {
            for (String value : values) {
                if (value != null && !value.isBlank()) {
                    cleaned.add(value.trim());
                }
            }
        }
        try {
            return JSON.writeValueAsString(cleaned);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            // 序列化字符串列表不可能失败；真失败说明 Jackson 环境已坏，
            // 此时抛出比写入一个半成品值安全（否则库里会出现非法 JSON）。
            throw new BizException(ErrorCode.INVALID_PARAM, "IP 白名单序列化失败：" + e.getMessage());
        }
    }
}
