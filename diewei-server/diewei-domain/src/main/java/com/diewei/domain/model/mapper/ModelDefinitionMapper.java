package com.diewei.domain.model.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.model.entity.ModelDefinition;
import com.diewei.domain.model.model.ModelWithProviderRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

/**
 * 模型定义 Mapper。
 *
 * <p>本批（第 4 批＝Agent 设置与模型配置）读四件事：
 * ①默认 CHAT 模型（新 Agent 建模型配置行时用）；②按 code 查模型（校验客户端
 * 传来的 {@code modelCode} 是否可用）；③平台可用模型列表（{@code GET /models}）；
 * ④按 id 批量反查（模型绑定列表要回填 {@code modelCode}）。
 *
 * <p>为什么查库而不是硬编码 {@code deepseek-chat}：V6 种子里的默认模型是运营可改的，
 * 写死在代码里会让「换默认模型」变成一次发版。
 */
@Mapper
public interface ModelDefinitionMapper extends BaseMapper<ModelDefinition> {

    /**
     * 取当前默认的 CHAT 模型。
     *
     * <p>{@code is_default} 的唯一性只保证「同一 model_type 内唯一」
     * （{@code ux_model_definition_default ON (model_type)}），所以这里必须同时限定
     * {@code model_type='CHAT'}，否则 EMBEDDING 的默认行会一起被选中。
     * {@code LIMIT 1} 是防御性的：索引理论上已经保证唯一，但真出了重复行时
     * 「随便取一个」比「查询报错导致建不了 Agent」危害小。
     */
    @Select("""
            SELECT * FROM model_definition
            WHERE model_type = 'CHAT'
              AND is_default = TRUE
              AND status = 'ENABLED'
              AND is_platform = TRUE
              AND deleted_at IS NULL
            ORDER BY sort_order, id
            LIMIT 1
            """)
    ModelDefinition findDefaultChat();

    /**
     * 取某类型的平台默认模型（第 6 批新增：{@code EMBEDDING} 用途回落用）。
     *
     * <p>与 {@link #findDefaultChat()} 同一套条件，只把 {@code model_type} 变成参数——
     * {@code ux_model_definition_default ON (model_type)} 保证每种类型各自最多一行默认。
     *
     * <p><b>为什么仍然要求 {@code is_platform = TRUE}</b>：默认模型是「不选时用哪个」，
     * 平台默认必须带平台 Key 才调得通。{@code is_platform = FALSE} 的
     * {@code text-embedding-3-small}（V6:178）只能由用户 BYOK 后经
     * {@code agent_model_config.model_id} 显式指过去，不走这条回落路径。
     *
     * <p>返回 null 时调用方抛 1604 并说明「平台未配置默认的 X 模型」——
     * 这比返回一个「有行但调不通」的模型更早暴露部署缺口。
     */
    @Select("""
            SELECT * FROM model_definition
            WHERE model_type = #{modelType}
              AND is_default = TRUE
              AND status = 'ENABLED'
              AND is_platform = TRUE
              AND deleted_at IS NULL
            ORDER BY sort_order, id
            LIMIT 1
            """)
    ModelDefinition findDefaultByType(@Param("modelType") String modelType);

    /** 按平台内 code 查可用模型（客户端传入的 modelCode 用它校验）。 */
    @Select("""
            SELECT * FROM model_definition
            WHERE code = #{code}
              AND model_type = 'CHAT'
              AND status = 'ENABLED'
              AND is_platform = TRUE
              AND deleted_at IS NULL
            ORDER BY id
            LIMIT 1
            """)
    ModelDefinition findUsableChatByCode(@Param("code") String code);

    /** 按 id 查（{@code agent_model_config.model_id} 反查展示名）。 */
    @Select("""
            SELECT * FROM model_definition
            WHERE id = #{id} AND deleted_at IS NULL
            """)
    ModelDefinition findById(@Param("id") Long id);

    /**
     * 列出平台可用的模型（{@code GET /api/v1/models} 的主查询）。
     *
     * <p>只返回 {@code status='ENABLED' AND is_platform=TRUE}：
     * <ul>
     *   <li>{@code DISABLED} 是运营下架，{@code DEPRECATED} 是「还能用但别再用」，
     *       两者都不该出现在「可选模型」列表里——让客户端能选中一个马上要下线的模型，
     *       等于把下线通知做成故障。</li>
     *   <li>{@code is_platform=FALSE} 的模型没有平台 Key，普通用户选它必然失败；
     *       用户自己的 BYOK 模型由第 5 批的 api-keys 链路带出来。</li>
     * </ul>
     *
     * <p>{@code modelType} 为 null 时不过滤（契约 :1641 的 query 参数可选）。
     * 排序与 {@link #findDefaultChat()} 一致，让「默认模型」稳定地排在第一位。
     */
    @Select("""
            <script>
            SELECT * FROM model_definition
            WHERE status = 'ENABLED'
              AND is_platform = TRUE
              AND deleted_at IS NULL
            <if test="modelType != null">
              AND model_type = #{modelType}
            </if>
            ORDER BY sort_order, id
            </script>
            """)
    List<ModelDefinition> listUsable(@Param("modelType") String modelType);

    /**
     * 按 code 查可用模型（任意 {@code model_type}）。
     *
     * <p>与 {@link #findUsableChatByCode} 的差别是<b>不限定 CHAT</b>：
     * {@code PATCH /agents/{id}/model-configs/{purpose}} 可以给 EMBEDDING / ASR / TTS
     * 等辅助用途换模型。仍然要求 {@code is_platform=TRUE}，理由同上——
     * 平台侧没有平台 Key 的模型，用户选了也调不通。
     */
    @Select("""
            SELECT * FROM model_definition
            WHERE code = #{code}
              AND model_type = #{modelType}
              AND status = 'ENABLED'
              AND is_platform = TRUE
              AND deleted_at IS NULL
            ORDER BY id
            LIMIT 1
            """)
    ModelDefinition findUsableByCode(@Param("code") String code, @Param("modelType") String modelType);

    /** 批量按 id 取（{@code agent_model_config} 列表要回填每个绑定的 modelCode）。 */
    @Select("""
            <script>
            SELECT * FROM model_definition
            WHERE deleted_at IS NULL
              AND id IN
              <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<ModelDefinition> listByIds(@Param("ids") List<Long> ids);

    /**
     * 按供应商取可用模型（含 {@code is_platform=FALSE} 的纯 BYOK 模型）。
     *
     * <p>{@code GET /models} 的说明是「平台模型 + 已配置 BYOK 的供应商模型」，
     * 所以除了 {@link #listUsable} 那批平台模型，还要把「用户在该供应商下
     * 有 ACTIVE Key」的非平台模型带出来——这类模型平台没有 Key，
     * 用户不配 BYOK 就算选了也调不通，配了才该出现在列表里。
     *
     * <p>空集合必须先由调用方短路：MyBatis 的 {@code <foreach>} 对空列表
     * 会拼出 {@code IN ()}，PG 直接语法错（不是返回空集）。
     */
    @Select("""
            <script>
            SELECT * FROM model_definition
            WHERE status = 'ENABLED'
              AND deleted_at IS NULL
              AND provider_id IN
              <foreach collection="providerIds" item="pid" open="(" separator="," close=")">#{pid}</foreach>
            ORDER BY sort_order, id
            </script>
            """)
    List<ModelDefinition> listEnabledByProviders(@Param("providerIds") List<Long> providerIds);

    /**
     * 按 code 查<b>可用</b>模型，<b>不</b>限制 {@code is_platform}。
     *
     * <p>BYOK 专用：用户给自己配了 Key 的供应商下，可能挂着一个
     * {@code is_platform=FALSE} 的模型（平台没买这个模型，但用户自己有 Key）。
     * {@link #findUsableByCode} 与 {@link #findUsableChatByCode} 都硬编码
     * {@code is_platform = TRUE}，会把这类模型挡在门外——所以 BYOK 分支
     * 必须走这条不加该条件的查询。
     *
     * <p>调用方<b>必须</b>自己校验「该模型的供应商下确实有这个用户的 ACTIVE Key」，
     * 否则任何人都能凭 code 切换到一个平台根本不供给的模型。
     */
    @Select("""
            SELECT * FROM model_definition
            WHERE code = #{code}
              AND model_type = #{modelType}
              AND status = 'ENABLED'
              AND deleted_at IS NULL
            ORDER BY is_platform DESC, id
            LIMIT 1
            """)
    ModelDefinition findEnabledByCode(@Param("code") String code, @Param("modelType") String modelType);

    // ------------------------------------------------------------------
    // 第 9 批（后台接口）新增。上面已有的方法一律不改。
    // ------------------------------------------------------------------

    /**
     * 后台模型列表的联合投影列，避免四条查询各写一遍别名。
     *
     * <p><b>末尾那个空格是必需的</b>：它被当作 {@code SELECT} 与 {@code FROM} 之间的
     * 分隔符直接拼进 SQL。拼进 SQL 的下一段常常是文本块，而文本块会剥离每行尾随空格，
     * 所以不能指望下一段自带前导空白——少这一个空格就会拼出
     * {@code ... sort_orderFROM model_definition}，编译期看不出来，
     * 运行到这个接口才报语法错。
     */
    String ADMIN_COLUMNS = "d.id AS id, "
            + "p.code AS provider_code, "
            + "d.code AS code, "
            + "d.display_name AS display_name, "
            + "d.upstream_name AS upstream_name, "
            + "d.model_type AS model_type, "
            + "d.context_window AS context_window, "
            + "d.max_output_tokens AS max_output_tokens, "
            + "d.input_price_per_1k AS input_price_per_1k, "
            + "d.output_price_per_1k AS output_price_per_1k, "
            + "d.currency AS currency, "
            + "d.is_platform AS is_platform, "
            + "d.is_default AS is_default, "
            + "d.status AS status, "
            + "d.sort_order AS sort_order ";

    /**
     * 后台模型全量列表（{@code GET /api/v1/admin/models} 无过滤分支）。
     *
     * <p>与 {@link #listUsable} 的差别是<b>不带任何业务过滤</b>：后台要能看到
     * {@code DISABLED} / {@code DEPRECATED} / {@code is_platform=FALSE} 的模型，
     * 否则下架一个模型之后就再也改不回来。
     */
    @Select("SELECT " + ADMIN_COLUMNS + """
            FROM model_definition d
            LEFT JOIN model_provider p ON p.id = d.provider_id
            WHERE d.deleted_at IS NULL
            ORDER BY p.sort_order ASC NULLS LAST, d.sort_order ASC, d.id ASC
            """)
    List<ModelWithProviderRow> listAllWithProvider();

    /**
     * 后台模型分页列表（三个过滤条件都可为空）。
     *
     * <p>{@code providerCode} 过滤落在 join 后的 {@code p.code} 上而不是
     * {@code d.provider_id}：后台界面的下拉框里给用户看的是 code，让他先查
     * id 再填是多余的。走 {@code LEFT JOIN} 后这个条件实际会退化成内连接语义
     * （{@code p.code} 为 null 的行永不匹配），这正是「按供应商筛选」应有的行为。
     */
    @Select("<script>SELECT " + ADMIN_COLUMNS + """
            FROM model_definition d
            LEFT JOIN model_provider p ON p.id = d.provider_id
            WHERE d.deleted_at IS NULL
            <if test="providerCode != null and providerCode != ''">
              AND p.code = #{providerCode}
            </if>
            <if test="modelType != null and modelType != ''">
              AND d.model_type = #{modelType}
            </if>
            <if test="status != null and status != ''">
              AND d.status = #{status}
            </if>
            ORDER BY p.sort_order ASC NULLS LAST, d.sort_order ASC, d.id ASC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<ModelWithProviderRow> listPage(@Param("providerCode") String providerCode,
                                        @Param("modelType") String modelType,
                                        @Param("status") String status,
                                        @Param("limit") int limit,
                                        @Param("offset") long offset);

    /** 与 {@link #listPage} 同条件的总数。 */
    @Select("""
            <script>
            SELECT COUNT(*)
            FROM model_definition d
            LEFT JOIN model_provider p ON p.id = d.provider_id
            WHERE d.deleted_at IS NULL
            <if test="providerCode != null and providerCode != ''">
              AND p.code = #{providerCode}
            </if>
            <if test="modelType != null and modelType != ''">
              AND d.model_type = #{modelType}
            </if>
            <if test="status != null and status != ''">
              AND d.status = #{status}
            </if>
            </script>
            """)
    long countPage(@Param("providerCode") String providerCode,
                   @Param("modelType") String modelType,
                   @Param("status") String status);

    /**
     * 按 id 批量取联合投影（后台详情/列表回填供应商）。调用方短路空集。
     *
     * <p><b>这里整段用普通字符串拼接而不是文本块</b>：{@link #ADMIN_COLUMNS}
     * 本身是普通字符串拼接、末尾没有换行符，而文本块会剥离每行尾随空格，
     * 写成 {@code SELECT """ + ADMIN_COLUMNS} 会拼出 {@code SELECTd.id AS id}
     * ——SQL 语法错，但编译期完全看不出来，只有运行时才报。
     * 统一用 {@code "SELECT " + ...} 显式带一个空格，是这里唯一安全的写法。
     */
    @Select("<script>"
            + "SELECT " + ADMIN_COLUMNS + " "
            + "FROM model_definition d "
            + "LEFT JOIN model_provider p ON p.id = d.provider_id "
            + "WHERE d.deleted_at IS NULL "
            + "  AND d.id IN "
            + "<foreach collection=\"ids\" item=\"id\" open=\"(\" separator=\",\" close=\")\">#{id}</foreach> "
            + "ORDER BY d.id ASC "
            + "</script>")
    List<ModelWithProviderRow> listWithProviderByIds(@Param("ids") List<Long> ids);

    // ------------------------------------------------------------------
    // 第 9.x 批（个人自定义模型，D-168）新增。上面已有的方法一律不改。
    // ------------------------------------------------------------------

    /**
     * 按 code 查对该用户可用的模型：平台模型 或 自己建的自定义模型。
     *
     * <p>平台优先（{@code ORDER BY is_platform DESC}）：同一个 code 用户自建过，
     * 但平台也有，选平台的——平台的 Key 一定有，用户自己的 Key 未必还有效。
     */
    @Select("""
            SELECT * FROM model_definition
            WHERE code = #{code}
              AND model_type = #{modelType}
              AND status = 'ENABLED'
              AND deleted_at IS NULL
              AND (is_platform = TRUE OR owner_user_id = #{userId})
            ORDER BY is_platform DESC, id
            LIMIT 1
            """)
    ModelDefinition findEnabledByCodeForUser(@Param("code") String code,
                                             @Param("modelType") String modelType,
                                             @Param("userId") Long userId);

    /** 该用户可见的模型：平台模型 + 自己建的自定义模型。 */
    @Select("""
            SELECT * FROM model_definition
            WHERE status = 'ENABLED'
              AND deleted_at IS NULL
              AND (is_platform = TRUE OR owner_user_id = #{userId})
            ORDER BY is_platform DESC, model_type, sort_order, id
            """)
    List<ModelDefinition> listForUser(@Param("userId") Long userId);

    /**
     * 软删用户自建模型（只删自己的）。
     *
     * <p>显式写 {@code deleted_at} 而不是走 {@code updateById}：{@code @TableLogic}
     * 列在 {@code updateById} 里会被静默忽略（D-112 的老坑）。
     */
    @Update("""
            UPDATE model_definition
               SET deleted_at = #{now},
                   updated_at = #{now}
             WHERE id = #{id}
               AND owner_user_id = #{userId}
               AND deleted_at IS NULL
            """)
    int softDeleteOwn(@Param("id") Long id,
                      @Param("userId") Long userId,
                      @Param("now") Instant now);
}
