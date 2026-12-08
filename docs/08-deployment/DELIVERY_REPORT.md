# 阶段 8 交付验收报告（DELIVERY REPORT）

> 阶段：8「部署上线 + 交付验收」。
> 日期：2026-12-08。
> 结论：**生产编排已落地并实测跑通**（六容器健康 + 经 nginx 真实业务往返 14/14）；**备份恢复演练通过**（18/18）。阶段 8 出口条件「生产构建 + 备份恢复演练」在本环境已具备证据；详见 §5 诚实限制。

---

## 1. 交付清单

| 分类 | 交付物 | 状态 |
| --- | --- | --- |
| 生产编排 | `docker/docker-compose.prod.yml`（六服务、仅 nginx 发布端口、资源/日志/重启策略） | ✅ |
| 环境模板 | `docker/.env.prod.example`（全占位，注释放置） | ✅ |
| 反向代理 | `docker/nginx/conf.d/diewei.conf`（80→443 + TLS + HSTS + SSE 关缓冲 + 静态） | ✅ |
| TLS | `database/scripts/deploy/gen-selfsigned.sh`（自签，落 `docker/certs/`，不入库） | ✅ |
| 静态托管 | `docker/www/admin/`、`docker/www/app/`（占位 index，替换为 dist 产物） | ✅ |
| 部署/验证 | `deploy.sh`、`verify_prod.sh` | ✅ |
| 备份/恢复 | `backup.sh`（cron）、`restore.sh`、`backup_restore_drill.sh`（演练） | ✅ |
| 文档 | `DEPLOYMENT_GUIDE.md` / `OPERATIONS.md` / `BACKUP_RESTORE.md` / 本报告 | ✅ |

---

## 2. 生产编排验证（实测）

启动：`PROD_HTTP_PORT=8088 PROD_HTTPS_PORT=8443 docker compose -f docker/docker-compose.prod.yml up -d`

- 六容器 **全部 healthy**：`diewei-prod-postgres / redis / minio / api / worker / nginx`。
- `api /actuator/health` → `{"status":"UP"}`。
- **Flyway 首次启动成功应用 13 条迁移到 prod 库**（`Successfully applied 13 migrations, now at version v13`；`app_user` 存在；public 表 127 张）。
- `verify_prod.sh`（经 nginx 真实往返）：**PASS=14 FAIL=0 · `PROD_STACK_VERIFIED`**：
  - 容器健康 6/6；api health UP；
  - 经 nginx 注册 code=0 → 登录 code=0 → `GET /me` code=0 且邮箱一致；
  - `/`（admin）与 `/app/` 静态 200；
  - `http:8088` 返回 301/308（跳转 https）。

---

## 3. 备份恢复演练（实测）

`bash database/scripts/backup_restore_drill.sh` → **PASS=18 FAIL=0 · `BACKUP_RESTORE_DRILL_PASSED`**：
- `pg_dump -Fc` 全库 1,129,142 bytes；临时库 `pg_restore` 无致命错误；
- 12 张核心表逐表行数恢复后与源库**完全一致**（tenant 229 / app_user 230 / agent 191 / agent_memory 184 / conversation 178 / message 711 / knowledge_document 68 / media_asset 81 / model_usage 297 / quota_account 229 / quota_transaction 1013 / async_job 375）；
- 对象桶镜像后 62/62 一致；临时库/桶清理完成。

详见 [`BACKUP_RESTORE.md`](BACKUP_RESTORE.md)。

---

## 4. 决策 D-159：生产编排落地与三个必踩坑

**D-159（2026-12-08，阶段 8 生产编排）**：新增 `docker/docker-compose.prod.yml` + nginx 反代 + 自签证书 + 部署/备份/恢复脚本 + `docs/08-deployment/` 四文档。复用既有 `Dockerfile` 多阶段构建，不做架构改动。三条硬性约束（均实测踩过，写入部署文档）：

1. **镜像必须用当前 Dockerfile 重建**——旧 `diewei-server:latest` 的 `/app/app.jar` 不含 `db/migration`，Flyway `No migrations found` → API 缺表 500。迁移在 `diewei-boot` 构建期由 maven-resources-plugin 拷入 `db/migration`。
2. **必须移除镜像自带 `default.conf`**——它以 80 端口默认 server 抢占，使本项目 `return 301` 不生效；compose 用 `command` 启动前 `rm -f /etc/nginx/conf.d/default.conf`。
3. **nginx conf 必须单文件挂载，不能目录挂载**——在 WSL + Docker Desktop 下把宿主目录 bind mount 到 `/etc/nginx/conf.d` 会得到**空目录**，nginx 零 server、端口全拒。

> 决策编号说明：D-154~D-158 已由并行会话（第 10 批后台前端）占用，故本条为 **D-159**。

---

## 5. 诚实限制与遗留（不粉饰）

| 项 | 现状 |
| --- | --- |
| 高可用 | **单机部署**，无多副本/无故障转移 |
| 备份 RPO | 每日全量，**无 WAL 归档**（RPO≈24h）；无异地备份 → 见 BACKUP_RESTORE.md §5 |
| 监控告警 | **未接实时监控/告警**，仅 `/actuator/health` + 主动巡检 |
| embedding 上游 | 缺失（R-EXT-09），记忆/知识向量检索只能 `1509` |
| ASR/TTS | 无供应商（K3），`1806/1807` |
| 支付 | 未接，付费档 `1706` |
| iOS | 需 macOS 打包，未在 Linux 验证 |
| 静态前端 | `docker/www` 目前为占位页，需在 CI 构建 admin/app dist 后放入 |

**上线前必做**：① 把 `.env.prod` 全部 `CHANGE_ME` 替换为真实强密钥；② 放入真实前端构建产物；③ 换真实受信证书（自签仅联调）；④ 接入 uptime 探针与告警；⑤ `verify_prod.sh` 必须 `PROD_STACK_VERIFIED`。

---

## 6. 复现命令

```bash
# 生产编排起栈 + 验证
cd docker && cp .env.prod.example .env.prod   # 填真实值
bash ../database/scripts/deploy/gen-selfsigned.sh
bash ../database/scripts/deploy/deploy.sh
PROD_HTTPS_PORT=8443 PROD_HTTP_PORT=8088 bash ../database/scripts/deploy/verify_prod.sh

# 备份恢复演练
bash database/scripts/backup_restore_drill.sh
```
