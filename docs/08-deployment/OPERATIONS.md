# 运维手册（OPERATIONS）

本手册面向日常运维：启停、日志、健康检查、升级、扩容、故障处置。
所有命令以仓库根 `diewei/` 为工作目录，生产编排文件 `docker/docker-compose.prod.yml`。

---

## 1. 常用命令

```bash
# 定义别名（建议写入 shell profile）
DC="docker compose -f docker/docker-compose.prod.yml"

$DC ps                 # 查看六服务状态与健康
$DC logs -f --tail=200 api        # 追 api 日志
$DC logs -f --tail=200 worker     # 追 worker 日志
$DC logs --tail=200 nginx         # nginx 访问/错误日志
$DC restart api                    # 仅重启 api
$DC down                           # 停栈（保留数据卷）
$DC up -d                          # 起栈
```

> 生产端口默认 80/443；本机联调加 `PROD_HTTP_PORT=8088 PROD_HTTPS_PORT=8443` 前缀环境变量。

---

## 2. 健康检查

| 检查项 | 方法 | 期望 |
| --- | --- | --- |
| 容器健康 | `$DC ps` | 六服务均 `healthy`（nginx 无 healthcheck，`running` 即可） |
| API 存活 | `docker exec diewei-prod-api curl -s localhost:8080/actuator/health` | `{"status":"UP"}` |
| 经 nginx 业务 | `bash database/scripts/deploy/verify_prod.sh` | `PROD_STACK_VERIFIED`（14/14） |
| 数据库 | `docker exec diewei-prod-postgres pg_isready -U diewei` | `accepting connections` |

`verify_prod.sh` 覆盖：六容器健康 + `/actuator/health UP` + 经 nginx 注册→登录→`GET /me`（含邮箱一致）+ `/` 与 `/app/` 静态 200 + HTTP→HTTPS 301/308。**这是上线验收的基线脚本，改动基础设施后必须重跑。**

---

## 3. 发布升级（deploy.sh）

```bash
bash database/scripts/deploy/deploy.sh
# 内部：docker compose build（用当前 Dockerfile）→ tag（日期-sha + latest）→ up -d → 等待 api healthy
```

- **构建前先停服务**（否则 fat jar 懒加载类会 `ClassNotFoundException`，见 AGENTS.md）。
- **改过迁移必须重建镜像**：迁移在构建期拷进 jar；否则测的是上一版 schema。
- 升级后自动跑健康检查；失败时 `deploy.sh` 打印回滚提示（见 §6）。

---

## 4. 日志与排查

| 服务 | 关键日志关键字 |
| --- | --- |
| api | `ERROR`、`BizException`、`request_id`、`Flyway`、`PSQLException` |
| worker | `XADD`、`claim`、`dead letter`、`JobHandler`、`attempts` |
| nginx | `upstream`、`502/504`、`ssl`、`bind()` |

日志按 `json-file` 轮转（`max-size` / `max-file`，见 compose），不会无限增长。

---

## 5. 常见故障处置

| 现象 | 根因 | 处置 |
| --- | --- | --- |
| 宿主端口 curl `HTTP=000`，容器 healthy | Docker 端口转发坏（WSL/Windows 常见），SSL 阶段被关 | `docker compose up -d --force-recreate postgres redis minio`（本仓 dev 实测） |
| api 报 `PSQLException` + `Caused by: java.io.EOFException` | 同上，端口转发在 SSL 协商被关（区别于「连接被拒绝」） | 同上，force-recreate |
| api 报 `relation "app_user" does not exist` / Flyway `No migrations found` | 运行的镜像是旧镜像、jar 内无 `db/migration` | 重新 `build api`（用当前 Dockerfile），再 `up -d` |
| nginx 返回 200/404 而非 301 | 镜像自带 `default.conf` 抢占 80 | 确认 compose 的 `command` 已 `rm -f default.conf`；`docker exec nginx ls /etc/nginx/conf.d/` 应只有 `diewei.conf` |
| 容器内 `/etc/nginx/conf.d` 为空 | 目录 bind mount 在 WSL/Docker Desktop 异常 | 改回**单文件挂载** `./nginx/conf.d/diewei.conf:/etc/nginx/conf.d/diewei.conf:ro` |
| `wsl` 报 `Wsl/Service/E_UNEXPECTED`，exec 全失效 | WSL 实例异常（重构建等重负载后偶发） | `wsl.exe --shutdown` 后重开；容器按 `restart: always` 自动拉起 |
| SSE 流式中断/缓冲 | 反代缓冲了事件流 | 确认 `diewei.conf` 的 `messages/stream` location 已 `proxy_buffering off; gzip off;` |

---

## 6. 回滚

```bash
# 代码回滚（schema 不回滚，见 BACKUP_RESTORE.md）
docker tag diewei-server:<上一个TAG> diewei-server:latest
docker compose -f docker/docker-compose.prod.yml up -d
```

---

## 7. 监控与告警（当前缺口，诚实声明）

- **本仓库未接入实时监控/告警系统**（无 Prometheus/Grafana、无告警通道）。当前只有 `/actuator/health` 与 `verify_prod.sh` 的主动巡检。
- 建议上线前接入：外部 uptime 探针（打 `/actuator/health`）、容器退出告警、磁盘/内存水位告警、`async_job` 死信与 `FAILED` 数量告警。
- 审计：敏感操作入 `audit_log`（登录、封禁、额度调整、配置变更、模型启停、角色变更、导出、注销），见各服务日志。
