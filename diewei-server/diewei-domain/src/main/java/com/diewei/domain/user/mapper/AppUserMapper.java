package com.diewei.domain.user.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.user.entity.AppUser;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 用户 Mapper。
 *
 * <p>只在 {@code diewei-domain} 里出现（ARCHITECTURE AR-04）；{@code api}/{@code admin}/{@code application}
 * 包内不得有 {@code @Mapper}，由 ArchUnit 用例 {@code ArchitectureTest} 守护。
 */
@Mapper
public interface AppUserMapper extends BaseMapper<AppUser> {

    /**
     * 按规范化邮箱查用户。
     *
     * <p>用 {@code email_normalized} 而非 {@code email}：索引 {@code ux_app_user_email} 建在
     * 前者上（V1__extensions_and_identity.sql:118），查后者会导致全表扫描。
     *
     * <p>SQL 里显式写 {@code deleted_at IS NULL}：MyBatis-Plus 的 {@code @TableLogic} 只对
     * 它自己生成的语句生效，手写 {@code @Select} 不受其管辖——漏写会把已注销账号查出来。
     */
    @Select("""
            SELECT * FROM app_user
             WHERE email_normalized = #{emailNormalized}
               AND deleted_at IS NULL
             LIMIT 1
            """)
    AppUser findByEmailNormalized(@Param("emailNormalized") String emailNormalized);

    /** 统计某租户下的端用户数（注册时校验一人一租户的兜底）。 */
    @Select("""
            SELECT count(*) FROM app_user
             WHERE tenant_id = #{tenantId}
               AND user_type = 'END_USER'
               AND deleted_at IS NULL
            """)
    long countByTenant(@Param("tenantId") Long tenantId);
}
