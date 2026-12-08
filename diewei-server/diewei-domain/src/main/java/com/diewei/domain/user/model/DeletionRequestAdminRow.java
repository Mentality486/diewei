package com.diewei.domain.user.model;

import lombok.Data;

import java.time.Instant;

/**
 * 后台注销申请列表的一行（含 join 出来的脱敏前邮箱）。
 *
 * <p>{@code stepStatus} 用 {@code String} 承载 JSON 文本：{@code DataDeletionRequest}
 * 实体上的 {@code step_status} 走 {@code JsonbStringTypeHandler}，但这里是一条
 * 手写 {@code @Select}（不是走 {@code BaseMapper} 的结果映射），处理器不会生效。
 * SQL 里显式写 {@code step_status::text}，拿到的是干净的 JSON 字符串，
 * 交给 application 层解析成 Map 即可。
 *
 * <p>{@code subjectHash} 一并取回是为了「立即执行」接口的二次确认比对——
 * 契约要求管理员提交的 {@code confirmSubjectHash} 与目标一致才允许跳过冷静期。
 */
@Data
public class DeletionRequestAdminRow {

    private Long id;

    /** 注销完成后 {@code ON DELETE SET NULL} 会把它置空。 */
    private Long userId;

    /** 关联用户的原始邮箱；用户行已被物理删除时为 null。 */
    private String userEmail;

    private String scopeType;

    /** 库值：{@code PENDING}/{@code SCHEDULED}/{@code RUNNING}/{@code SUCCEEDED}/{@code FAILED}/{@code CANCELLED}。 */
    private String status;

    private Instant requestedAt;

    private Instant executeAt;

    private Instant startedAt;

    private Instant finishedAt;

    private Instant cancelledAt;

    /** JSON 文本，形如 {@code {"memories":"DONE","vectors":"RUNNING"}}。 */
    private String stepStatus;

    private String errorMessage;

    /** salt(SHA-256(user_id))；盐未配置时为 null（见 {@code SubjectHasher}）。 */
    private String subjectHash;
}
