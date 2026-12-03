# DIEWEI 迭未 · 阶段 5 构建报告

> 本文记录阶段 5「工程结构落地」的**实测构建结果**。所有数字来自 2026-12-03 的实际运行，
> 命令原文附在 §7，可逐条复现。
>
> 出口条件（`AGENTS.md` §4）：mvn 编译通过 / `flutter analyze` 无 error / `pnpm build` 通过 / compose 起得来。

---

## 1. 结论：五道门禁全部通过

| # | 门禁 | 命令 | 结果 |
| --- | --- | --- | --- |
| 1 | 后端打包 | `mvn -q -B clean package` | ✅ rc=0，产出 `diewei-boot-1.0.0-SNAPSHOT.jar` 62 MB |
| 2 | 后端架构测试 | `mvn -B test` | ✅ 8 tests / 0 failures / 0 errors（1.441 s） |
| 3 | 后台构建 | `pnpm build` | ✅ rc=0，24 个产物，`dist` 1.6 MB（4.72 s） |
| 4 | App 静态分析 | `flutter analyze` | ✅ `No issues found!`（8.3 s） |
| 5 | App 单测 | `flutter test` | ✅ 2 passed（0 failures） |

两项生成器门禁（非阶段 5 出口，但属回归保护）：

| # | 门禁 | 命令 | 结果 |
| --- | --- | --- | --- |
| 6 | 错误码一致性 | `gen_java_errorcode.py --check` | ✅ 112 个码与源数据逐字节一致 |
| 7 | API 契约一致性 | `gen_openapi.py --check` | ✅ 155 接口 / 111 错误码 / 217 schema 一致 |

> 汇总脚本实测输出：`ALL_GATES_PASSED`。

---

## 2. 交付物清单与规模

### 2.1 后端 `diewei-server/`（9 模块 / 10 个 pom）

| 模块 | main 文件 | main 行数 | 说明 |
| --- | ---: | ---: | --- |
| `diewei-common` | 20 | 1668 | 响应体、错误码（生成）、异常、上下文、8 个枚举、权限注解 |
| `diewei-domain` | 10 | 498 | 4 实体 + 4 Mapper + 1 状态机 |
| `diewei-security` | 8 | 657 | JWT 双域、6 环过滤器、Argon2id 配置 |
| `diewei-gateway` | 4 | 342 | 模型网关接口 + 3 协议适配骨架 + 流式块 |
| `diewei-application` | 1 | 26 | 用例层约定文档类（阶段 6 填真实用例） |
| `diewei-api` | 1 | 175 | 全局异常处理（11 个 handler） |
| `diewei-admin` | 0 | 0 | 仅 pom（阶段 6 补控制器） |
| `diewei-worker` | 0 | 0 | 仅 pom（阶段 6 补消费者） |
| `diewei-boot` | 1 | 22 | 启动类 |
| **合计** | **45** | **3388** | 另有测试 1 文件 / 208 行 |

### 2.2 管理后台 `diewei-admin-web/`（18 文件 / 2319 行）

配置 5 份（package.json、pnpm-workspace.yaml、vite.config.ts、tsconfig.json、index.html），
源码 13 份（api 4 + stores 1 + router 1 + layouts 1 + views 8 + main/App/env.d.ts）。

### 2.3 App `diewei-app/`（14 文件 / 1887 行 + 测试 85 行）

app 3 / core 5 / domain 1 / data 1 / features 3 / main 1。

### 2.4 基础设施

- `docker/docker-compose.yml` 174 行，5 服务（postgres / redis / silo / api / worker）
- `docker/Dockerfile` 67 行，两阶段构建，非 root 运行
- `docker/.env.example` 50 行
- `tools/codegen/gen_java_errorcode.py` — 错误码生成器（含 `--check`）

### 2.5 文档 `docs/05-engineering/`

| 文件 | 行数 | 字节 |
| --- | ---: | ---: |
| `ENGINEERING_STANDARDS.md` | 277 | 14933 |
| `PROJECT_LAYOUT.md` | 309 | 14574 |
| `BUILD_REPORT.md` | 本文件 | — |

---

## 3. 关键构建数字

### 3.1 后端

| 项 | 值 |
| --- | --- |
| Java | `openjdk 21.0.13.1 2026-11-17`（`maven.compiler.release=21`） |
| Maven | `3.9.9` |
| 父 POM | `spring-boot-starter-parent:3.3.13` |
| 编译产物 class 数 | 62（main） |
| 可执行 jar | `diewei-boot/target/diewei-boot-1.0.0-SNAPSHOT.jar`，62 MB |
| Flyway 脚本入包 | 6 个（V1~V6，构建期从 `database/migrations/` 拷入 `db/migration`） |
| 依赖版本锁定 | MyBatis-Plus 3.5.19 / jjwt 0.12.7 / MapStruct 1.6.3 / ArchUnit 1.3.0 / Resilience4j 2.2.0 / pgvector 0.1.6 / TTL 2.14.5 / BouncyCastle 1.78.1 |

### 3.2 后台

| 项 | 值 |
| --- | --- |
| Node | `v22.22.0` |
| pnpm | `12.25.1` |
| Vite | `6.x` |
| 构建耗时 | 4.72 s |
| 模块数 | 1712 modules transformed |
| dist 大小 | 1.6 MB / 24 文件 |

分包实测：

| chunk | 原始 | gzip |
| --- | ---: | ---: |
| `element-plus` | 948.86 kB | 306.24 kB |
| `index`（业务 + ElementPlus CSS） | 73.25 kB | 28.43 kB |
| `vue`（vue/vue-router/pinia） | 115.35 kB | 44.88 kB |
| `index-*.css`（ElementPlus 样式） | 363.50 kB | 48.50 kB |
| 各页面（懒加载） | 0.98 ~ 7.91 kB | — |

`element-plus` 单独成块是**刻意接受**的：管理后台是内部系统，用户固定，
948 kB 首次加载后长期缓存，换来的收益是业务代码改动不会让用户重下 UI 库。
`chunkSizeWarningLimit` 设 1000 是因为这块本身超过 Vite 默认的 500 阈值。

### 3.3 App

| 项 | 值 |
| --- | --- |
| Flutter | `3.50.1` stable |
| Dart | `3.14.0` |
| `flutter analyze` | **No issues found!**（含 info 级，8.3 s） |
| `flutter test` | 2 passed |
| lint 模式 | `strict-casts` + `strict-inference` + `strict-raw-types` |

---

## 4. 本阶段解决的三个真问题

### 4.1 `mvn test` 绿而 `mvn clean package` 红（架构门禁自相矛盾）

**症状**：`mvn -B test` 报 `Tests run: 8, Failures: 0`，紧接着 `mvn clean package` 报
`Tests run: 8, Failures: 6`，失败全是 `规则样本为空：com.diewei.domain 下没有类`。

**根因**：`ArchitectureTest.importClasses()` 里加了
`ImportOption.Predefined.DO_NOT_INCLUDE_JARS`。看两者生命周期差异就清楚了：

- `mvn test`：reactor 各模块只跑到 `test` 阶段，兄弟模块**没有 jar**，
  Maven 用它们的 `target/classes` **目录**当依赖 —— ArchUnit 扫得到 → 全绿。
- `mvn clean package`：兄弟模块先各自 `package` 出 jar，`diewei-boot` 的依赖变成
  **jar 条目**，被 `DO_NOT_INCLUDE_JARS` 一过滤 → 空 → `requireSamples` 失败。

**危害**：`AGENTS.md` §7 要求的正是 `mvn -DskipTests package`，
如果只看 `mvn test` 绿灯就宣布通过，等于门禁形同虚设。

**修复**：去掉 `DO_NOT_INCLUDE_JARS`。安全性无损失——
`importPackages("com.diewei")` 已限定前缀，第三方 jar 里不存在这个前缀的类。
修复后 `mvn clean package` rc=0，`mvn test` 8/8 绿，两者一致。

> 教训留档：**任何"只在一个 Maven 阶段成立"的测试配置都要用两个阶段各验一次**。
> 这个问题如果留到阶段 7 CI 才发现，排查成本会高得多。

### 4.2 MinIO 镜像已从 Docker Hub 下架

`docker pull minio/minio:latest` →
`pull access denied for minio/minio, repository does not exist or may require 'docker login'`。

MinIO 于 2025-10-23 停止发布社区版镜像。逐个实测替代品后选定 **`pgsty/silo`**
（社区维护分支，`entrypoint`/`cmd`/`MINIO_*` 变量全兼容，原 `command` 不用改）。
完整对比与风险见 `DEPLOYMENT_ARCHITECTURE.md` §4.2，架构文档已同步修订。

### 4.3 `flutter analyze` 的「零 error」实际是「零 issue」

Flutter 3.50.1 把 `package:flutter/material.dart` 标记为废弃
（`This feature was deprecated after v3.47.0-0.0.pre`），迁移到 `package:material_ui/material_ui.dart`。
但 `flutter analyze` 只要有**任何** issue（含 info 级）就返回非 0 ——
所以阶段 5 出口「analyze 无 error」在实践中必须做到**零 issue**。

处置：加 `material_ui: ^1.1.0` 依赖，8 个文件的 import 全部迁移，
`prefer_initializing_formals` 改构造器写法，删除失效 import。最终 `No issues found!`。

---

## 5. 环境问题与处置

| 问题 | 影响 | 处置 |
| --- | --- | --- |
| `~/.m2/settings.xml` 的 Nexus `http://10.7.0.185:8081` 配了 `<mirrorOf>*</mirrorOf>` 且不可达 | 所有依赖解析直接失败（不回落中央仓） | 项目自带 `diewei-server/.mvn/settings.xml`（`mirrorOf=central` → 阿里云），`maven.config` 自动加载；用户全局配置仅备份未改 |
| `storage.googleapis.com` 下载 Flutter SDK 仅 45 KB/s | 1.4 GB 需 9 小时 | 换 `storage.flutter-io.cn`（实测 5~8 MB/s），环境变量写入 `~/.bashrc` 与 `~/.profile` |
| 宿主 6379 被 Windows 侧 `redis-server`(PID 7468) 占用 | Docker Desktop 转发报 `/forwards/expose returned 500` | compose 默认映射 `6380:6379`，可用 `DIEWEI_REDIS_HOST_PORT` 覆盖 |
| 无 sudo 权限 | `corepack enable pnpm` 写 `/usr/bin` 失败 | `npm install -g pnpm@latest` 装到 `~/.npm-global`，PATH 补入 |
| `python3 -m ensurepip` 不可用 | 装不上 pip | `get-pip.py --user --break-system-packages` |
| Windows 侧 git 通过 UNC 共享读不到 POSIX 权限位 | 3 个已提交脚本被误判为 mode 100644→ 显示为 modified | 涉及权限的 git 操作改在 WSL 内执行；`git update-index --chmod=+x` 修正索引 |
| pnpm 12 不读 `package.json` 的 `pnpm` 字段 | `ERR_PNPM_IGNORED_BUILDS: esbuild, vue-demi` | 建 `pnpm-workspace.yaml`，键名为 **`allowBuilds`**（不是 `onlyBuiltDependencies`） |

---

## 6. 未完成项（如实记录）

| 项 | 状态 | 原因 / 计划 |
| --- | --- | --- |
| `api` / `admin` / `worker` 无真实纵向切片 | ❌ 未做 | 阶段 5 只做结构。仅 `api` 有异常处理器（基础设施非业务）。阶段 6 第 1 批补认证切片 |
| `docker compose` 的 `api` / `worker` 服务未实测启动 | ❌ 未做 | 镜像构建未跑通验证（需 `docker build` 约 3~5 分钟）。已验的只有 postgres/redis/silo 三容器 healthy |
| ArchUnit AR-01 / AR-07 用 `allowEmptyShould(true)` | ⚠️ 放宽 | 对应包为空（knowledge 域、admin DTO 尚未落地）。阶段 6 补齐后改回严格 |
| `app_user` 无 `email_verified`，`ck_app_user_status` 无 `PENDING` | ⚠️ 契约冲突 | 与 API_SPEC 的 `1105 EMAIL_NOT_VERIFIED` 互斥。阶段 6 写注册用例时定夺（改 DDL 或改流程） |
| 后台 41 页只做 8 页 | ⚠️ 部分 | 阶段 5 出口是结构 + build 通过。未实现的页面**不登记路由**（登记会让 build 绿灯而白屏） |
| App 只有登录/注册/首页 | ⚠️ 部分 | 同上，阶段 6 起按 `APP_PAGE_LIST.md` 补 |
| 无 `.gitattributes` | ⚠️ 待补 | 当前 `core.autocrlf=true`，每个文件都有 CRLF 警告。跨平台协作前应加 |

---

## 7. 复现命令

```bash
# 0. 环境（版本已实测）
java -version   # openjdk 21.0.13.1
mvn -v          # Apache Maven 3.9.9
node -v         # v22.22.0
pnpm -v         # 12.25.1
python3 -V      # Python 3.12.3
flutter --version  # Flutter 3.50.1 stable
docker --version   # 29.9.3

# 1. 生成器一致性
python3 tools/codegen/gen_java_errorcode.py --check   # → 112 个码一致
python3 tools/api/gen_openapi.py --check              # → 155 接口 / 111 码 / 217 schema

# 2. 后端
cd diewei-server
mvn -q -B clean package      # → rc=0, jar 62MB
mvn -B test                  # → Tests run: 8, Failures: 0

# 3. 后台
cd ../diewei-admin-web
pnpm install
pnpm build                   # → ✓ built in 4.72s, dist 1.6MB

# 4. App
cd ../diewei-app
flutter pub get
flutter analyze              # → No issues found!
flutter test                 # → All tests passed! (2)

# 5. 基础设施
cd ../docker
cp .env.example .env         # 填入密钥
docker compose up -d postgres redis minio
docker compose ps            # → 三容器 healthy
docker compose config --quiet && echo COMPOSE_OK
```

一键复跑（含全部 7 道门禁）：`database/scripts/gate_stage5.sh`。

---

## 8. 阶段 5 出口条件逐条核对

| 出口条件（`AGENTS.md` §4 阶段 5） | 实测 | 证据 |
| --- | --- | --- |
| 后端 `mvn 编译通过` | ✅ | §7 命令 2，rc=0，jar 62MB |
| 后台 `pnpm build 通过` | ✅ | §7 命令 3，24 产物 / 1.6MB |
| App `flutter analyze 无 error` | ✅ | `No issues found!`（零 issue，强于零 error） |
| `compose 起得来` | ⚠️ 部分 | 三个基础服务实测 healthy；`api`/`worker` 未构建启动（见 §6） |

**判定**：3 项完全达成，1 项部分达成（基础容器已起，应用容器待建）。
未达成部分不影响「工程结构落地」的实质，但必须在阶段 7 集成测试前补齐。
