package com.diewei.domain.tenant.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.tenant.entity.Tenant;
import org.apache.ibatis.annotations.Mapper;

/**
 * 租户 Mapper。
 *
 * <p>没有自定义 SQL：注册时只是 {@code insert}，其余查询都是主键/编码单条查，
 * MyBatis-Plus 的 {@code selectById} 已足够。避免为了"看起来完整"写一堆用不到的 SQL。
 */
@Mapper
public interface TenantMapper extends BaseMapper<Tenant> {
}
