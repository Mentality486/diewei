#!/bin/bash
# =====================================================================
# AC-P5-09 门禁：应用容器（api / worker）可构建、可启动、可被探活
#
# 为什么单独一个脚本、而不是塞进 gate_stage6_batch*.sh：
# 这条验收项是阶段 5 挂账（STAGE5_ACCEPTANCE_REPORT「⏳ 未做」），
# 与任何一批的业务功能无关。它验证的是「镜像能起来」，失败原因
# 通常落在配置/镜像层（profile 文件、基础镜像、healthcheck），
# 与批次业务代码解耦——混进批次门禁会让「这批代码写错了」和
# 「镜像构建坏了」两种情况产生同样的红灯，排查成本翻倍。
#
# 前置：Docker 可用；基础镜像 maven:3.9-eclipse-temurin-21 与
#       eclipse-temurin:21-jre-jammy 已在本地（离线环境需先 tag）。
# 用法：bash database/scripts/gate_ac_p5_09.sh [--skip-build]
# =====================================================================
set -uo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$REPO_ROOT" || exit 1

IMAGE=${IMAGE:-diewei-server:latest}
PROJECT=${PROJECT:-diewei-ac-p5-09}
API_PORT=${API_PORT:-18888}
WORKER_NAME=${WORKER_NAME:-acp509-worker}
API_NAME=${API_NAME:-acp509-api}
SKIP_BUILD=0
[ "${1:-}" = "--skip-build" ] && SKIP_BUILD=1

pass=0
fail=0
check() {
    local name="$1" expected="$2" actual="$3"
    if [ "$expected" = "$actual" ]; then
        echo "  [PASS] $name"
        pass=$((pass + 1))
    else
        echo "  [FAIL] $name  期望[$expected] 实际[$actual]"
        fail=$((fail + 1))
    fi
}

cleanup() {
    docker rm -f "$API_NAME" "$WORKER_NAME" >/dev/null 2>&1
}
trap cleanup EXIT

. docker/.env 2>/dev/null || true
NETWORK=${NETWORK:-diewei_diewei-net}
PG_HOST=${PG_HOST:-diewei-postgres}
REDIS_HOSTC=${REDIS_HOSTC:-diewei-redis}

# AES_MASTER_KEY 必须是 64 位 hex 或 32 字节 base64。仓库 .env 里的是占位串
# （长度 38），启动期会打 ERROR 并让 BYOK 全线 1612。门禁临时生成一把，
# 不写回文件——写回等于把密钥塞进仓库（AGENTS.md §5 禁令 6）。
AES_KEY=$(python3 -c 'import secrets;print(secrets.token_hex(32))')

run_container() {
    local name="$1" profile="$2" publish="$3" healthcmd="$4"
    local args=(-d --name "$name" --network "$NETWORK"
        -e "DIEWEI_DB_URL=jdbc:postgresql://$PG_HOST:5432/$DB_NAME"
        -e "DIEWEI_DB_USER=$DB_USER" -e "DIEWEI_DB_PASSWORD=$DB_PASSWORD"
        -e "DIEWEI_REDIS_HOST=$REDIS_HOSTC" -e "DIEWEI_REDIS_PORT=6379"
        -e "DIEWEI_REDIS_PASSWORD=$REDIS_PASSWORD"
        -e "DIEWEI_JWT_USER_SECRET=$JWT_USER_SECRET"
        -e "DIEWEI_JWT_ADMIN_SECRET=$JWT_ADMIN_SECRET"
        -e "DIEWEI_FLYWAY_ENABLED=false"
        -e "S3_ENDPOINT=http://diewei-minio:9000"
        -e "S3_ACCESS_KEY=$S3_ACCESS_KEY" -e "S3_SECRET_KEY=$S3_SECRET_KEY"
        -e "AES_MASTER_KEY=$AES_KEY"
        -e "DIEWEI_WORKER_NAME=$name"
        --restart no)
    [ -n "$publish" ] && args+=(-p "127.0.0.1:$publish:8080")
    [ -n "$healthcmd" ] && args+=(--health-cmd "$healthcmd" --health-interval 15s
        --health-timeout 5s --health-start-period 40s --health-retries 5)
    docker run "${args[@]}" "$IMAGE" --spring.profiles.active="$profile"
}

wait_healthy() {
    local name="$1" limit="${2:-120}" i=0 status
    while [ "$i" -lt "$limit" ]; do
        status=$(docker inspect -f '{{.State.Health.Status}}' "$name" 2>/dev/null || echo none)
        [ "$status" = "healthy" ] && return 0
        [ "$status" = "unhealthy" ] && return 1
        i=$((i + 1))
        sleep 2
    done
    return 1
}

echo "=== 1/6 镜像构建（含 worker 与 gateway，两处都必须进 jar）==="
if [ "$SKIP_BUILD" -eq 1 ]; then
    echo "  [SKIP] --skip-build"
else
    (cd docker && docker compose -p "$PROJECT" build api) > /tmp/_acp509_build.log 2>&1
    check "docker compose build api" 0 "$?"
    docker image inspect "$IMAGE" >/dev/null 2>&1
    check "镜像存在 $IMAGE" 0 "$?"
fi

echo "=== 2/6 jar 内必须同时有 worker 类与两个 profile 文件 ==="
# 只验「镜像能起」是不够的：jar 里缺 worker 类时，worker 容器会以 api 的
# 身份正常启动、健康检查也过，属于最容易被漏掉的假通过。
#
# 在宿主机上验构建产物而不是在容器里验：运行时镜像基于 JRE，既没有 unzip
# 也没有 jar，为了这一步给镜像装个解压工具是本末倒置。构建产物与镜像里的
# app.jar 是同一个文件（Dockerfile 里 COPY --from=builder），验证等价。
BOOT_JAR=$(ls -1 diewei-server/diewei-boot/target/diewei-boot-*.jar 2>/dev/null | head -1)
if [ -z "$BOOT_JAR" ]; then
    # 宿主机没 package 过时，直接从镜像里的 app.jar 抽（它就是同一个文件）。
    # 运行时镜像没有 unzip，但 docker cp 到宿主机后 python3 zipfile 能读。
    TMPJAR=$(mktemp /tmp/acp509-jar-XXXXXX.jar)
    docker cp "$(docker create "$IMAGE"):/app/app.jar" "$TMPJAR" >/dev/null 2>&1
    BOOT_JAR="$TMPJAR"
    FROM_IMAGE=1
fi
    # jar 是 zip：直接读中央目录，不依赖 unzip 是否安装。
    #
    # worker 的类不在 BOOT-INF/classes 下，而在嵌套的
    # BOOT-INF/lib/diewei-worker-1.0.0-SNAPSHOT.jar 里——多模块工程每个模块
    # 打成独立 jar，boot 模块只含启动类与 resources。所以必须把嵌套 jar 也
    # 展开来数，否则「jar 里有 worker 类」这条永远为 0（实测踩过）。
    JAR_HITS=$(python3 - "$BOOT_JAR" <<'PY'
import io, sys, zipfile
top = zipfile.ZipFile(sys.argv[1])
names = top.namelist()
profiles = [n for n in names if n.endswith("application-api.yml")
            or n.endswith("application-worker.yml")]
worker = []
for n in names:
    if n.startswith("BOOT-INF/lib/diewei-worker-") and n.endswith(".jar"):
        inner = zipfile.ZipFile(io.BytesIO(top.read(n)))
        worker = [m for m in inner.namelist()
                  if m.startswith("com/diewei/worker/") and m.endswith(".class")]
print("%d/%d" % (len(worker), len(profiles)))
PY
)
    check "jar 内有 worker 类(>=5 个)" 1 \
        "$(echo "$JAR_HITS" | awk -F'/' '{print ($1>=5)?1:0}')"
    check "jar 内有两个 profile 文件" 2 "$(echo "$JAR_HITS" | awk -F'/' '{print $2}')"
    [ "${FROM_IMAGE:-0}" = "1" ] && rm -f "$TMPJAR"

echo "=== 3/6 api 容器启动并 healthy ==="
docker rm -f "$API_NAME" >/dev/null 2>&1
run_container "$API_NAME" api "$API_PORT" "" >/dev/null
sleep 1
wait_healthy "$API_NAME" 150
check "api 容器 healthy" 0 "$?"
check "api 激活 api profile" 1 \
    "$(docker logs "$API_NAME" 2>&1 | grep -c 'profile is active: "api"')"
check "api 健康端点 200" 200 \
    "$(curl -s -o /dev/null -w '%{http_code}' "http://127.0.0.1:$API_PORT/actuator/health")"
check "api 未登录访问受保护接口 401" 401 \
    "$(curl -s -o /dev/null -w '%{http_code}' "http://127.0.0.1:$API_PORT/api/v1/agents")"

echo "=== 4/6 worker 容器启动、不监听业务端口、心跳章可读 ==="
docker rm -f "$WORKER_NAME" >/dev/null 2>&1
HC='test -f /tmp/diewei-worker.alive && last=$(cat /tmp/diewei-worker.alive) && now=$(date +%s000) && test $((now - last)) -lt 120000'
run_container "$WORKER_NAME" worker "" "$HC" >/dev/null
sleep 1
wait_healthy "$WORKER_NAME" 150
check "worker 容器 healthy" 0 "$?"
check "worker 激活 worker profile" 1 \
    "$(docker logs "$WORKER_NAME" 2>&1 | grep -c 'profile is active: "worker"')"
check "worker 消费循环 21 个" 1 \
    "$(docker logs "$WORKER_NAME" 2>&1 | grep -c '共 21 个（含心跳）')"
# 只允许 Docker 内建 DNS（127.0.0.11）的监听，8080(1F90) 一旦出现即为错配。
check "worker 未监听 8080" 0 \
    "$(docker exec "$WORKER_NAME" sh -c 'grep -c ":1F90 " /proc/net/tcp /proc/net/tcp6 2>/dev/null | awk -F: "{s+=\$2} END {print s+0}"' 2>/dev/null || echo 0)"
check "worker 心跳文件可读" 1 \
    "$(docker exec "$WORKER_NAME" sh -c 'test -f /tmp/diewei-worker.alive && echo 1 || echo 0' 2>/dev/null)"

echo "=== 5/6 worker 日志里不能有「假故障」==="
# 这条是实测踩出来的：默认 spring.data.redis.timeout=3000ms 小于 block-ms 2000ms
# 的阻塞读 + 抖动余量，10 个循环会同时报 RedisCommandTimeoutException，
# 容器仍 healthy —— 属于「看起来一切正常」的静默故障。
sleep 40
check "无 Redis 命令超时" 0 "$(docker logs "$WORKER_NAME" 2>&1 | grep -c 'RedisCommandTimeoutException')"
check "无消费循环异常" 0 "$(docker logs "$WORKER_NAME" 2>&1 | grep -c '消费循环异常')"

echo "=== 6/6 端到端：塞一条 GROWTH_REFRESH 必须被消费并 ack ==="
RPSQL() { docker exec "$PG_HOST" psql -U "$DB_USER" -d "$DB_NAME" -t -A -c "$1"; }
RREDIS() { docker exec "$REDIS_HOSTC" redis-cli -a "$REDIS_PASSWORD" --no-auth-warning "$@"; }

read -r AID TID <<<"$(RPSQL "SELECT agent_id, tenant_id FROM agent_growth_profile
    ORDER BY interaction_count DESC, agent_id LIMIT 1" | tr '|' ' ')"
check "库里有可用 agent" ok "$([ -n "${AID:-}" ] && echo ok || echo none)"

if [ -n "${AID:-}" ]; then
    EXPECT=$(RPSQL "SELECT (SELECT count(*) FROM message WHERE tenant_id=$TID AND agent_id=$AID
        AND role='ASSISTANT' AND status='COMPLETED' AND deleted_at IS NULL) || '|' ||
        (SELECT count(*) FROM agent_memory WHERE tenant_id=$TID AND agent_id=$AID
        AND fact_status='ACTIVE' AND deleted_at IS NULL) || '|' ||
        (SELECT count(*) FROM knowledge_document d JOIN knowledge_space s
        ON s.id=d.space_id AND s.tenant_id=d.tenant_id WHERE d.tenant_id=$TID
        AND s.agent_id=$AID AND d.status='READY' AND d.deleted_at IS NULL AND s.deleted_at IS NULL)")
    # 先写成脏值：不脏就分不清「任务真跑了」还是「本来就是对的」
    RPSQL "UPDATE agent_growth_profile SET interaction_count=999, memory_count=999,
        knowledge_doc_count=999, last_updated_at=NULL, familiar_topics='[]'::jsonb
        WHERE agent_id=$AID" >/dev/null
    RREDIS XADD stream:agent:growth '*' jobType GROWTH_REFRESH recordId "$AID" \
        tenantId "$TID" agentId "$AID" >/dev/null
    GOT=""
    for _ in $(seq 1 30); do
        sleep 1
        GOT=$(RPSQL "SELECT interaction_count || '|' || memory_count || '|' ||
            knowledge_doc_count FROM agent_growth_profile WHERE agent_id=$AID")
        [ "$GOT" = "$EXPECT" ] && break
    done
    check "worker 落库计数正确(期望 $EXPECT)" "$EXPECT" "$GOT"
    check "消息已 ack(无 pending)" 0 \
        "$(RREDIS XPENDING stream:agent:growth diewei-worker 2>/dev/null | head -1 | tr -d ' ')"
fi

echo
echo "==================== 结果 PASS=$pass FAIL=$fail ===================="
[ "$fail" -eq 0 ] && echo "AC_P5_09_PASSED" || echo "AC_P5_09_FAILED"
exit $([ "$fail" -eq 0 ] && echo 0 || echo 1)
