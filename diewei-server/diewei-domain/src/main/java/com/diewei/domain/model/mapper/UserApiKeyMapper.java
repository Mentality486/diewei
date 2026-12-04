package com.diewei.domain.model.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.model.entity.UserApiKey;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 用户 API Key Mapper（本批只读，见实体类注释）。
 *
 * <p>所有查询都带 {@code tenant_id + user_id}：越权在 SQL 层查不到，
 * 而不是查到了再在 Java 里比对。返回 null 时调用方统一抛 1609
 * （契约「含越权访问」），不返回 1004，否则攻击者能区分
 * 「这个 id 存在但不是你的」与「根本不存在」。
 */
@Mapper
public interface UserApiKeyMapper extends BaseMapper<UserApiKey> {

    /** 取「属于这个租户这个用户」的 key（含 {@code encryptedKey}，仅在调用方真的要用时才拿）。 */
    @Select("""
            SELECT * FROM user_api_key
            WHERE id = #{id}
              AND tenant_id = #{tenantId}
              AND user_id = #{userId}
              AND deleted_at IS NULL
            """)
    UserApiKey findOwned(@Param("id") Long id,
                         @Param("tenantId") Long tenantId,
                         @Param("userId") Long userId);

    /**
     * 统计该用户在某个供应商下有几个可用（{@code ACTIVE}）的 key。
     *
     * <p>BYOK 切换模型时用它给 {@code credentialMode} 一个默认值：
     * 只有当这个供应商下确实有 ACTIVE 的 key，{@code BOTH} 才是诚实的描述。
     * 数 {@code ACTIVE} 而不是全部：{@code INVALID} 的 key 留着是为了让用户看到
     * 「这把失效了」，但它不能支撑一次真实调用。
     */
    @Select("""
            SELECT count(*) FROM user_api_key
            WHERE tenant_id = #{tenantId}
              AND user_id = #{userId}
              AND provider_id = #{providerId}
              AND status = 'ACTIVE'
              AND deleted_at IS NULL
            """)
    long countActiveByProvider(@Param("tenantId") Long tenantId,
                              @Param("userId") Long userId,
                              @Param("providerId") Long providerId);

    /**
     * 该用户「有可用 BYOK」的供应商 id 集合。
     *
     * <p>{@code GET /api/v1/models} 要给每个模型标 {@code credentialMode}，
     * 逐模型调 {@link #countActiveByProvider} 是 N+1（5 个模型 5 次查询）。
     * 一次取回供应商集合，在内存里判 {@code contains}。
     *
     * <p>只取 {@code ACTIVE}：{@code INVALID} 的 key 用户能看到，但撑不起一次调用，
     * 把它算进 {@code BOTH} 会让客户端放行一次注定 1601 的切换。
     */
    @Select("""
            SELECT DISTINCT provider_id FROM user_api_key
            WHERE tenant_id = #{tenantId}
              AND user_id = #{userId}
              AND status = 'ACTIVE'
              AND deleted_at IS NULL
            """)
    java.util.List<Long> listActiveProviderIds(@Param("tenantId") Long tenantId,
                                               @Param("userId") Long userId);
}
