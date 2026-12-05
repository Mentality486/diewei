-- =============================================================================
-- V11：知识库文档补记对象键（第 7 批）
-- -----------------------------------------------------------------------------
-- 背景：知识库的「三段式上传」是 presign → 客户端直传对象存储 → complete。
--       presign 时后端生成对象键并把预签名 URL 给客户端，complete 时后端必须
--       再拿同一个键去 HEAD 核对（V7 的 1507/1504 判定、以及解析任务读取内容
--       都依赖它）。可是 V3 交付的 knowledge_document 里没有存对象键的列：
--       它假设「知识库文档一定有对应的 media_asset 行」，用 media_id 关联去找
--       bucket/object_key。而实际有两类文档没有 media_asset——
--       ① 契约允许只传知识库不建媒体（PresignRequest 里根本没有 mediaId）；
--       ② media_asset 有过期时间（expires_at 默认 +30 天），而知识库文档不该
--          因为媒体过期就变成「键指向一个已被清理的对象」。
--
-- 决策（D-106）：给 knowledge_document 加 object_key 列，知识库自己记对象键，
--       不依赖 media_asset。media_id 列保留（历史数据与「从媒体导入知识库」
--       的将来用法），但不再作为定位对象的唯一途径。
--
-- 为什么不从 id 推导键：键的规则里有 UUID（D-101：不含原文文件名，避免
--       人名/项目名经预签名 URL 与访问日志外泄），UUID 不可由 id 重算。
--
-- 为什么键必须唯一：同一个对象被两个文档行指向时，删掉其中一个会把另一个
--       的内容一起删掉（delete 走的是 key，不是行）。这个约束比「省几字节」重要。
--
-- 迁移只增不改：V3 保持原样。
-- =============================================================================

ALTER TABLE knowledge_document
    ADD COLUMN IF NOT EXISTS object_key VARCHAR(512);

COMMENT ON COLUMN knowledge_document.object_key IS
    '对象存储键（规则 {tenantId}/{yyyy}/{MM}/{uuid}.{ext}，D-101/D-106）；presign 时生成，complete 与解析时据此定位对象';

-- 唯一性：非空且未删的文档之间不允许共用同一个键。
-- 用部分唯一索引而不是列约束——软删的文档保留 object_key 以便追溯，
-- 且历史数据在老行上该列为 NULL，全表唯一约束会把多个 NULL 也当成重复（PG 不会，
-- 但部分索引能让意图更明确，也少一个不必要的索引负担）。
CREATE UNIQUE INDEX IF NOT EXISTS ux_knowledge_doc_object_key
    ON knowledge_document (object_key)
    WHERE object_key IS NOT NULL AND deleted_at IS NULL;

-- 自检：列与索引都必须存在，否则 complete 环节会退化成「找不到对象」。
DO $$
DECLARE
    v_col   INT;
    v_index INT;
BEGIN
    SELECT count(*) INTO v_col
      FROM information_schema.columns
     WHERE table_name = 'knowledge_document'
       AND column_name = 'object_key';

    SELECT count(*) INTO v_index
      FROM pg_indexes
     WHERE tablename = 'knowledge_document'
       AND indexname = 'ux_knowledge_doc_object_key';

    IF v_col = 0 THEN
        RAISE EXCEPTION 'V11 自检失败：knowledge_document.object_key 未创建';
    END IF;
    IF v_index = 0 THEN
        RAISE EXCEPTION 'V11 自检失败：ux_knowledge_doc_object_key 未创建';
    END IF;
    RAISE NOTICE 'V11 OK: knowledge_document.object_key 与唯一索引已就绪';
END $$;
