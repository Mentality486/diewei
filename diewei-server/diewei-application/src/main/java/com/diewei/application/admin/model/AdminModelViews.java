package com.diewei.application.admin.model;

import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.domain.model.entity.ModelCapability;
import com.diewei.domain.model.entity.ModelDefinition;
import com.diewei.domain.model.entity.ModelProvider;
import com.diewei.domain.model.model.ModelWithProviderRow;
import com.diewei.domain.system.model.ModelFailureRow;
import com.diewei.domain.user.entity.AppUser;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 后台模型域（供应商 / 模型目录 / 能力矩阵 / 连通性测试 / 失败记录）的出口视图与入参命令（第 9 批）。
 *
 * <p><b>为什么这些 record 放在 {@code application} 而不是 {@code admin} 模块</b>：
 * {@code ArchitectureTest.AR-07} 禁止 {@code com.diewei.admin..} 包下的 record 出现
 * {@code content / text / prompt} 这类字段名，而「连通性测试」的入参就叫
 * {@code prompt}（要给上游发一句最小请求）。把它放进 admin 包会让架构门禁直接红，
 * 而给字段改名会让请求体与契约 {@code ModelTestRequest.prompt} 对不上。
 * 视图与命令本就是应用层的返回/入参类型，放在这里也符合
 * {@code AgentController}「controller 只做 DTO → 应用层入参」的既有分工。
 *
 * <p><b>为什么入参不用 Bean Validation 注解</b>：{@code diewei-application} 模块的
 * pom 里没有 {@code spring-boot-starter-validation}（只有 {@code diewei-admin} 有）。
 * 在这里挂 {@code @NotBlank} 之类会让模块编译不过。校验因此写在 service 里，
 * 与 {@code AdminCleanupService} 的做法一致：非法值抛
 * {@link ErrorCode#INVALID_PARAM} 并在 payload 里带上可选值，前端可据此渲染下拉项。
 *
 * <p><b>枚举映射放在这里统一做</b>：库里的取值（{@code model_provider.status=ENABLED}、
 * {@code model_definition.model_type=VISION}、{@code protocol=OPENAI_COMPATIBLE}）与
 * 契约取值（{@code ACTIVE / IMAGE / OPENAI}）是两套词汇表。如果不在出口一次性映射，
 * 早晚会在某个 controller、某个 service、某个冒烟脚本里各写一遍判断，然后开始分叉。
 * 这里每个方向一个方法，入参方向遇到不认识的值一律抛 1001 而不是「猜一个默认值」——
 * 猜错的后果是把 {@code DISABLED} 当 {@code ACTIVE} 写进库，模型会被意外启用。
 */
public final class AdminModelViews {

    /** 契约 {@code ProviderStatus}：库里没有 DEPRECATED，所以这里也只有两个值（第 9 批）。 */
    private static final List<String> PROVIDER_STATUS_API = List.of("ACTIVE", "DISABLED");

    /** 契约 {@code ModelStatus}：模型有三种状态（供应商没有 DEPRECATED）。 */
    private static final List<String> MODEL_STATUS_API = List.of("ACTIVE", "DISABLED", "DEPRECATED");

    /** 契约 {@code ModelType}：{@code IMAGE} 在库里叫 {@code VISION}。 */
    private static final List<String> MODEL_TYPE_API = List.of("CHAT", "EMBEDDING", "ASR", "TTS", "IMAGE");

    /** 契约 {@code ProviderDto.protocol}：{@code OPENAI} 在库里叫 {@code OPENAI_COMPATIBLE}。 */
    private static final List<String> PROTOCOL_API = List.of("OPENAI", "ANTHROPIC", "GEMINI", "CUSTOM");

    /** {@code model_provider.auth_type} 三值，契约与库同名。 */
    private static final List<String> AUTH_TYPE = List.of("BEARER", "HEADER", "QUERY");

    /**
     * {@code ck_capability_name} 允许的能力名（大写库值）。
     *
     * <p>入参必须落在这一组里，否则 insert 会被数据库约束拒绝并变成 500；
     * 提前校验能给出「支持哪些能力」的可读错误。
     */
    private static final List<String> CAPABILITY_NAME = List.of(
            "STREAM", "VISION", "AUDIO_INPUT", "AUDIO_OUTPUT",
            "TOOL_CALL", "JSON_MODE", "EMBEDDING", "LONG_CONTEXT", "REASONING");

    /** {@code ck_capability_level} 允许的等级。 */
    private static final List<String> CAPABILITY_LEVEL = List.of("FULL", "PARTIAL", "NONE");

    private AdminModelViews() {
    }

    // =========================================================================
    // 出口视图
    // =========================================================================

    /**
     * 供应商视图。
     *
     * <p><b>没有密钥字段是故意的</b>：{@code model_provider} 表本身不存密钥
     * （平台密钥至今没有落点），契约 {@code ProviderDto} 也没有密钥字段。
     * 将来若加了平台密钥，这里也只允许出现「后 4 位」。
     */
    public record ProviderView(Long id,
                               String code,
                               String name,
                               String protocol,
                               String baseUrl,
                               String apiPath,
                               String authType,
                               Integer timeoutMs,
                               Integer maxRetries,
                               Boolean supportsStream,
                               String status,
                               Integer sortOrder) {

        public static ProviderView of(ModelProvider p) {
            if (p == null) {
                return null;
            }
            return new ProviderView(
                    p.getId(),
                    p.getCode(),
                    p.getName(),
                    apiProtocol(p.getProtocol()),
                    p.getBaseUrl(),
                    p.getApiPath(),
                    p.getAuthType(),
                    p.getTimeoutMs(),
                    p.getMaxRetries(),
                    p.getSupportsStream(),
                    apiProviderStatus(p.getStatus()),
                    p.getSortOrder());
        }
    }

    /** 供应商列表（契约无分页：供应商数量是运营维护的少量数据）。 */
    public record ProviderList(List<ProviderView> items) {

        public static ProviderList of(List<ModelProvider> rows) {
            if (rows == null || rows.isEmpty()) {
                return new ProviderList(List.of());
            }
            List<ProviderView> items = new ArrayList<>(rows.size());
            for (ModelProvider row : rows) {
                items.add(ProviderView.of(row));
            }
            return new ProviderList(List.copyOf(items));
        }
    }

    /**
     * 能力项视图。
     *
     * <p>{@code capability} 输出小写（契约示例是 {@code vision / tool_call / json_mode}），
     * 库值是 DDL 约束要求的大写枚举。{@code level} 原样输出——
     * 契约与库同名（{@code FULL / PARTIAL / NONE}）。
     */
    public record CapabilityView(String capability, String level, String remark) {

        public static CapabilityView of(ModelCapability row) {
            if (row == null) {
                return null;
            }
            return new CapabilityView(apiCapabilityName(row.getCapability()), row.getLevel(), row.getRemark());
        }
    }

    /** 后台模型视图（比用户端 {@code ModelView} 多 {@code status}、{@code isPlatform} 与能力矩阵）。 */
    public record AdminModelView(Long id,
                                 String providerCode,
                                 String code,
                                 String displayName,
                                 String upstreamName,
                                 String modelType,
                                 Integer contextWindow,
                                 Integer maxOutputTokens,
                                 BigDecimal inputPricePer1k,
                                 BigDecimal outputPricePer1k,
                                 String currency,
                                 Boolean isPlatform,
                                 Boolean isDefault,
                                 String status,
                                 List<CapabilityView> capabilities) {

        public static AdminModelView of(ModelWithProviderRow row, List<ModelCapability> capabilities) {
            if (row == null) {
                return null;
            }
            return new AdminModelView(
                    row.getId(),
                    row.getProviderCode(),
                    row.getCode(),
                    row.getDisplayName(),
                    row.getUpstreamName(),
                    apiModelType(row.getModelType()),
                    row.getContextWindow(),
                    row.getMaxOutputTokens(),
                    row.getInputPricePer1k(),
                    row.getOutputPricePer1k(),
                    row.getCurrency(),
                    row.getIsPlatform(),
                    row.getIsDefault(),
                    apiModelStatus(row.getStatus()),
                    capabilityViews(capabilities));
        }
    }

    /** 后台模型列表（契约无分页参数，返回全量）。 */
    public record AdminModelList(List<AdminModelView> items) {

        public static AdminModelList of(List<AdminModelView> items) {
            return new AdminModelList(items == null ? List.of() : List.copyOf(items));
        }
    }

    /**
     * 连通性测试结果。
     *
     * <p><b>失败也是 200 + {@code ok=false}，而不是抛错误码</b>：契约把
     * {@code ok / httpStatus / latencyMs / normalizedError / rawError} 定义成同一个
     * {@code ModelTestResult} 的字段，也就是说「调用失败」是这个接口的正常返回值之一。
     * 若改成抛 {@code BizException}，全局异常处理会把 payload 塞进响应的 {@code data}，
     * 结构就从 {@code ModelTestResult} 变成错误负载，前端拿不到 {@code latencyMs}。
     * 只有「模型不存在 / 供应商不存在 / 入参不合法」这类压根没发请求的情况才抛异常。
     *
     * <p>{@code rawError} 已脱敏：不含密钥、不含超长上游正文（见服务层 {@code sanitize}）。
     */
    public record ModelTestResultView(boolean ok,
                                      Integer httpStatus,
                                      Integer latencyMs,
                                      String normalizedError,
                                      String rawError,
                                      String replyPreview) {
    }

    /** 失败用量记录视图（不含 prompt 与回复正文）。 */
    public record ModelFailureView(Long id,
                                   String modelCode,
                                   Long userId,
                                   String errorCode,
                                   Integer latencyMs,
                                   String requestId,
                                   Instant createdAt) {

        public static ModelFailureView of(ModelFailureRow row) {
            if (row == null) {
                return null;
            }
            return new ModelFailureView(row.getId(), row.getModelCode(), row.getUserId(),
                    row.getErrorCode(), row.getLatencyMs(), row.getRequestId(), row.getCreatedAt());
        }
    }

    /** 失败记录列表（契约字段顺序 items / total / page / size）。 */
    public record ModelFailureList(List<ModelFailureView> items, long total, int page, int size) {

        public static ModelFailureList of(List<ModelFailureRow> rows, long total, int page, int size) {
            if (rows == null || rows.isEmpty()) {
                return new ModelFailureList(List.of(), total, page, size);
            }
            List<ModelFailureView> items = new ArrayList<>(rows.size());
            for (ModelFailureRow row : rows) {
                items.add(ModelFailureView.of(row));
            }
            return new ModelFailureList(List.copyOf(items), total, page, size);
        }
    }

    // =========================================================================
    // 入参命令（全部字段可空：POST 用它建，PATCH 用它局部覆盖）
    // =========================================================================

    /**
     * 供应商新建/更新命令；{@code null} 表示「不改这一列」。
     *
     * <p><b>{@code reason} 为什么不在契约 {@code ProviderUpsertRequest} 里却又收了</b>：
     * 端点声明了错误码 2012（{@code REASON_REQUIRED}），但请求 schema 没有承载原因的字段，
     * 说明设计上「原因可选」。若照 schema 要求必填，前端按契约写的表单会 100% 失败；
     * 若完全忽略 2012，那个错误码就永远不可达。所以取中间：可选，但给了就必须有意义
     * （≥5 字），并原样写进 {@code audit_log.reason}——后台每一次配置变更都要能回答
     * 「谁在什么时候因为什么改的」。
     */
    public record ProviderUpsertCommand(String code,
                                        String name,
                                        String protocol,
                                        String baseUrl,
                                        String apiPath,
                                        String authType,
                                        Integer timeoutMs,
                                        Integer maxRetries,
                                        Boolean supportsStream,
                                        String status,
                                        Integer sortOrder,
                                        String reason) {
    }

    /** 单个能力项入参。 */
    public record CapabilityCommand(String capability, String level, String remark) {
    }

    /**
     * 模型新建/更新命令。
     *
     * <p>{@code capabilities} 非 {@code null} 即「全量替换」：先软删该模型下所有能力行，
     * 再批量插入本次提交的项。{@code null} 表示不动能力矩阵；空数组表示「清空」
     * （等价于该模型全部能力都是 NONE）——两者语义不同，不能混为一谈。
     *
     * <p>{@code reason} 与 {@link ProviderUpsertCommand} 同理：可选，给了就必须有意义，
     * 并原样写进 {@code audit_log.reason}。
     */
    public record ModelUpsertCommand(String providerCode,
                                     String code,
                                     String displayName,
                                     String upstreamName,
                                     String modelType,
                                     Integer contextWindow,
                                     Integer maxOutputTokens,
                                     BigDecimal inputPricePer1k,
                                     BigDecimal outputPricePer1k,
                                     String currency,
                                     Boolean isPlatform,
                                     Boolean isDefault,
                                     String status,
                                     Integer sortOrder,
                                     List<CapabilityCommand> capabilities,
                                     String reason) {
    }

    /** 连通性测试入参。 */
    public record ModelTestCommand(String prompt, String credentialMode) {
    }

    // =========================================================================
    // 枚举映射（出口方向 = api*；入参方向 = db*）
    // =========================================================================

    /** 库 {@code ENABLED/DISABLED} → 契约 {@code ACTIVE/DISABLED}。 */
    public static String apiProviderStatus(String dbStatus) {
        if (dbStatus == null) {
            // 库上有 NOT NULL DEFAULT 'ENABLED'，读不到值只能是查询列缺失；按契约最保守的 DISABLED 输出，
            // 避免把一个状态未知的供应商在后台显示成「启用」。
            return "DISABLED";
        }
        return switch (dbStatus.trim().toUpperCase(Locale.ROOT)) {
            case "ENABLED" -> "ACTIVE";
            default -> "DISABLED";
        };
    }

    /** 契约 {@code ACTIVE/DISABLED} → 库 {@code ENABLED/DISABLED}；{@code null} 原样返回表示不修改。 */
    public static String dbProviderStatus(String apiStatus) {
        String v = trimToNull(apiStatus);
        if (v == null) {
            return null;
        }
        String upper = v.toUpperCase(Locale.ROOT);
        return switch (upper) {
            case "ACTIVE" -> ModelProvider.STATUS_ENABLED;
            case "DISABLED" -> "DISABLED";
            default -> throw unsupported("status", v, PROVIDER_STATUS_API);
        };
    }

    /** 库模型状态 → 契约。{@code ENABLED→ACTIVE}，其余同名。 */
    public static String apiModelStatus(String dbStatus) {
        if (dbStatus == null) {
            return "DISABLED";
        }
        return switch (dbStatus.trim().toUpperCase(Locale.ROOT)) {
            case "ENABLED" -> "ACTIVE";
            case "DEPRECATED" -> "DEPRECATED";
            default -> "DISABLED";
        };
    }

    /** 契约模型状态 → 库；{@code null} 表示不修改。 */
    public static String dbModelStatus(String apiStatus) {
        String v = trimToNull(apiStatus);
        if (v == null) {
            return null;
        }
        String upper = v.toUpperCase(Locale.ROOT);
        return switch (upper) {
            case "ACTIVE" -> ModelDefinition.STATUS_ENABLED;
            case "DISABLED" -> "DISABLED";
            case "DEPRECATED" -> "DEPRECATED";
            default -> throw unsupported("status", v, MODEL_STATUS_API);
        };
    }

    /** 库 {@code model_type} → 契约：{@code VISION → IMAGE}，其余同名。 */
    public static String apiModelType(String dbType) {
        if (dbType == null) {
            return null;
        }
        String upper = dbType.trim().toUpperCase(Locale.ROOT);
        return "VISION".equals(upper) ? "IMAGE" : upper;
    }

    /**
     * 契约 {@code model_type} → 库：{@code IMAGE → VISION}；{@code null} 表示不修改。
     *
     * <p>同时接受库名 {@code VISION}：用户端 {@code ModelService} 的筛选参数历史上就允许它，
     * 后台若只认 {@code IMAGE}，同一个模型在前端两个页面会有两种写法。
     */
    public static String dbModelType(String apiType) {
        String v = trimToNull(apiType);
        if (v == null) {
            return null;
        }
        String upper = v.toUpperCase(Locale.ROOT);
        if ("VISION".equals(upper)) {
            return ModelDefinition.TYPE_VISION;
        }
        if (!MODEL_TYPE_API.contains(upper)) {
            throw unsupported("modelType", v, MODEL_TYPE_API);
        }
        return "IMAGE".equals(upper) ? ModelDefinition.TYPE_VISION : upper;
    }

    /** 库 {@code protocol} → 契约：{@code OPENAI_COMPATIBLE → OPENAI}，其余同名。 */
    public static String apiProtocol(String dbProtocol) {
        if (dbProtocol == null) {
            return null;
        }
        String upper = dbProtocol.trim().toUpperCase(Locale.ROOT);
        return "OPENAI_COMPATIBLE".equals(upper) ? "OPENAI" : upper;
    }

    /**
     * 契约 {@code protocol} → 库。
     *
     * <p>{@code CUSTOM} 在库约束里合法，但网关的 {@code ProviderProtocol} 只有
     * {@code OPENAI / ANTHROPIC / GEMINI} 三个值——存进来不会报错，跑连通性测试时
     * 会得到「未接入该协议」。这是刻意的：先允许登记，再由运营决定什么时候接适配器。
     */
    public static String dbProtocol(String apiProtocol) {
        String v = trimToNull(apiProtocol);
        if (v == null) {
            return null;
        }
        String upper = v.toUpperCase(Locale.ROOT);
        if (!PROTOCOL_API.contains(upper)) {
            throw unsupported("protocol", v, PROTOCOL_API);
        }
        return "OPENAI".equals(upper) ? "OPENAI_COMPATIBLE" : upper;
    }

    /** 契约与库的 {@code auth_type} 同名，只做取值校验。 */
    public static String dbAuthType(String apiAuthType) {
        String v = trimToNull(apiAuthType);
        if (v == null) {
            return null;
        }
        String upper = v.toUpperCase(Locale.ROOT);
        if (!AUTH_TYPE.contains(upper)) {
            throw unsupported("authType", v, AUTH_TYPE);
        }
        return upper;
    }

    /** 契约能力名（小写）→ 库能力名（大写枚举）。 */
    public static String dbCapabilityName(String apiCapability) {
        String v = trimToNull(apiCapability);
        if (v == null) {
            throw new BizException(ErrorCode.INVALID_PARAM, "capability 不能为空",
                    Map.of("supportedCapabilities", CAPABILITY_NAME));
        }
        String upper = v.toUpperCase(Locale.ROOT);
        if (!CAPABILITY_NAME.contains(upper)) {
            throw unsupported("capability", v, CAPABILITY_NAME);
        }
        return upper;
    }

    /** 库能力名（大写）→ 契约能力名（小写）。 */
    public static String apiCapabilityName(String dbCapability) {
        return dbCapability == null ? null : dbCapability.trim().toLowerCase(Locale.ROOT);
    }

    /** 能力等级：契约与库同名，只做取值校验。 */
    public static String dbCapabilityLevel(String apiLevel) {
        String v = trimToNull(apiLevel);
        if (v == null) {
            // 库里 level 有 DEFAULT 'FULL'，这里也显式给 'FULL'：批量插入的 SQL 写的是
            // COALESCE(#{r.level}, 'FULL')，若真把 null 传进 JDBC，PostgreSQL 会因为
            // 推断不出参数类型而报 "could not determine data type of parameter"。
            // 在 Java 侧就定成 FULL 既避开这个坑，也与「登记即视为支持」的既有语义一致。
            return ModelCapability.LEVEL_FULL;
        }
        String upper = v.toUpperCase(Locale.ROOT);
        if (!CAPABILITY_LEVEL.contains(upper)) {
            throw unsupported("level", v, CAPABILITY_LEVEL);
        }
        return upper;
    }

    // =========================================================================
    // 小工具
    // =========================================================================

    /** 把 {@code null}、空串、纯空白统一成 {@code null}，避免「空字符串被当成有效值写库」。 */
    public static String trimToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String t = raw.trim();
        return t.isEmpty() ? null : t;
    }

    /** 取必填文本，缺失抛 1001（报错里带字段名，前端能直接定位表单）。 */
    public static String requireText(String raw, String field) {
        String v = trimToNull(raw);
        if (v == null) {
            throw new BizException(ErrorCode.INVALID_PARAM, field + " 不能为空");
        }
        return v;
    }

    /**
     * 可选的「操作原因」：不填返回 {@code null}（不阻断），填了就必须是有效原因。
     *
     * <p>为什么不强制必填见 {@link ProviderUpsertCommand} 的说明：契约请求体里没有这个字段，
     * 强制就与按契约实现的前端互斥。但「填了 1 个字」这种等于没填的输入要拒掉——
     * 审计里一条 {@code reason="改"} 比没有更糟，它让人以为有据可查。
     * 端点声明了 2012，这条路径就是它唯一的真实出处。
     */
    public static String optionalReason(String raw) {
        String v = trimToNull(raw);
        if (v == null) {
            return null;
        }
        if (v.length() < 5) {
            throw new BizException(ErrorCode.REASON_REQUIRED,
                    "操作原因至少 5 个字符（不填可留空），它会进审计日志");
        }
        if (v.length() > 500) {
            // audit_log.reason 是 varchar(512)，超长会在写审计时被数据库拒绝
            throw new BizException(ErrorCode.INVALID_PARAM, "操作原因最多 500 字");
        }
        return v;
    }

    /**
     * 审计行的 {@code actor_name}。
     *
     * <p>审计表里存名字是为了让审计页不必 join {@code app_user} 就能显示「谁干的」；
     * 展示名缺失时退回邮箱，两者都没有才留空。
     */
    public static String actorNameOf(AppUser user) {
        if (user == null) {
            return null;
        }
        if (user.getDisplayName() != null && !user.getDisplayName().isBlank()) {
            return user.getDisplayName().trim();
        }
        return trimToNull(user.getEmail());
    }

    /** 能力行 → 视图列表（{@code null} 视为空列表）。 */
    public static List<CapabilityView> capabilityViews(List<ModelCapability> rows) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<CapabilityView> views = new ArrayList<>(rows.size());
        for (ModelCapability row : rows) {
            views.add(CapabilityView.of(row));
        }
        return List.copyOf(views);
    }

    /** 取值不在白名单时的统一错误：带上可选值，前端能据此把下拉项摆出来。 */
    private static BizException unsupported(String field, String value, List<String> supported) {
        return new BizException(ErrorCode.INVALID_PARAM,
                field + " 取值非法：" + value + "，允许：" + String.join("/", supported),
                Map.of("field", field, "supported", supported));
    }
}
