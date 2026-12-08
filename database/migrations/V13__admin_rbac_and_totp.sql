-- =============================================================================
-- V13：后台管理员账号（username）与 TOTP 二次验证（第 9 批）
-- -----------------------------------------------------------------------------
-- 背景：第 9 批交付 51 个 /api/v1/admin/** 端点，后台从此要独立登录。V1 交付的
--       app_user 只有 email/phone 两条登录凭据（ck_app_user_login 要求二者至少一个
--       非空），而契约的 AdminLoginRequest 与 AdminAccountDto 用的都是 username。
--       三个缺口，一次补齐：
--       ① app_user 没有 username 列 —— 管理员账号无法表达；
--       ② app_user 没有 totp_secret / totp_enabled —— 契约 AdminMeDto.totpEnabled
--          与 AdminLoginRequest.totpCode 无处落地；
--       ③ 没有 username 的唯一性保护 —— 两个人抢同一个后台账号时第二个人能建成功，
--          然后登录谁都可能进别人的账号。这是权限事故，不是数据瑕疵。
--
-- 为什么加在 app_user 而不是新建 admin_account 表：
--       管理员与端用户共享的字段太多（password_hash、failed_login_count、
--       locked_until、last_login_at、status、deleted_at，以及全部会话/审计表的
--       actor 外键），拆表会让「登录」这条最关键的路径出现两套并行实现，
--       且 user_session / audit_log 的 actor_id 要能跨两类主体。
--       V1 已经用 user_type 区分（END_USER / ADMIN）+ ck_app_user_tenant
--       强制 ADMIN 的 tenant_id 为 NULL，本就是「同表两类主体」的设计。
--
-- 为什么 username 可空：端用户至今没有用户名（注册走 email），把它设成 NOT NULL
--       会让所有端用户路径（注册、验证、注销）都要编一个假用户名。可空 + 部分
--       唯一索引精确表达了真实约束：「谁有用户名，谁的用户名就唯一」。
--
-- 为什么不给 totp_enabled 加在 totp_secret 上推导：契约有独立的 totpEnabled 开关，
--       且「已绑定但暂时停用」是真实场景（换手机时）。两个字段各自表达。
--
-- 为什么超管种子不放这份迁移：
--       迁移是版本库里的明文文件，会进 git 历史、进 CI 日志、进备份。
--       超管密码与 TOTP 密钥一旦写进迁移就永远洗不掉（改密码也改不掉历史提交）。
--       所以首次启动由 AdminBootstrapRunner 按环境变量创建超管 —— 环境变量
--       可以每个环境不同、可以轮换、不进版本库。本迁移只建 schema，不造任何账号。
--
-- 迁移只增不改：V1~V12 保持原样（已交付的迁移改注释都会触发 Flyway checksum 失败）。
-- =============================================================================

ALTER TABLE app_user
    ADD COLUMN IF NOT EXISTS username VARCHAR(64);

ALTER TABLE app_user
    ADD COLUMN IF NOT EXISTS totp_secret VARCHAR(64);

ALTER TABLE app_user
    ADD COLUMN IF NOT EXISTS totp_enabled BOOLEAN NOT NULL DEFAULT FALSE;

COMMENT ON COLUMN app_user.username IS
    '后台登录账号；端用户可为 NULL（注册走 email）。与 email 无关，仅管理员使用';
COMMENT ON COLUMN app_user.totp_secret IS
    'TOTP 共享密钥（Base32）；启用二次验证后由服务端生成。属机密，任何接口都不得返回';
COMMENT ON COLUMN app_user.totp_enabled IS
    '是否已启用 TOTP 二次验证；登录时 totpEnabled 为真则必须校验 totpCode';

-- 唯一性：有用户名的行之间不允许重名。
-- 用部分唯一索引而不是列约束，两个理由：
--   ① username 可为 NULL，端用户行全为 NULL，全表唯一约束会白占一份索引空间；
--   ② 软删的账号保留 username 以便追溯历史审计（「这个动作是谁做的」），
--      而 deleted_at 非空的行不应再挡住新账号注册同名。
CREATE UNIQUE INDEX IF NOT EXISTS ux_app_user_username
    ON app_user (username)
    WHERE username IS NOT NULL AND deleted_at IS NULL;

-- 管理员登录按 username 查人。上面的部分唯一索引已经能承担等值查找，
-- 但它的谓词比登录查询多一个 deleted_at IS NULL —— 登录 SQL 同样带这个条件，
-- 所以索引可被直接使用，无需再建一条普通索引。

-- 自检：列与索引都必须存在，否则 AdminBootstrapRunner 与后台登录都会在运行期才炸。
DO $$
DECLARE
    v_col_user   INT;
    v_col_secret INT;
    v_col_totp   INT;
    v_index      INT;
BEGIN
    SELECT count(*) INTO v_col_user
      FROM information_schema.columns
     WHERE table_name = 'app_user'
       AND column_name = 'username';

    SELECT count(*) INTO v_col_secret
      FROM information_schema.columns
     WHERE table_name = 'app_user'
       AND column_name = 'totp_secret';

    SELECT count(*) INTO v_col_totp
      FROM information_schema.columns
     WHERE table_name = 'app_user'
       AND column_name = 'totp_enabled';

    SELECT count(*) INTO v_index
      FROM pg_indexes
     WHERE tablename = 'app_user'
       AND indexname = 'ux_app_user_username';

    IF v_col_user = 0 THEN
        RAISE EXCEPTION 'V13 自检失败：app_user.username 未创建';
    END IF;
    IF v_col_secret = 0 THEN
        RAISE EXCEPTION 'V13 自检失败：app_user.totp_secret 未创建';
    END IF;
    IF v_col_totp = 0 THEN
        RAISE EXCEPTION 'V13 自检失败：app_user.totp_enabled 未创建';
    END IF;
    IF v_index = 0 THEN
        RAISE EXCEPTION 'V13 自检失败：ux_app_user_username 未创建';
    END IF;
    RAISE NOTICE 'V13 OK: app_user.username / totp_secret / totp_enabled 与唯一索引已就绪';
END $$;
