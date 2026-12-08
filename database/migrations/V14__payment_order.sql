-- V14__payment_order.sql
-- 支付订单（微信支付 / 支付宝）。
--
-- 设计要点：
-- 1) 一张订单表同时承载两个渠道，`channel` 区分；渠道专属的原始报文放
--    `channel_response`（下单响应）与 `raw_notify`（回调原文），排障用，不参与业务判断。
-- 2) `order_no` 是平台内唯一单号（也叫 out_trade_no），由后端生成，不用自增 id 对外。
-- 3) `(tenant_id, user_id, idempotency_key)` 唯一：同一个幂等键只能落一笔订单，
--    防止用户重复点击 / 网络重试产生重复扣款。
-- 4) 状态机：CREATED → PAID（回调验签通过且金额一致）/ CLOSED（超时或主动关闭）/ FAILED（下单失败）。
--    只允许从 CREATED 迁移，必须由 `UPDATE ... WHERE status='CREATED'` 带条件更新，
--    重复回调第二笔时影响 0 行，据此做幂等。
-- 5) 不建 updated_at 触发器：应用层显式写 `updated_at = now()`，避免依赖 V5 的触发器工厂。

CREATE TABLE IF NOT EXISTS payment_order (
    id               BIGSERIAL       PRIMARY KEY,
    tenant_id        BIGINT          NOT NULL,
    user_id          BIGINT          NOT NULL,
    order_no         VARCHAR(48)     NOT NULL,
    channel          VARCHAR(16)     NOT NULL,
    status           VARCHAR(16)     NOT NULL DEFAULT 'CREATED',
    plan_id          BIGINT          NOT NULL,
    plan_code        VARCHAR(32)     NOT NULL,
    billing_cycle    VARCHAR(16)     NOT NULL,
    amount_cents     BIGINT          NOT NULL,
    currency         CHAR(3)         NOT NULL DEFAULT 'CNY',
    subject          VARCHAR(128)    NOT NULL,
    pay_payload      TEXT,
    channel_response TEXT,
    external_trade_no VARCHAR(64),
    idempotency_key  VARCHAR(64)     NOT NULL,
    raw_notify       JSONB,
    fail_reason      VARCHAR(200),
    notified_at      TIMESTAMPTZ,
    expires_at       TIMESTAMPTZ     NOT NULL,
    paid_at          TIMESTAMPTZ,
    created_at       TIMESTAMPTZ     NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ     NOT NULL DEFAULT now(),
    CONSTRAINT ck_payment_channel CHECK (channel IN ('WECHAT', 'ALIPAY')),
    CONSTRAINT ck_payment_status  CHECK (status IN ('CREATED', 'PAID', 'CLOSED', 'FAILED')),
    CONSTRAINT ck_payment_cycle   CHECK (billing_cycle IN ('MONTHLY', 'YEARLY')),
    CONSTRAINT ck_payment_amount  CHECK (amount_cents > 0)
);

CREATE UNIQUE INDEX IF NOT EXISTS ux_payment_order_no   ON payment_order (order_no);
CREATE UNIQUE INDEX IF NOT EXISTS ux_payment_order_idem ON payment_order (tenant_id, user_id, idempotency_key);
CREATE INDEX IF NOT EXISTS ix_payment_order_user   ON payment_order (tenant_id, user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS ix_payment_order_status ON payment_order (status, created_at DESC);
CREATE INDEX IF NOT EXISTS ix_payment_order_ext    ON payment_order (channel, external_trade_no);

COMMENT ON TABLE payment_order IS '支付订单：微信支付 / 支付宝。状态机 CREATED→PAID/CLOSED/FAILED，仅允许自 CREATED 迁移。';
COMMENT ON COLUMN payment_order.order_no IS '平台内唯一单号，对上游即 out_trade_no。';
COMMENT ON COLUMN payment_order.pay_payload IS '给客户端的支付凭据：微信 code_url / 支付宝 qr_code。';
COMMENT ON COLUMN payment_order.raw_notify IS '回调原文（JSONB），排障用。';
COMMENT ON COLUMN payment_order.idempotency_key IS '客户端幂等键，(tenant_id,user_id,idempotency_key) 唯一。';

-- 自检：表与关键索引必须存在。
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM information_schema.tables
                    WHERE table_schema = 'public' AND table_name = 'payment_order') THEN
        RAISE EXCEPTION 'payment_order 未创建';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_indexes
                    WHERE schemaname = 'public' AND indexname = 'ux_payment_order_idem') THEN
        RAISE EXCEPTION 'ux_payment_order_idem 未创建';
    END IF;
END $$;
