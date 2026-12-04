package com.diewei.domain.model.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.model.entity.ModelCapability;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 模型能力矩阵 Mapper。
 *
 * <p>只有读：能力矩阵由运营在后台维护（第 9 批），端用户侧永不写入。
 *
 * <p><b>为什么按 {@code model_id IN (...)} 批量查而不是逐模型查</b>：
 * {@code GET /api/v1/models} 要一次返回 5 个模型 × 多条能力，逐模型查是 N+1；
 * 而 {@code ux_model_capability (model_id, capability)} 让这条 IN 查询走索引。
 */
@Mapper
public interface ModelCapabilityMapper extends BaseMapper<ModelCapability> {

    /** 批量取能力行（用于模型列表）。空入参返回空列表，由调用方短路，不查库。 */
    @Select("""
            <script>
            SELECT * FROM model_capability
            WHERE deleted_at IS NULL
              AND model_id IN
              <foreach collection="modelIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            ORDER BY model_id, capability
            </script>
            """)
    List<ModelCapability> listByModelIds(@Param("modelIds") List<Long> modelIds);

    /** 单个模型的全部能力（用于切换模型时判定 1605）。 */
    @Select("""
            SELECT * FROM model_capability
            WHERE model_id = #{modelId}
              AND deleted_at IS NULL
            ORDER BY capability
            """)
    List<ModelCapability> listByModelId(@Param("modelId") Long modelId);
}
