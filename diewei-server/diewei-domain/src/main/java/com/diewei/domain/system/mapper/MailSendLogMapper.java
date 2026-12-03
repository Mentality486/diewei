package com.diewei.domain.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.system.entity.MailSendLog;
import org.apache.ibatis.annotations.Mapper;

/**
 * 邮件发送记录 Mapper（只插入）。
 *
 * <p>只有「记录一次投递尝试」这一个写路径；查询走后台排查与 MyBatis-Plus 的 {@code selectPage}，
 * 故不写自定义 SQL。
 */
@Mapper
public interface MailSendLogMapper extends BaseMapper<MailSendLog> {
}
