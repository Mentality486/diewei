package com.diewei.domain.model.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.model.entity.ModelDefinition;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 模型定义 Mapper。
 *
 * <p>本批只读两件事：①默认 CHAT 模型（新 Agent 建模型配置行时用）；
 * ②按 code 查模型（校验客户端传来的 {@code modelCode} 是否可用）。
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
}
