package com.diewei.domain.memory.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.memory.entity.AgentMemory;
import com.diewei.domain.memory.entity.MemoryScore;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

/**
 * 记忆主表访问。所有语句显式带 {@code tenant_id}。
 *
 * <p>两条贯穿全文件的约定：
 * <ol>
 *   <li><b>软删条件手写 {@code deleted_at IS NULL}</b>，不依赖 {@code @TableLogic} 的自动追加——
 *       自动追加只对 MyBatis-Plus 生成的基础语句生效，对本 Mapper 里手写的
 *       {@code <script>} SQL 不生效；两套混用会让「已删的行」在某些语句里漏出来。</li>
 *   <li><b>向量不进实体</b>：{@code embedding} 是 {@code halfvec(1536)}，JDBC 无对应类型，
 *       读写都用 {@code CAST(#{embedding} AS halfvec)}，Java 侧只传 {@code [0.1,0.2,...]} 文本。</li>
 * </ol>
 */
@Mapper
public interface AgentMemoryMapper extends BaseMapper<AgentMemory> {

    /** 按 id 取，带租户过滤（跨租户等同不存在，不泄露存在性）。 */
    @Select("""
            SELECT * FROM agent_memory
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    AgentMemory findOwned(@Param("id") Long id, @Param("tenantId") Long tenantId);

    /**
     * 按 id 取并加行锁，供「用户编辑」「确认/拒绝」「裁决冲突」这类读改写用。
     *
     * <p>用 {@code FOR UPDATE} 而不是乐观锁：这几条路径要守的不止 {@code version_no}，
     * 还有 {@code fact_status} 与 {@code confirmation_status}
     * （「同时确认和拒绝」用版本号是拦不住的）。
     */
    @Select("""
            SELECT * FROM agent_memory
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
             FOR UPDATE
            """)
    AgentMemory lockOwned(@Param("id") Long id, @Param("tenantId") Long tenantId);

    /**
     * 取可注入上下文的记忆（供 {@code ChatService} 组装系统提示）。
     *
     * <p>口径就是 {@link com.diewei.domain.memory.entity.AgentMemory#injectable()} 的 SQL 版：
     * {@code ACTIVE} + 已确认（{@code AUTO_SAVED}/{@code CONFIRMED}）+ 非敏感 + 未删。
     * <b>待确认与已拒绝一律不进上下文</b>（FR-MEM-04）——用户没点头的事实不能当已知条件。
     *
     * <p>按 {@code reinforce_count DESC, updated_at DESC} 排序：被反复印证的事实优先，
     * 记忆条数很多时先丢最久没被提到的那批。
     */
    @Select("""
            SELECT * FROM agent_memory
             WHERE tenant_id = #{tenantId} AND agent_id = #{agentId}
               AND fact_status = 'ACTIVE'
               AND confirmation_status IN ('AUTO_SAVED', 'CONFIRMED')
               AND is_sensitive = FALSE
               AND deleted_at IS NULL
             ORDER BY reinforce_count DESC, updated_at DESC, id DESC
             LIMIT #{limit}
            """)
    List<AgentMemory> listInjectable(@Param("tenantId") Long tenantId,
                                     @Param("agentId") Long agentId,
                                     @Param("limit") int limit);

    /**
     * 列表，游标按 {@code (updated_at DESC, id DESC)}。
     *
     * <p>行比较 {@code (updated_at, id) < (?, ?)} 而不是 {@code updated_at < ?}：
     * 同一毫秒的多条记忆在后者下会整段丢失（跳过），前者靠 id 兜底。
     */
    @Select("""
            <script>
            SELECT * FROM agent_memory
             WHERE tenant_id = #{tenantId} AND agent_id = #{agentId}
               AND deleted_at IS NULL AND fact_status &lt;&gt; 'DELETED'
            <if test="memoryType != null and memoryType != ''">
               AND memory_type = #{memoryType}
            </if>
            <if test="factStatus != null and factStatus != ''">
               AND fact_status = #{factStatus}
            </if>
            <if test="layerType != null and layerType != ''">
               AND layer_type = #{layerType}
            </if>
            <if test="cursorUpdatedAt != null and cursorId != null">
               AND (updated_at, id) &lt; (#{cursorUpdatedAt}, #{cursorId})
            </if>
            ORDER BY updated_at DESC, id DESC
            LIMIT #{limit}
            </script>
            """)
    List<AgentMemory> page(@Param("tenantId") Long tenantId,
                           @Param("agentId") Long agentId,
                           @Param("memoryType") String memoryType,
                           @Param("factStatus") String factStatus,
                           @Param("layerType") String layerType,
                           @Param("cursorUpdatedAt") Instant cursorUpdatedAt,
                           @Param("cursorId") Long cursorId,
                           @Param("limit") int limit);

    /**
     * 按槽位取活跃记忆，用于新增时的撞槽判定与自动强化。
     *
     * <p>只判 {@code memory_key} 非空的情况以对齐 {@code ux_memory_slot_active}：
     * 该索引的 WHERE 是 {@code memory_key IS NOT NULL}，即「无槽位的记忆可以重复存在」
     * （例如两条互不相干的事件记忆）。
     */
    @Select("""
            SELECT * FROM agent_memory
             WHERE tenant_id = #{tenantId} AND agent_id = #{agentId}
               AND memory_type = #{memoryType} AND memory_key = #{memoryKey}
               AND fact_status = 'ACTIVE' AND deleted_at IS NULL
             LIMIT 1
            """)
    AgentMemory findBySlot(@Param("tenantId") Long tenantId,
                           @Param("agentId") Long agentId,
                           @Param("memoryType") String memoryType,
                           @Param("memoryKey") String memoryKey);

    /**
     * 待确认列表，按创建时间正序（先问先答，避免用户总在回答最新那条）。
     *
     * <p><b>这里必须写 {@code !=} 而不是 {@code <>}</b>：本语句没有 {@code <script>} 包裹，
     * MyBatis 不会做 XML 实体解码，写成 {@code &lt;&gt;} 会原样进 SQL 并报
     * {@code column "lt" does not exist}。带 {@code <script>} 的语句才能用实体写法。
     */
    @Select("""
            SELECT * FROM agent_memory
             WHERE tenant_id = #{tenantId} AND agent_id = #{agentId}
               AND confirmation_status = 'PENDING_CONFIRM'
               AND fact_status != 'DELETED' AND deleted_at IS NULL
             ORDER BY created_at ASC, id ASC
             LIMIT #{limit}
            """)
    List<AgentMemory> listPending(@Param("tenantId") Long tenantId,
                                  @Param("agentId") Long agentId,
                                  @Param("limit") int limit);

    /**
     * 批量锁定/解锁。
     *
     * <p>{@code <foreach>} 要求集合非空——空列表会拼出 {@code IN ()}，那是 PG 语法错
     * 而不是「匹配 0 行」，调用方必须先短路。
     */
    @Update("""
            <script>
            UPDATE agent_memory
               SET is_locked = #{locked}, updated_at = now()
             WHERE tenant_id = #{tenantId} AND deleted_at IS NULL AND id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int updateLocked(@Param("tenantId") Long tenantId,
                     @Param("ids") List<Long> ids,
                     @Param("locked") boolean locked);

    /** 写向量（文本形态，由 PG 转 halfvec）。 */
    @Update("""
            UPDATE agent_memory
               SET embedding = CAST(#{embedding} AS halfvec), embedding_model = #{model}, updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId}
            """)
    int updateEmbedding(@Param("id") Long id,
                        @Param("tenantId") Long tenantId,
                        @Param("embedding") String embedding,
                        @Param("model") String model);

    /**
     * 清向量（删除/拒绝/被取代时）。
     *
     * <p>返回受影响行数，用于 {@code memory_deletion_task.deleted_vector_count}：
     * 该列注释（V3:295）明确「为 0 表示未清向量，验收时必须核对」，
     * 所以这里必须真清、真计数，不能填 0 蒙混。
     */
    @Update("""
            UPDATE agent_memory
               SET embedding = NULL, embedding_model = NULL, updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND embedding IS NOT NULL
            """)
    int clearEmbedding(@Param("id") Long id, @Param("tenantId") Long tenantId);

    /**
     * 语义检索候选：返回 {@code id + 余弦相似度}，按相似度降序。
     *
     * <p>{@code 1 - (embedding <=> ?)} 即余弦相似度（{@code <=>} 是 pgvector 的余弦距离）。
     *
     * <p>{@code embedding IS NOT NULL} 不能省：距离排序里 NULL 只是排最后，
     * 再被 LIMIT 截进来仍然会出现——不筛就会让「没有向量的记忆」带着 null 分数混进结果。
     *
     * <p>过滤口径与 FR-MEM-04 一致：只 {@code ACTIVE}、排除待确认/已拒绝、排除敏感。
     * <b>锁定不排除</b>：锁定只禁止自动改写，不影响它作为上下文被使用（C14）。
     */
    @Select("""
            <script>
            SELECT id, (1 - (embedding &lt;=&gt; CAST(#{embedding} AS halfvec))) AS score
              FROM agent_memory
             WHERE tenant_id = #{tenantId} AND agent_id = #{agentId}
               AND fact_status = 'ACTIVE'
               AND confirmation_status IN ('AUTO_SAVED', 'CONFIRMED')
               AND is_sensitive = FALSE
               AND embedding IS NOT NULL
               AND deleted_at IS NULL
            <if test="types != null and types.size() > 0">
               AND memory_type IN
               <foreach collection="types" item="t" open="(" separator="," close=")">#{t}</foreach>
            </if>
             ORDER BY embedding &lt;=&gt; CAST(#{embedding} AS halfvec)
             LIMIT #{limit}
            </script>
            """)
    List<MemoryScore> searchByVector(@Param("tenantId") Long tenantId,
                                     @Param("agentId") Long agentId,
                                     @Param("embedding") String embedding,
                                     @Param("types") List<String> types,
                                     @Param("limit") int limit);

    /** 按槽位软删（异步删除任务/自动反转时用）。 */
    @Update("""
            UPDATE agent_memory
               SET fact_status = 'DELETED', deleted_at = now(),
                   embedding = NULL, embedding_model = NULL, updated_at = now()
             WHERE tenant_id = #{tenantId} AND agent_id = #{agentId}
               AND memory_type = #{memoryType} AND memory_key = #{memoryKey}
               AND deleted_at IS NULL
            """)
    int softDeleteBySlot(@Param("tenantId") Long tenantId,
                         @Param("agentId") Long agentId,
                         @Param("memoryType") String memoryType,
                         @Param("memoryKey") String memoryKey);

    /**
     * 某 Agent 的有效记忆数。
     *
     * <p>口径必须与 {@code AgentGrowthProbeMapper.countMemories} 完全一致
     * （{@code fact_status='ACTIVE'}），否则「记忆页显示 3 条、成长档案显示 4 条」。
     */
    @Select("""
            SELECT COUNT(*) FROM agent_memory
             WHERE tenant_id = #{tenantId} AND agent_id = #{agentId}
               AND fact_status = 'ACTIVE' AND deleted_at IS NULL
            """)
    long countActive(@Param("tenantId") Long tenantId, @Param("agentId") Long agentId);

    /** 按 id 批量取（检索命中后回表、锁定后回读）。 */
    @Select("""
            <script>
            SELECT * FROM agent_memory
             WHERE tenant_id = #{tenantId} AND deleted_at IS NULL AND id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<AgentMemory> listByIds(@Param("tenantId") Long tenantId, @Param("ids") List<Long> ids);

    /**
     * 用户编辑（{@code PATCH /memories/{id}}）：内容/槽位/层次/敏感标记。
     *
     * <p>三个可选字段用「是否出现」而不是「是否为 null」来区分——{@code memoryKey}
     * 允许被清空（改成无槽位），所以另给 {@code memoryKeyProvided} 一个开关；
     * {@code layerType} / {@code isSensitive} 传 null 就是「不改」。
     *
     * <p>{@code version_no = version_no + 1} 与 {@code AND version_no = #{expectedVersion}}
     * 一起构成乐观锁：返回 0 行说明期间被别人改过（或压根不是这个版本），
     * 调用方据此抛 1006。
     */
    @Update("""
            <script>
            UPDATE agent_memory
            <set>
              memory_content = #{memoryContent},
              confidence = 1.000,
              confirmation_status = 'CONFIRMED',
              fact_status = 'ACTIVE',
              version_no = version_no + 1,
              updated_at = now(),
            <if test="memoryKeyProvided">
              memory_key = #{memoryKey},
            </if>
            <if test="layerType != null">
              layer_type = #{layerType},
            </if>
            <if test="isSensitive != null">
              is_sensitive = #{isSensitive},
            </if>
            </set>
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            <if test="expectedVersion != null">
               AND version_no = #{expectedVersion}
            </if>
            </script>
            """)
    int updateEditable(@Param("id") Long id,
                       @Param("tenantId") Long tenantId,
                       @Param("memoryContent") String memoryContent,
                       @Param("memoryKey") String memoryKey,
                       @Param("memoryKeyProvided") boolean memoryKeyProvided,
                       @Param("layerType") String layerType,
                       @Param("isSensitive") Boolean isSensitive,
                       @Param("expectedVersion") Integer expectedVersion);

    /**
     * 确认：{@code PENDING_CONFIRM → CONFIRMED}，事实状态回 {@code ACTIVE}，置信度置 1.000。
     *
     * <p>带 {@code content} 时表示「用户改完再确认」，同时升一个版本；
     * 不带则只改状态。两种情况都 {@code version_no + 1}，因为确认本身就是一次状态变更，
     * 版本号停着会让「编辑时按旧版本提交」通过乐观锁（那是错的：内容已经变了）。
     */
    @Update("""
            <script>
            UPDATE agent_memory
            <set>
              confirmation_status = 'CONFIRMED',
              fact_status = 'ACTIVE',
              confidence = 1.000,
              version_no = version_no + 1,
              updated_at = now(),
            <if test="content != null">
              memory_content = #{content},
            </if>
            <if test="clearSensitive">
              is_sensitive = FALSE,
            </if>
            </set>
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            </script>
            """)
    int updateConfirmed(@Param("id") Long id,
                        @Param("tenantId") Long tenantId,
                        @Param("content") String content,
                        @Param("clearSensitive") boolean clearSensitive);

    /**
     * 拒绝：{@code PENDING_CONFIRM → REJECTED} + {@code fact_status='DELETED'} + 删向量。
     *
     * <p><b>刻意不写 {@code deleted_at}</b>：写软删列会让这条记录彻底查不到，
     * 而契约要求拒绝接口返回当前状态、用户也要能在「已拒绝」里看到自己拒过什么。
     * 让它在列表里消失靠的是 {@code fact_status='DELETED'}（列表 SQL 已排除）。
     */
    @Update("""
            UPDATE agent_memory
               SET confirmation_status = 'REJECTED',
                   fact_status = 'DELETED',
                   embedding = NULL, embedding_model = NULL,
                   version_no = version_no + 1,
                   updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    int updateRejected(@Param("id") Long id, @Param("tenantId") Long tenantId);

    /**
     * 置为被取代（冲突裁决的败方）。
     *
     * <p>保留行（不是删掉）以满足 FR-MEM-05 的「可追溯」：用户日后想知道
     * 「为什么我记得它以前是另一种」时，败方就是证据。
     */
    @Update("""
            UPDATE agent_memory
               SET fact_status = 'SUPERSEDED',
                   embedding = NULL, embedding_model = NULL,
                   version_no = version_no + 1,
                   updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    int updateSuperseded(@Param("id") Long id, @Param("tenantId") Long tenantId);

    /** 裁决胜出方：内容/置信度落定并回到 ACTIVE（可能原本就是 PENDING_CONFIRM）。 */
    @Update("""
            <script>
            UPDATE agent_memory
            <set>
              fact_status = 'ACTIVE',
              confirmation_status = 'CONFIRMED',
              confidence = 1.000,
              version_no = version_no + 1,
              updated_at = now(),
            <if test="content != null">
              memory_content = #{content},
            </if>
            </set>
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            </script>
            """)
    int updateWinner(@Param("id") Long id, @Param("tenantId") Long tenantId, @Param("content") String content);

    /** 单条软删（异步删除任务用；同时清向量以对齐 {@code deleted_vector_count}）。 */
    @Update("""
            UPDATE agent_memory
               SET fact_status = 'DELETED', deleted_at = now(),
                   embedding = NULL, embedding_model = NULL,
                   version_no = version_no + 1,
                   updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    int softDeleteById(@Param("id") Long id, @Param("tenantId") Long tenantId);

    /**
     * 按消息 seq 区间找「由这段对话提取出来的」记忆。
     *
     * <p>为什么要连 {@code message} 表：{@code memory_source.source_message_id} 存的是
     * 消息主键，而契约传进来的是 {@code seq}（会话内序号）。两者之间只有 {@code message}
     * 能翻译，跳过这一步就等于拿主键当序号比，区间永远命中不了。
     *
     * <p><b>{@code seq} 是会话内的，不是 Agent 全局的</b>。契约的
     * {@code DeletionTaskCreateRequest} 没有 {@code conversationId} 字段，因此这里按
     * 「该 Agent 名下任一消息的 seq 落在区间内」解释——一条消息删掉之后，由它贡献的
     * 记忆全部作废，正是用户说「把那段聊天里的记忆删掉」时想要的效果。
     *
     * <p>判据取 {@code memory_source} 而不是 {@code agent_memory.source_message_id}：
     * 一条记忆可能被多轮对话强化，来源表一条消息一行，只有它完整记录了「谁贡献了这条记忆」。
     */
    @Select("""
            SELECT DISTINCT m.* FROM agent_memory m
              JOIN memory_source s ON s.memory_id = m.id AND s.tenant_id = m.tenant_id
              JOIN message msg ON msg.id = s.source_message_id AND msg.tenant_id = s.tenant_id
             WHERE m.tenant_id = #{tenantId} AND m.agent_id = #{agentId}
               AND m.deleted_at IS NULL
               AND msg.agent_id = #{agentId}
               AND msg.seq BETWEEN #{fromSeq} AND #{toSeq}
             ORDER BY m.id
            """)
    List<AgentMemory> listByMessageRange(@Param("tenantId") Long tenantId,
                                         @Param("agentId") Long agentId,
                                         @Param("fromSeq") Long fromSeq,
                                         @Param("toSeq") Long toSeq);

    /**
     * 区间内命中的消息数（{@code memory_deletion_task.deleted_message_count}）。
     *
     * <p>只数「Message 本身没被删」的那些：用户可能已经单独删过某条，
     * 这类不该再算进「本次删了多少条消息」。
     */
    @Select("""
            SELECT COUNT(*) FROM message
             WHERE tenant_id = #{tenantId} AND agent_id = #{agentId}
               AND seq BETWEEN #{fromSeq} AND #{toSeq}
               AND deleted_at IS NULL
            """)
    long countMessagesInRange(@Param("tenantId") Long tenantId,
                              @Param("agentId") Long agentId,
                              @Param("fromSeq") Long fromSeq,
                              @Param("toSeq") Long toSeq);

    /** 增量强化：被再次提到时置信度与计数一起涨（不新增行）。 */
    @Update("""
            UPDATE agent_memory
               SET reinforce_count = reinforce_count + 1, last_reinforced_at = now(),
                   confidence = LEAST(1.000, confidence + 0.050), updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    int reinforce(@Param("id") Long id, @Param("tenantId") Long tenantId);
}
