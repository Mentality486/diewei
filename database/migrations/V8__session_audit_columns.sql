-- =============================================================================
-- V8 —— 会话审计信息（阶段 6 第 2 批）
-- =============================================================================
-- 背景：第 1 批的 /auth/sessions 返回的 ipAddress 恒为 null，因为 user_session
-- 表里根本没有这一列。契约（api_schemas.py:319 SessionDto.ipAddress）声明了该字段，
-- 「登录记录里看不到 IP」正是账号被盗后最需要的那条线索。
--
-- 为什么放 user_session 而不是 user_device：
--   一个设备可以被多条会话使用（每台设备上多次登录、轮换后同一设备继续存在），
--   device 上的 IP 会互相覆盖；而「这次登录是从哪来的」本质上是会话的属性。
--
-- 为什么要 user_agent：
--   手机与网页的 UA 差异能直接回答「这条会话是不是我自己开的」——
--   会话列表里只有设备名时，用户看到两条同名「Chrome」无从判断。
--   与 ip_address 同理，注销脱敏时一起清空（D-041）。
-- =============================================================================

ALTER TABLE user_session ADD COLUMN ip_address INET;
ALTER TABLE user_session ADD COLUMN user_agent VARCHAR(512);

COMMENT ON COLUMN user_session.ip_address IS '签发该会话时的客户端 IP；注销脱敏时清空（D-041）';
COMMENT ON COLUMN user_session.user_agent IS '签发该会话时的 User-Agent（截断至 512）；注销脱敏时清空（D-041）';

-- 会话列表按最近活动倒序展示，而 user_session 没有 last_active_at 列。
-- 不新增该列（刷新时会话已被 ROTATED 轮换成新行，新行的 issued_at 本身就是"最近活动"），
-- 但列表查询当前是 ORDER BY issued_at DESC 走全表扫描 + 排序，
-- 补一个覆盖索引让它走索引扫描。
CREATE INDEX ix_user_session_user_issued
    ON user_session (tenant_id, user_id, issued_at DESC)
    WHERE revoked_at IS NULL AND deleted_at IS NULL;
