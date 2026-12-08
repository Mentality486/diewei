# 阶段 6 支付通道补批 验收报告（微信 / 支付宝）

- 日期：2026-12-08
- 需求来源：用户 m25334「支付通道接微信、支付宝 完善然后 打开 web 端我看一下」
- 结论：**通过（mock 端到端）。生产商户参数未提供，真实渠道未验证——不得宣称「支付已上线」。**

## 1. 目标与边界

| 项 | 内容 |
| --- | --- |
| 目标 | 把支付从「未接支付，诚实返回 1706」推进到「下单 → 渠道回调 → 订阅激活」真实闭环 |
| 接入渠道 | 微信支付 APIv3（Native 扫码）、支付宝当面付（`alipay.trade.precreate` 预下单） |
| 不做（明确） | 退款/对账端点、后台手工改单、App 端下单页（属 App 会话）、周期额度即时发放 |
| 环境约束 | 本机无商户号与证书、无外网、无真实渠道路由 → 用自带 `payment_mock.py` 做端到端验证 |

## 2. 规模

- 新增 Java **17 文件**：common 2（`PaymentGateway`、`PaymentGatewayException`）+ `HttpTransport`；domain 3（`PaymentOrder`、`PaymentOrderAdminRow`、`PaymentOrderMapper`）+ `SubscriptionMapper.expire`；security 5（`PaymentProperties`、`PaymentCrypto`、`WechatPayGateway`、`AlipayGateway`、`PaymentConfiguration`）+ `JdkHttpTransport`（gateway）；application 2（`PaymentOrderService`、`PaymentViews`）；api 4（`PaymentController`、`PaymentNotifyController`、`PaymentCreateRequest`、dto）；admin 1（`AdminPaymentController`）。
- 迁移 **1 份**（V14，13 → 14）；错误码 **+2**（1709/1710）；契约接口 **168**、schema **230**、错误码 **115**。
- 测试 **1 个类 3 用例**；脚本 **2 个**（mock + e2e）；前端 **3 文件**（api/页面/路由）。

## 3. 架构决策

见 `docs/DECISION_LOG.md` D-160~D-163：端口+适配器分层、回调公开但强制验签、后台只读复用 `subscription:read`、`HttpTransport` 端口收敛出站 HTTP（AR-08）。

## 4. 数据模型（`payment_order`）

`id / tenant_id / user_id / order_no / channel(WECHAT|ALIPAY) / status(CREATED|PAID|CLOSED|FAILED) / plan_id / plan_code / billing_cycle(MONTHLY|YEARLY) / amount_cents / currency / subject / pay_payload / channel_response / external_trade_no / idempotency_key / raw_notify(jsonb) / fail_reason / notified_at / expires_at / paid_at / created_at / updated_at`

约束：`ux_payment_order_no(order_no)`、`ux_payment_order_idem(tenant_id,user_id,idempotency_key)`（幂等下单）、`ix_payment_order_user`、`ix_payment_order_status`、四个 CHECK。

## 5. 验证记录

| 验证项 | 命令 | 结果 |
| --- | --- | --- |
| 单元测试 | `mvn -o -B test` | BUILD SUCCESS（`ArchitectureTest` 8/8、`PaymentCryptoTest` 3/3） |
| 打包 | `mvn -o -B -DskipTests clean package` | jar 96495229 字节 |
| 端到端 | `bash database/scripts/gate_payment_e2e.sh` | **PASS=29 FAIL=0 `PAYMENT_E2E_PASSED`** |
| 前端构建 | `pnpm build` | 0 TS 错误 |
| 三端演示 | 8080 / 8081 / 5173 | 全 200；`GET /admin/payments/orders`（经 5173 代理）返回 200 code=0 |

e2e 覆盖：微信/支付宝各「下单（3900 分）→ mock 构造真签名回调 → 我方 200 → 订单 PAID → 订阅 PRO/ACTIVE/MONTHLY → 落库渠道正确」；后台列表 200；非法渠道 `503 + 1709`。

## 6. 本批实测缺陷（全部已修）

1. `sanitizeJson` 误用 `JsonSupport.readTree`（非法 JSON 返回 null 不抛）→ 支付宝 form 原文进 `jsonb` 报 `invalid input syntax for type json`。
2. 微信 APIv3 密钥口径：代码需 32 字节 UTF-8，mock 生成 64 位 hex → 解密失败。
3. AR-08：渠道适配器直连 `HttpClient`（6 处）→ 抽 `HttpTransport` 端口。

## 7. 十条禁令自检

| 禁令 | 结论 |
| --- | --- |
| 1 不建空壳 | 全部为真实实现，无占位 |
| 2 不用假数据 | mock 仅在 `database/scripts/payment_mock.py` 与 e2e，**不在生产代码/单测中伪装真实渠道** |
| 3 不用 Mock 冒充真实调用 | 生产走真实渠道 SDK 协议；mock 是本地验证工具 |
| 4 不构建就声称完成 | jar 与 `pnpm build` 均通过 |
| 5 不测试就声称通过 | `mvn test` + e2e 29/0 |
| 6 不硬编码密钥 | 全部 `diewei.payment.*` 环境变量/文件路径 |
| 7 不跳过权限 | 用户端点走 token，后台走 `@RequirePermission`，回调强制验签 |
| 8 不吞异常 | 渠道异常 → 独立事务记 FAILED 单 + 审计 + 抛 1709 |
| 9 不改产品边界 | 退款/后台改单不做，登记 TODO |
| 10 不编造第三方能力 | 真实商户参数缺失，明确标注「仅 mock 验证」 |

## 8. 出口条件与缺口

- 出口：下单/回调/激活闭环 e2e 全绿；构建通过；三端演示可访问；契约与治理文档同步。
- 缺口：
  - **R-OPS-03（新增，P1）** 回调公开端点被伪造 → 已用强制验签 + 三重核对缓解，真实证书到位前仅 mock 验证。
  - 真实商户参数（微信/支付宝）需用户提供。
  - 周期额度发放、App 下单页、退款对账 → TODO。

## 附录：命令速查

```bash
# 单元测试与打包
cd diewei-server && mvn -o -B test && mvn -o -B -DskipTests clean package
# 端到端（自动起 mock + 后端 18103 + 回调）
bash database/scripts/gate_payment_e2e.sh
# 前端构建
cd diewei-admin-web && pnpm build
```
