# DIEWEI 部署架构设计

| 项 | 内容 |
| --- | --- |
| 文档编号 | DW-ARCH-005 |
| 版本 | v1.0 |
| 状态 | 阶段 2 交付物 · 待用户审核 |
| 上游 | [ARCHITECTURE.md](ARCHITECTURE.md) §2、[PRD.md](../01-product/PRD.md) §8、[AGENTS.md](../../AGENTS.md) |
| 说明 | 本文定义**可实际执行**的部署拓扑与运维边界。阶段 8 按此落地，命令必须可直接运行。 |

---

## 1. 环境分层

| 环境 | 用途 | 数据 | 模型调用 |
| --- | --- | --- | --- |
| `dev`（本地 WSL） | 开发自测 | 本地 PostgreSQL 容器，可随时重建 | 真实 Key（环境变量注入）；无 Key 时明确报错，不用假数据 |
| `test`（可选） | 集成测试 | 独立库，测试前后重置 | 真实 Key，低额度 |
| `prod`（Ubuntu 服务器） | 生产 | 持久卷 + 每日备份 | 平台 Key + 用户 BYOK |

**原则**：三套环境使用**同一份镜像与同一份 compose 文件**，仅 `.env` 不同。避免"本地能跑线上不能跑"。

---

## 2. 生产拓扑

```mermaid
graph TB
    subgraph Internet["公网"]
        U["App 用户"]
        A["管理员"]
    end

    subgraph Host["Ubuntu 24.04 单机（第一阶段）"]
        NGX["Nginx (443)<br/>TLS 终止 / HSTS<br/>静态资源 / 反代"]
        subgraph Docker["Docker Compose 网络 diewei-net"]
            API["diewei-api<br/>:8080（不对外）"]
            WK["diewei-worker<br/>无端口"]
            PG[("postgres:16<br/>:5432（不对外）<br/>volume: pgdata")]
            RD[("redis:7<br/>:6379（不对外）<br/>volume: redisdata")]
            S3[("minio<br/>:9000/:9001（不对外）<br/>volume: miniodata")]
        end
        WEB["静态文件<br/>/var/www/diewei-admin"]
        LOGS["/var/log/diewei/"]
        BACKUP["/var/backups/diewei/"]
    end

    U -->|HTTPS| NGX
    A -->|HTTPS| NGX
    NGX -->|/api/v1/**| API
    NGX -->|/| WEB
    API --> PG
    API --> RD
    API --> S3
    WK --> PG
    WK --> RD
    WK --> S3
    API -->|出站 HTTPS| LLM["模型 Provider"]
    WK -->|出站 HTTPS| ASR/TTS["ASR / TTS"]
    API --> LOGS
    PG --> BACKUP
    S3 --> BACKUP
```

**关键决策**

| 项 | 决策 | 理由 |
| --- | --- | --- |
| 单机 vs 多机 | **第一阶段单机**（20 核/15G 现有环境） | 用户规模 < 1 万；多机引入的复杂度无收益 |
| 数据库 | 容器内 PostgreSQL（非云托管） | 成本与可控性；备份靠 `pg_dump` + volume |
| 容器网络 | 只有 Nginx 暴露端口 | 减少攻击面；数据库/Redis/MinIO 不对公网开放 |
| TLS | Let's Encrypt（certbot）自动续期 | 免费且自动化 |
| 静态资源 | Nginx 直出，不经后端 | 后台是纯 SPA，后端不承担静态文件 |

---

## 3. 容器规格与资源预算

| 服务 | 镜像 | CPU 限额 | 内存限额 | 卷 | 说明 |
| --- | --- | --- | --- | --- | --- |
| `nginx` | `nginx:1.27-alpine` | 1 | 256M | 配置挂载 + certbot | 反代与静态 |
| `diewei-api` | 自建 `diewei-server:latest` | 4 | 4G | 日志挂载 | SSE 长连接，堆 2G |
| `diewei-worker` | 同镜像，`--spring.profiles.active=worker` | 2 | 2G | 日志挂载 | 消费与定时任务 |
| `postgres` | `pgvector/pgvector:pg16` | 4 | 4G | `pgdata` | `shared_buffers=1GB` |
| `redis` | `redis:7-alpine` | 1 | 1G | `redisdata` | `maxmemory 768mb` + LRU |
| `minio` | `pgsty/silo:latest` | 2 | 1G | `miniodata` | 单盘模式；**镜像名变更见 §4.2** |
| 合计 | — | ~14 | ~12.5G | — | 15G 内存机器需调低（见 §3.1） |

### 3.1 15G 内存机器的实际配比

现有机器 15G，上述合计 12.5G 偏紧（OS + JVM 元空间 + 缓存）。实际配置：

```yaml
api:    mem_limit: 3g   JAVA_TOOL_OPTIONS: -Xms1g -Xmx2g -XX:MaxDirectMemorySize=256m
worker: mem_limit: 1536m JAVA_TOOL_OPTIONS: -Xms512m -Xmx1g
pg:     mem_limit: 3g   （shared_buffers=768MB, work_mem=16MB, max_connections=100）
redis:  mem_limit: 768m （maxmemory 512mb, maxmemory-policy allkeys-lru）
minio:  mem_limit: 768m
nginx:  mem_limit: 128m
余量:   ~5.5G（OS + 页缓存 + 其他容器）
```

**风险**：若并发 SSE 达到 200，内存将吃紧（R-DLV-02）。缓解：SSE 上限用信号量限制（默认 150），超出返回 `1005 RATE_LIMITED`；阶段 7 压测验证后再定最终值。

---

## 4. Docker Compose 结构（阶段 8 落地，此处定义约定）

```yaml
# docker/docker-compose.yml（结构示意，阶段 8 补齐）
name: diewei
networks:
  diewei-net:
    driver: bridge

volumes:
  pgdata:
  redisdata:
  miniodata:

services:
  postgres:
    image: pgvector/pgvector:pg16
    env_file: .env
    environment:
      POSTGRES_DB: ${DB_NAME}
      POSTGRES_USER: ${DB_USER}
      POSTGRES_PASSWORD: ${DB_PASSWORD}
    volumes:
      - pgdata:/var/lib/postgresql/data
      - ./init:/docker-entrypoint-initdb.d:ro
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U ${DB_USER} -d ${DB_NAME}"]
      interval: 10s
      retries: 5
    networks: [diewei-net]

  redis:
    image: redis:7-alpine
    command: ["redis-server", "--appendonly", "yes", "--maxmemory", "512mb",
              "--maxmemory-policy", "allkeys-lru", "--requirepass", "${REDIS_PASSWORD}"]
    volumes: [redisdata:/data]
    healthcheck:
      test: ["CMD", "redis-cli", "-a", "${REDIS_PASSWORD}", "ping"]
    networks: [diewei-net]

  minio:
    # 镜像名已变更：minio/minio 于 2025-10 停止发布社区版并从 Docker Hub 下架，
    # 拉取报 `repository does not exist`；quay.io 的副本需登录（401）。
    # 改用其社区维护分支 Silo（pgsty/silo，AGPL）。S3 API、MINIO_* 环境变量、
    # `server /data --console-address` 启动参数全部兼容，其余配置零改动。
    # 详见 §4.2。
    image: pgsty/silo:latest
    command: server /data --console-address ":9001"
    environment:
      MINIO_ROOT_USER: ${S3_ACCESS_KEY}
      MINIO_ROOT_PASSWORD: ${S3_SECRET_KEY}
    volumes: [miniodata:/data]
    networks: [diewei-net]

  api:
    image: diewei-server:latest
    command: ["--spring.profiles.active=api"]
    depends_on:
      postgres: {condition: service_healthy}
      redis: {condition: service_healthy}
    env_file: .env
    volumes: [../logs:/app/logs]
    networks: [diewei-net]
    restart: unless-stopped

  worker:
    image: diewei-server:latest
    command: ["--spring.profiles.active=worker"]
    depends_on: [api]
    env_file: .env
    networks: [diewei-net]
    restart: unless-stopped

  nginx:
    image: nginx:1.27-alpine
    ports: ["80:80", "443:443"]
    volumes:
      - ./nginx/conf.d:/etc/nginx/conf.d:ro
      - /etc/letsencrypt:/etc/letsencrypt:ro
      - /var/www/diewei-admin:/usr/share/nginx/html:ro
    depends_on: [api]
    networks: [diewei-net]
    restart: unless-stopped
```

### 4.1 环境变量清单（`.env`，不入 git）

| 变量 | 必填 | 说明 |
| --- | --- | --- |
| `DB_NAME` / `DB_USER` / `DB_PASSWORD` | 是 | 库名 `diewei` |
| `REDIS_PASSWORD` | 是 | Redis 密码（不对公网也必须设） |
| `S3_ENDPOINT` / `S3_ACCESS_KEY` / `S3_SECRET_KEY` / `S3_BUCKET` | 是 | S3 兼容存储（MinIO/Silo） |
| `JWT_USER_SECRET` / `JWT_ADMIN_SECRET` | 是 | **两套独立密钥**，≥ 32 字节随机 |
| `AES_MASTER_KEY` | 是 | 用于加密用户 API Key，32 字节 base64 |
| `PLATFORM_*_API_KEY` | 视配置 | 平台模型 Key（也可只存加密表） |
| `MAIL_HOST` / `MAIL_PORT` / `MAIL_USER` / `MAIL_PASSWORD` | 生产必填 | TBD-06 |
| `SPRING_PROFILES_ACTIVE` | 是 | `api` / `worker` |

**启动强制校验**：`diewei-boot` 的 `@PostConstruct` 校验上述变量存在且强度合格；缺失即 `ApplicationContext` 启动失败（不允许默认弱密钥，AGENTS 铁律 6）。

### 4.2 对象存储镜像变更：`minio/minio` → `pgsty/silo`

**背景（阶段 5 实测，2026-12-03）**：`docker pull minio/minio:latest` 返回
`pull access denied for minio/minio, repository does not exist or may require 'docker login'`。
MinIO 已于 2025-10-23 停止发布社区版镜像，Docker Hub 上的 `minio/minio` 被删除；
Quay 上的副本需登录（`401 UNAUTHORIZED`）。

**实测不可用的候选**（逐个 `docker pull` 验过）：

| 镜像 | 结果 |
| --- | --- |
| `minio/minio:latest` / `RELEASE.2025-04-22...` | ✗ `repository does not exist` |
| `quay.io/minio/minio` | ✗ `401 UNAUTHORIZED` |
| `bitnami/minio:latest` / `:2025.7.23` | ✗ `not found` |
| `chrislusf/seaweedfs:latest` | ✓ 可用（但 S3 兼容层需额外配置 filer） |
| **`pgsty/silo:latest`** | ✓ **采用** |

**选用 `pgsty/silo`**（MinIO 的社区维护分支，Pigsty 项目，AGPL）的理由：

- `docker image inspect` 确认 `entrypoint=["/usr/bin/docker-entrypoint.sh"]`、`cmd=["silo"]`，
  因此原 `command: server /data --console-address ":9001"` **原样可用**，只需把命令首词理解为 `silo` 而非 `minio`。
- `MINIO_ROOT_USER` / `MINIO_ROOT_PASSWORD` 环境变量名保持兼容，`.env` 无需改动。
- 自带 `mc ready local` 子命令，健康检查可用且不依赖外网与 curl。
- S3 API 与 MinIO 一致，后端沿用 AWS SDK / `S3_ENDPOINT` 指向即可。

**风险与待验证项**：

- Silo 是社区分支而非官方发行版，长期维护性需持续观察（已登记 `RISK_REGISTER.md` R-EXT-07）。
- 阶段 7 必须实测：分片上传（多媒体文件 >5MB）、预签名 URL 有效期、桶策略 private 生效。
- 若后续 MinIO 恢复社区镜像或采购商业授权，只需改回 `image:` 一行，其余配置不变。

---

## 5. Nginx 关键配置

```nginx
# 上游 SSE 必须关闭缓冲
location /api/v1/ {
    proxy_pass http://api:8080;
    proxy_http_version 1.1;
    proxy_set_header Host $host;
    proxy_set_header X-Real-IP $remote_addr;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    proxy_set_header X-Forwarded-Proto $scheme;
    proxy_set_header X-Request-Id $request_id;
    proxy_read_timeout 300s;
    proxy_buffering off;          # ← SSE 关键
    proxy_cache off;
    gzip off;                     # ← SSE 关键
}

# SSE 单独超时更长
location ~ ^/api/v1/conversations/.*/stream$ {
    proxy_pass http://api:8080;
    proxy_read_timeout 600s;
    proxy_buffering off;
    gzip off;
    chunked_transfer_encoding on;
}

# 后台 SPA
location / {
    root /usr/share/nginx/html;
    try_files $uri $uri/ /index.html;
    add_header Cache-Control "no-cache" for index.html;
    add_header Cache-Control "public, max-age=31536000, immutable" for /assets/;
}

# 安全头
add_header Strict-Transport-Security "max-age=31536000; includeSubDomains" always;
add_header X-Content-Type-Options "nosniff" always;
add_header X-Frame-Options "DENY" always;
add_header Referrer-Policy "strict-origin-when-cross-origin" always;
client_max_body_size 2m;   # API 不接收大文件（走预签名直传）
```

**上传限制**：API 层 `client_max_body_size` 小（2m），媒体与文档走**预签名直传对象存储**（经 Nginx 单独 location 代理到 MinIO 或直接由 MinIO 对外，见 §6）。

---

## 6. 对象存储访问路径

| 方案 | 说明 | 采用 |
| --- | --- | --- |
| MinIO 直接对外（独立域名 + TLS） | 预签名 URL 直接指向 MinIO | **V1 采用**（简单、省带宽） |
| Nginx 反代 MinIO | 隐藏 MinIO 端口 | 可选加固 |
| 后端中转 | 简单但占应用内存与带宽 | 否（大文件不可行） |

**安全要求**：
- 桶策略必须为 **private**，只有预签名 URL 可访问。
- 预签名 URL 有效期：上传 5 分钟，下载 10 分钟。
- 上传预签名绑定 `content-length` 与 `Content-Type`，防止超限与类型伪造。

---

## 7. 发布流程

```mermaid
flowchart TD
    A["本地/CI: mvn -DskipTests package"] --> B["docker build -t diewei-server:TAG"]
    B --> C["推送镜像（本地 registry 或离线 save/load）"]
    C --> D["服务器: docker compose pull / load"]
    D --> E["Flyway 迁移（api 启动时自动执行）"]
    E --> F["docker compose up -d api worker"]
    F --> G["健康检查 /actuator/health"]
    G -->|UP| H["保留上一个 TAG 便于回滚"]
    G -->|DOWN| I["自动回滚到上一个 TAG + 告警"]
```

**版本策略**：`TAG = 日期-提交号`（如 `20261203-a1b2c3d`）。保留最近 3 个镜像。

**迁移纪律**：
- 迁移脚本**只前进不修改**；已发布的迁移文件不得编辑。
- 破坏性变更（删列/改类型）拆两步：先加新列 + 双写 → 再删旧列。
- 启动时 `spring.flyway.validate-on-migrate=true`，校验和不一致即拒绝启动。

---

## 8. 备份与恢复

| 项 | 命令 | 频率 | 保留 |
| --- | --- | --- | --- |
| 数据库 | `docker exec postgres pg_dump -U $DB_USER -Fc diewei > /var/backups/diewei/db-$(date +%F).dump` | 每日 03:00（cron） | 14 天 |
| 对象存储 | `mc mirror --overwrite minio/diewei /var/backups/diewei/objects` | 每日 03:30 | 7 天 |
| 配置 | git 仓库 | 变更即提交 | 永久 |
| 日志 | logrotate 日切 + 保留 30 天 | 每日 | 30 天 |

**恢复步骤（必须演练，阶段 8）**：

```bash
# 1. 停服
docker compose stop api worker
# 2. 重建库
docker exec postgres psql -U diewei -c "DROP DATABASE IF EXISTS diewei;"
docker exec postgres psql -U diewei -c "CREATE DATABASE diewei;"
# 3. 恢复
docker exec -i postgres pg_restore -U diewei -d diewei --clean --if-exists < db-2026-12-01.dump
# 4. 恢复对象
mc mirror --overwrite /var/backups/diewei/objects minio/diewei
# 5. 起服 + 校验
docker compose up -d api worker
curl -f https://api.example.com/actuator/health
```

**恢复验收**：抽查 5 个用户（至少 1 个有知识库、1 个有媒体）——能登录、会话数一致、记忆数一致、知识检索有结果、历史媒体可读（未过期）。

**RPO / RTO**：RPO 24h（每日备份）；RTO 2h（含恢复与校验）。若需 RPO < 5min，需开启 WAL 归档（V1.1 视预算）。

---

## 9. 监控与告警（V1 最小集）

| 项 | 手段 | 阈值 |
| --- | --- | --- |
| 服务存活 | `docker compose ps` + `/actuator/health` 探测（cron 每分钟） | 连续 3 次失败告警 |
| 错误率 | 日志中 ERROR 计数（每日统计） | > 100/日 |
| 模型失败率 | `model_usage.success=false` 比例 | > 10% 持续 10 分钟 |
| 任务积压 | `XLEN stream:*` + `async_job` 中 RUNNING 超时数 | 积压 > 1000 或 卡住 > 30min |
| 磁盘 | `df -h` | > 80% |
| 备份 | 备份文件存在且大小 > 0 | 缺失即告警 |
| 额度异常 | 对账差额 ≠ 0 | 任意非零 |

**V1 告警通道**：日志 + 每日邮件摘要（不做 PagerDuty 等，成本收益不符）。**这属于明确的能力限制，不声称有实时告警体系。**

---

## 10. 安全加固清单

| # | 项 | 状态 |
| --- | --- | --- |
| 1 | 仅 80/443 对外；DB/Redis/MinIO 不映射宿主端口 | 阶段 8 验证 |
| 2 | Redis 设置密码（即使内网） | 配置强制 |
| 3 | PostgreSQL 仅容器网络内可达，`pg_hba.conf` 限 `diewei-net` | 配置强制 |
| 4 | MinIO 桶 private + 预签名 | 配置强制 |
| 5 | 全站 HTTPS + HSTS | Nginx 配置 |
| 6 | 容器以非 root 运行（Dockerfile `USER 10001`） | 阶段 5 |
| 7 | JVM 与基础镜像定期更新（月度） | 运维流程 |
| 8 | `.env` 权限 `600`，属主为部署用户 | 部署脚本 |
| 9 | 数据库密码、JWT 密钥 ≥ 32 字节随机（`openssl rand -base64 32`） | 启动校验 |
| 10 | 日志不记录请求体中的密码与 Key | 代码规范 + 脱敏工具 |
| 11 | 反向代理隐藏后端技术栈（`server_tokens off`） | Nginx |
| 12 | 定期 `docker scout` / `trivy` 扫镜像（可选） | 阶段 8 |

---

## 11. 阶段 8 交付物清单（本文档为其输入）

| 交付物 | 说明 |
| --- | --- |
| `docker/docker-compose.yml` | 可直接 `up` |
| `docker/nginx/conf.d/diewei.conf` | 含 SSE 配置 |
| `docker/.env.example` | 全部变量与注释，无真实值 |
| `docker/Dockerfile` | 多阶段构建，非 root |
| `scripts/deploy.sh` / `backup.sh` / `restore.sh` | 幂等可重跑 |
| `docs/08-deployment/DEPLOYMENT_GUIDE.md` | 从裸机到可访问的完整步骤 |
| `docs/08-deployment/OPERATIONS.md` | 日常运维、日志、扩缩容 |
| `docs/08-deployment/BACKUP_RESTORE.md` | 含演练记录与耗时 |
| `docs/08-deployment/DELIVERY_REPORT.md` | 交付验收 |

---

## 12. 已知限制（必须如实声明）

| # | 限制 | 影响 | 缓解 |
| --- | --- | --- | --- |
| L-01 | 单机部署，无高可用 | 主机故障即服务中断 | 每日备份 + 2h RTO；V1.1 可上多机 |
| L-02 | iOS 无法在当前环境构建 | 只能交付源码 + 静态检查 + 构建文档 | 用户提供 macOS + Xcode 后构建（C11/D-018） |
| L-03 | 无实时告警通道 | 故障发现依赖每日巡检 | 每日邮件摘要 + 健康探测脚本 |
| L-04 | 无 CDN | 静态资源与媒体下载走单机带宽 | 规模小可接受；V2 引入 CDN |
| L-05 | 无 WAL 归档 | RPO 24h | 可后续开启 PITR |
| L-06 | 推送依赖 App 前台 | 后台收不到通知 | 已在 MVP_SCOPE 声明（D-009） |
