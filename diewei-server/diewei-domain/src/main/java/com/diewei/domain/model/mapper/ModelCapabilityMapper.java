package com.diewei.domain.model.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.model.entity.ModelCapability;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 模型能力矩阵 Mapper。
 *
 * <p>读方法供端用户侧判断「这个模型能不能看图/能不能流式」；写方法（第 9 批新增）
 * 只给后台的「改模型」用。端用户侧永不写入——能力矩阵是平台配置，
 * 用户既无权读它的维护接口，也没有任何路径能改到它。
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

    // ------------------------------------------------------------------
    // 第 9 批（后台接口）新增。上面已有的方法一律不改。
    // ------------------------------------------------------------------

    /**
     * 软删某模型的全部能力行（后台改模型时「先清空再按新列表重建」）。
     *
     * <p><b>为什么是软删而不是 DELETE</b>：{@code model_capability} 的
     * {@code model_id} 外键虽然带 {@code ON DELETE CASCADE}，但那是删
     * {@code model_definition} 物理行时才触发；这里只是在同一个模型下重排能力。
     * 软删保住「这个模型曾经支持过视觉」的痕迹，也让 {@code ux_model_capability}
     * （条件唯一索引，{@code WHERE deleted_at IS NULL}）允许重新插入同一组合。
     *
     * <p>硬删也能达到同样效果，但会丢掉操作痕迹；而这条链路是运营在动模型能力矩阵，
     * 恰恰是最需要事后追溯的场景之一。
     *
     * @return 被软删的行数（0 表示该模型原本没有能力行，属正常情况）
     */
    @Update("""
            UPDATE model_capability
            SET deleted_at = now(), updated_at = now()
            WHERE model_id = #{modelId}
              AND deleted_at IS NULL
            """)
    int deleteByModelId(@Param("modelId") Long modelId);

    /**
     * 批量插入能力行（重建时用）。
     *
     * <p>单条 {@code INSERT ... VALUES (...),(...)} 而不是 {@code foreach} 拼多条语句：
     * 一次往返、一次解析，且中间不会出现「插了一半」的可见状态。
     *
     * <p>{@code ON CONFLICT ... WHERE deleted_at IS NULL DO NOTHING} 让「重复提交同一份
     * 能力列表」变成幂等操作。冲突判定必须带与 {@code ux_model_capability}
     * 相同的条件谓词，否则 PG 找不到可落地的唯一索引直接报错。
     *
     * <p>调用方必须短路空集合：{@code VALUES} 后跟空列表是语法错误。
     *
     * @param rows 待插入行（{@code modelId} 与 {@code capability} 必填）
     */
    @Insert("""
            <script>
            INSERT INTO model_capability (model_id, capability, level, created_at, updated_at)
            VALUES
            <foreach collection="rows" item="r" separator=",">
              (#{r.modelId}, #{r.capability}, COALESCE(#{r.level}, 'FULL'), now(), now())
            </foreach>
            ON CONFLICT (model_id, capability) WHERE deleted_at IS NULL DO NOTHING
            </script>
            """)
    int insertBatch(@Param("rows") List<ModelCapability> rows);
}
