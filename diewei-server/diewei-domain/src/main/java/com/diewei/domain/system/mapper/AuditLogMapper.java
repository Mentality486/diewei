package com.diewei.domain.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.system.entity.AuditLog;
import org.apache.ibatis.annotations.Mapper;

/**
 * 审计日志 Mapper（只插入）。
 *
 * <p>不写任何自定义 SQL：写入方永远是一次 {@code insert}，
 * 读取方（后台审计页）走 MyBatis-Plus 的 {@code selectPage}。
 * 表上有 {@code trg_audit_log_append_only} 触发器，UPDATE/DELETE 会被库拒绝，
 * 所以这里也不提供对应方法。
 */
@Mapper
public interface AuditLogMapper extends BaseMapper<AuditLog> {
}
