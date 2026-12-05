package com.diewei.domain.media.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 媒体清理任务（{@code media_cleanup_task}，V4:430）。
 *
 * <p><b>{@code tenant_id} 可空</b>：系统级扫描（过期孤儿）产生的清理任务没有
 * 「属于哪个租户」的概念，那时 {@code tenant_id} 为 null。而用户主动删除
 * 产生的任务带租户。后台列表要能同时展示两类，所以查询不能强制
 * {@code tenant_id = ?}。
 *
 * <p><b>为什么不直接删对象</b>：删除 S3 对象与删数据库行不是原子操作。
 * 先写任务再异步删，失败可以重试；反过来（先删对象再写任务）失败会留下
 * 「数据库说还在、对象已经没了」的裂图。顺序上宁可「对象多留一会儿」。
 */
@Getter
@Setter
@TableName("media_cleanup_task")
public class MediaCleanupTask {

    /** 过期。 */
    public static final String REASON_EXPIRED = "EXPIRED";
    /** 孤儿（无引用）。 */
    public static final String REASON_ORPHAN = "ORPHAN";
    /** 用户删除。 */
    public static final String REASON_USER_DELETED = "USER_DELETED";
    /** 账号删除。 */
    public static final String REASON_ACCOUNT_DELETED = "ACCOUNT_DELETED";
    /** 上传失败残留。 */
    public static final String REASON_FAILED_UPLOAD = "FAILED_UPLOAD";

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_RUNNING = "RUNNING";
    public static final String STATUS_SUCCEEDED = "SUCCEEDED";
    public static final String STATUS_FAILED = "FAILED";
    /** 跳过（对象本来就不存在，或已被别的任务清掉）。 */
    public static final String STATUS_SKIPPED = "SKIPPED";

    @TableId
    private Long id;

    /** 可空：系统级任务为 null。 */
    private Long tenantId;

    private Long mediaId;

    private String reason;

    private String status;

    /** 清理前该媒体被引用的次数。 */
    private Integer beforeCount;

    /** 清理后剩余（正常应为 0）。 */
    private Integer afterCount;

    private Instant executeAt;

    private Instant startedAt;

    private Instant finishedAt;

    private String errorMessage;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant updatedAt;

    @TableLogic
    private Instant deletedAt;

    /** 是否已终结。 */
    public boolean isSettled() {
        return STATUS_SUCCEEDED.equals(status) || STATUS_FAILED.equals(status)
                || STATUS_SKIPPED.equals(status);
    }
}
