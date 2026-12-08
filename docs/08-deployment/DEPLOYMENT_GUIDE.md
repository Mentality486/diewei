# 部署指南（DEPLOYMENT GUIDE）

> 适用阶段：阶段 8「部署上线 + 交付验收」。
> 真相源：`docker/docker-compose.prod.yml` + `docker/nginx/conf.d/diewei.conf` + `docker/.env.prod.example`。
> 本文档仅描述**当前仓库实际存在、且已实测跑通**的路径；未验证的能力会明确标注。

---

## 1. 前置条件

| 项 | 要求 |
| --- | --- |
| 操作系统 | Ubuntu 24.04 LTS（或其他可跑 Docker 的 Linux） |
| Docker | 24.x+，含 `docker compose` v2 插件 |
| 资源 | 最小 4C8G；本仓库按 api 3g / worker 1536m / pg 3g / redis 768m / minio 768m / nginx 128m 内存上限编排 |
| 域名 & 证书 | 生产需真实域名 + 受信 TLS 证书；联调可用自签（`gen-selfsigned.sh`） |
| 上游模型网关 | 一个 OpenAI 兼容网关（dev 用本机 `127.0.0.1:3425`）；embedding / ASR / TTS 供应商当前**缺失**，相关功能按错误码诚实失败（见 §8） |

---

## 2. 文件清单

| 文件 | 作用 |
| --- | --- |
| `docker/docker-compose.prod.yml` | 生产编排：postgres / redis / minio / api / worker / nginx 六服务；**仅 nginx 发布宿主端口**，其余仅内部网络可达 |
| `docker/.env.prod.example` | 生产环境变量模板（全部 `CHANGE_ME`，含数据库/Redis/MinIO/JWT/AES/邮件/超管自举/端口） |
| `docker/nginx/conf.d/diewei.conf` | 反向代理：80→443 跳转、TLS、HSTS、SSE 关缓冲、`/api/v1/` 反代 api:8080、`/admin/` `/app/` 静态 |
| `docker/certs/` | TLS 证书（`fullchain.pem` + `privkey.pem`）——**含私钥，已被 `.gitignore` 忽略，绝不入库** |
| `docker/www/admin/`、`docker/www/app/` | 管理后台 / App 的静态产物目录（当前为占位 `index.html`） |
| `database/scripts/deploy/*.sh` | `gen-selfsigned.sh` / `deploy.sh` / `verify_prod.sh` / `backup.sh` / `restore.sh` |

---

## 3. 首次部署步骤

```bash
# 1) 准备环境变量（务必逐项改为真实值，禁止沿用 CHANGE_ME）
cd docker
cp .env.prod.example .env.prod
#   编辑 .env.prod：DB_PASSWORD / REDIS_PASSWORD / MINIO 账密 / JWT_SECRET / AES_MASTER_KEY /
#   ADMIN_BOOTSTRAP_* / MAIL_* / PROD_HTTP_PORT / PROD_HTTPS_PORT

# 2) 准备 TLS 证书（联调用自签；生产替换为真实证书）
bash ../database/scripts/deploy/gen-selfsigned.sh   # 生成到 docker/certs/

# 3) 准备静态产物（把前端 dist 放进去，否则是占位页）
#   cp -r ../diewei-admin-web/dist/* www/admin/
#   cp -r ../diewei-app/build/web/*  www/app/

# 4) 构建镜像 + 起栈 + 健康检查（deploy.sh 内部 build → up → 等 health）
bash ../database/scripts/deploy/deploy.sh

# 5) 生产验证（容器健康 / TLS 真实往返 / 静态站 / HTTP 跳转）
PROD_HTTPS_PORT=443 PROD_HTTP_PORT=80 bash ../database/scripts/deploy/verify_prod.sh
```

> **本机联调端口**：本仓实测用 `PROD_HTTP_PORT=8088 PROD_HTTPS_PORT=8443`（80/443 在被 Windows 侧占用或不可直连时）。生产用默认 80/443 即可。

---

## 4. 首次启动的关键事实（实测）

1. **镜像必须是用当前 Dockerfile 重新构建的**。`diewei-server:latest` 若为旧镜像，`/app/app.jar` 内可能**不含 `db/migration`**，Flyway 会报 `No migrations found`，API 因缺表 500。用 `docker compose -f docker-compose.prod.yml build api` 重新构建后，构建阶段会把 `database/migrations/V*__*.sql` 打进 jar。
2. **nginx 必须移除镜像自带的 `default.conf`**。基础镜像在 `/etc/nginx/conf.d/default.conf` 自带一个 80 端口默认 server，会抢占请求（返回 200/404 而非我们的 301 跳转）。本项目在 compose 中通过
   `command: ["sh","-c","rm -f /etc/nginx/conf.d/default.conf && exec nginx -g 'daemon off;'"]` 在启动前删除它。
3. **不要对 `/etc/nginx/conf.d` 做「目录挂载」**。在此环境（Windows + WSL + Docker Desktop）把宿主目录 bind mount 到 `/etc/nginx/conf.d` 会得到**空目录**，导致 nginx 零 server、端口全拒。**必须用单文件挂载** `./nginx/conf.d/diewei.conf:/etc/nginx/conf.d/diewei.conf:ro`。
4. **Flyway 首次启动自动迁移**：prod 库由 api 容器启动时 Flyway 应用 `db/migration` 全部脚本（当前到 `V13`，`127` 张 public 表）。`worker` 服务设 `DIEWEI_FLYWAY_ENABLED=false` 避免并发迁移。

---

## 5. 服务与端口

| 服务 | 端口（容器内） | 宿主发布 | 说明 |
| --- | --- | --- | --- |
| nginx | 80 / 443 | **是**（`PROD_HTTP_PORT`/`PROD_HTTPS_PORT`） | 唯一对外入口 |
| api | 8080 | 否 | Spring Boot 后端 |
| worker | —（不监听） | 否 | 异步任务消费者 |
| postgres | 5432 | 否 | pgvector/pgvector:pg16 |
| redis | 6379 | 否 | 队列/缓存 |
| minio | 9000/9001 | 否 | 对象存储 |

全部服务 `restart: always`、`mem_limit` 限额、`json-file` 日志轮转（见 compose）。

---

## 6. 备份与恢复

见 [`BACKUP_RESTORE.md`](BACKUP_RESTORE.md)：`backup.sh`（每日 cron）、`restore.sh`（灾难恢复）、`backup_restore_drill.sh`（演练自校验）。

---

## 7. 回滚

`deploy.sh` 在健康检查失败时会打印回滚提示。手工回滚：

```bash
cd docker
docker tag diewei-server:<上一个TAG> diewei-server:latest
PROD_HTTP_PORT=80 PROD_HTTPS_PORT=443 docker compose -f docker-compose.prod.yml up -d
```

> **数据库回滚**：迁移「只增不改」，回滚代码**不回滚 schema**。若要回退到更早 schema，必须从备份恢复（见 BACKUP_RESTORE.md），并接受数据丢失到备份点。

---

## 8. 已知环境限制（诚实声明）

- **embedding 上游缺失**（R-EXT-09）：记忆向量检索 / 知识库检索在本环境只能稳定返回 `1509`，向量召回效果未验证。
- **ASR/TTS 无供应商**（K3）：语音输入/播报返回 `1806/1807`。
- **支付未接**：付费套餐切换返回 `1706`（不伪造成功）。
- **单机部署**：无高可用、无 WAL 归档、无异地备份（见 BACKUP_RESTORE.md 诚实边界）。
- **iOS 打包**：需 macOS + Xcode，本仓库未在 Linux 验证。
