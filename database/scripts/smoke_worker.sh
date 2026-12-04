#!/usr/bin/env bash
# 阶段 6 第 6 批 · worker 异步链路端到端验证。
#
# 冒烟 smoke_memory.sh 只验到「任务落库 + XADD 投递」为止，那是**投递**证据，
# 不是**执行**证据：入队成功但 handler 没注册、分派不到、或者 claim 失败时，
# 接口全绿而记忆永远不会被抽取/删除。本脚本把 worker 真起起来，用库里的
# 状态迁移（PENDING → RUNNING → SUCCEEDED）与业务副作用（记忆真的消失）作判据。
#
# 依赖：api 与 worker 共用同一个 fat jar，靠 profile 区分。
set -uo pipefail
PORT=18099
BASE="http://127.0.0.1:$PORT"
API_LOG=/tmp/_worker_e2e_api.log
WORKER_LOG=/tmp/_worker_e2e_worker.log
cd /home/wangchong/projects/diewei/diewei-server || exit 1

pass=0; fail=0
check() { # name expected actual
  if [ "$2" = "$3" ]; then echo "PASS  $1  ($3)"; pass=$((pass+1));
  else echo "FAIL  $1  期望 $2 实际 $3"; fail=$((fail+1)); fi
}
check_true() { # name actual
  if [ "$2" = "True" ]; then echo "PASS  $1  ($2)"; pass=$((pass+1));
  else echo "FAIL  $1  期望 True 实际 $2"; fail=$((fail+1)); fi
}
jget() { python3 -c "
import sys,json
d=json.load(sys.stdin)
try:
    print(d$1)
except (KeyError, IndexError, TypeError):
    print('None')
" 2>/dev/null; }
psql() { docker exec diewei-postgres psql -U diewei -d diewei -t -A -c "$1" 2>/dev/null | head -1; }

ENV_FILE=/home/wangchong/projects/diewei/docker/.env
DB_PASSWORD=$(grep -E '^DB_PASSWORD=' "$ENV_FILE" | cut -d= -f2-)
REDIS_PASSWORD=$(grep -E '^REDIS_PASSWORD=' "$ENV_FILE" | cut -d= -f2-)
JWT_USER_SECRET=$(grep -E '^JWT_USER_SECRET=' "$ENV_FILE" | cut -d= -f2-)
JWT_ADMIN_SECRET=$(grep -E '^JWT_ADMIN_SECRET=' "$ENV_FILE" | cut -d= -f2-)
AES_MASTER_KEY=$(grep -E '^AES_MASTER_KEY=' "$ENV_FILE" | cut -d= -f2-)
export DIEWEI_DB_PASSWORD="$DB_PASSWORD"
export DIEWEI_REDIS_PORT=6380
export DIEWEI_REDIS_PASSWORD="$REDIS_PASSWORD"
export DIEWEI_JWT_USER_SECRET="$JWT_USER_SECRET"
export DIEWEI_JWT_ADMIN_SECRET="$JWT_ADMIN_SECRET"
export AES_MASTER_KEY="$AES_MASTER_KEY"

REDIS() { docker exec diewei-redis redis-cli -a "$REDIS_PASSWORD" --no-auth-warning "$@" 2>/dev/null; }

stop_port() {
  local p="$1"
  for _ in $(seq 1 20); do
    ss -lnt "sport = :$p" 2>/dev/null | grep -q LISTEN || return 0
    ss -lntp "sport = :$p" 2>/dev/null | grep -oP 'pid=\K[0-9]+' | head -1 | xargs -r kill 2>/dev/null
    sleep 1
  done
  ss -lntp "sport = :$p" 2>/dev/null | grep -oP 'pid=\K[0-9]+' | head -1 | xargs -r kill -9 2>/dev/null
  sleep 1
}

echo "=== 0 清限流键与队列残留 ==="
REDIS --scan --pattern 'diewei:rl:*' | while read -r k; do
  [ -n "$k" ] && REDIS DEL "$k" >/dev/null
done
REDIS --scan --pattern 'diewei:memory:embed:cooldown:*' | while read -r k; do
  [ -n "$k" ] && REDIS DEL "$k" >/dev/null
done
for s in diewei:queue:jobs diewei:queue:jobs:dlq stream:memory:extract stream:memory:embed; do
  REDIS DEL "$s" >/dev/null
done
echo ok

JAR=diewei-boot/target/diewei-boot-1.0.0-SNAPSHOT.jar
[ -f "$JAR" ] || { echo "FATAL: 缺 jar，先 mvn package"; exit 1; }

echo "=== 1 起 api ==="
stop_port $PORT
rm -f "$API_LOG"
java -jar "$JAR" --spring.profiles.active=api --server.port=$PORT > "$API_LOG" 2>&1 &
APIPID=$!
READY=0
for _ in $(seq 1 120); do
  grep -q "Started DieweiApplication" "$API_LOG" 2>/dev/null && { READY=1; break; }
  kill -0 $APIPID 2>/dev/null || break
  sleep 1
done
if [ "$READY" != "1" ]; then echo "FATAL: api 未起来"; tail -60 "$API_LOG"; exit 1; fi
echo "api ready (pid=$APIPID)"

echo "=== 2 起 worker ==="
rm -f "$WORKER_LOG"
java -jar "$JAR" --spring.profiles.active=worker > "$WORKER_LOG" 2>&1 &
WORKERPID=$!
WREADY=0
for _ in $(seq 1 120); do
  # worker 不监听端口，只能用「心跳文件 + 日志 started」判就绪
  if grep -q "Started DieweiApplication" "$WORKER_LOG" 2>/dev/null; then WREADY=1; break; fi
  kill -0 $WORKERPID 2>/dev/null || break
  sleep 1
done
if [ "$WREADY" != "1" ]; then echo "FATAL: worker 未起来"; tail -60 "$WORKER_LOG"; kill $APIPID 2>/dev/null; exit 1; fi
sleep 5
check_true "worker 进程存活" "$(kill -0 $WORKERPID 2>/dev/null && echo True || echo False)"
# 注意：只能数「已注册处理器」那一行里的枚举名。
# 数类名（MemoryExtractJobHandler…）永远是 0——日志里打的是 jobType 而不是类名，
# 这个断言第一版就因此假失败。
check "分派器注册了 MEMORY_EXTRACT" "1" \
  "$(grep -c '已注册处理器.*MEMORY_EXTRACT' "$WORKER_LOG" 2>/dev/null | head -1)"
check "分派器注册了 EMBEDDING" "1" \
  "$(grep -c '已注册处理器.*EMBEDDING' "$WORKER_LOG" 2>/dev/null | head -1)"
check "分派器注册了 DELETION" "1" \
  "$(grep -c '已注册处理器.*DELETION' "$WORKER_LOG" 2>/dev/null | head -1)"
# `grep -c no-match` 输出 "0" 并返回 1，`|| echo 0` 会再补一个 0，
# 让实际值变成两行的 "0\n0" 而断言失败。必须 `| head -1` 截断。
check "worker 分派器无重复 jobType 报错" "0" \
  "$(grep -c '被两个处理器重复声明' "$WORKER_LOG" 2>/dev/null | head -1)"
# 关键回归护栏：api 实例绝不能起消费循环（否则与 worker 抢同一条 Stream）。
check "api 实例未启动 worker 消费循环" "0" \
  "$(grep -c '消费循环已全部启动' "$API_LOG" 2>/dev/null | head -1)"

trap 'kill $APIPID $WORKERPID 2>/dev/null' EXIT

echo "=== 3 准备账号 / Agent / 会话 ==="
EMAIL="wk$(date +%s)@example.com"
PW="WorkerPass12345"
curl -s -X POST "$BASE/api/v1/auth/register" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"displayName\":\"worker验证\",\"platform\":\"WEB\"}" >/dev/null
psql "UPDATE app_user SET email_verified = TRUE WHERE email_normalized = lower('$EMAIL')" >/dev/null
BODY=$(curl -s -X POST "$BASE/api/v1/auth/login" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"deviceId\":\"workerdev000001\",\"platform\":\"WEB\"}")
ACC=$(echo "$BODY" | jget '["data"]["accessToken"]')
AUTH="Authorization: Bearer $ACC"
check_true "登录拿到 token" "$([ -n "$ACC" ] && [ "$ACC" != "None" ] && echo True || echo False)"
UID_=$(psql "SELECT id FROM app_user WHERE email_normalized = lower('$EMAIL')")
TID=$(psql "SELECT tenant_id FROM app_user WHERE id = $UID_")

BODY=$(curl -s -X POST "$BASE/api/v1/agents" -H "$AUTH" -H 'Content-Type: application/json' \
  -d '{"name":"worker验证助手","identityText":"你是用于验证异步链路的测试助手，回答尽量短。"}')
AGENT_ID=$(echo "$BODY" | jget '["data"]["id"]')
check_true "建 Agent" "$([ -n "$AGENT_ID" ] && [ "$AGENT_ID" != "None" ] && echo True || echo False)"
BODY=$(curl -s -X POST "$BASE/api/v1/conversations" -H "$AUTH" -H 'Content-Type: application/json' \
  -d "{\"agentId\":$AGENT_ID,\"title\":\"worker 链路\"}")
CONV_ID=$(echo "$BODY" | jget '["data"]["id"]')
check_true "建会话" "$([ -n "$CONV_ID" ] && [ "$CONV_ID" != "None" ] && echo True || echo False)"

echo "=== 4 一轮真实对话 → 应入队 MEMORY_EXTRACT 且被 worker 消费 ==="
BODY=$(curl -s -m 90 -X POST "$BASE/api/v1/conversations/$CONV_ID/messages" -H "$AUTH" \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: worker-e2e-0001' \
  -d '{"content":"我叫王重，住在杭州，每天早上六点跑步，喜欢喝不加糖的美式咖啡。","stream":false}')
ASST_ID=$(echo "$BODY" | jget '["data"]["assistantMessageId"]')
check "对话成功" "0" "$(echo "$BODY" | jget '["code"]')"
check "入库 async_job 有 MEMORY_EXTRACT 行" "1" \
  "$(psql "SELECT count(*) FROM async_job WHERE tenant_id=$TID AND job_type='MEMORY_EXTRACT' AND dedup_key='memory-extract:$ASST_ID'")"
check "XADD 投递到 stream:memory:extract" "True" \
  "$(REDIS EXISTS stream:memory:extract >/dev/null 2>&1 && echo True || echo False)"

# 等 worker 消费：正常 3~20 秒（要真调一次上游抽取）
JOB_STATE=""
for _ in $(seq 1 60); do
  JOB_STATE=$(psql "SELECT status FROM async_job WHERE tenant_id=$TID AND job_type='MEMORY_EXTRACT' AND dedup_key='memory-extract:$ASST_ID'")
  case "$JOB_STATE" in SUCCEEDED|FAILED|DEAD_LETTER) break;; esac
  sleep 2
done
check "MEMORY_EXTRACT 任务被 worker 收尾（不再 PENDING）" "True" \
  "$([ "$JOB_STATE" != "PENDING" ] && [ "$JOB_STATE" != "RUNNING" ] && [ -n "$JOB_STATE" ] && echo True || echo False)"
echo "  任务终态=$JOB_STATE"
check "worker 消费后 PEL 已清（真 ACK 了）" "0" \
  "$(REDIS XPENDING stream:memory:extract diewei-worker 2>/dev/null | head -1 | tr -d ' ')"

echo "=== 5 抽取产物落库（MEMORY_EXTRACT 的 Notably 验收点）==="
MEM_TOTAL=$(psql "SELECT count(*) FROM agent_memory WHERE tenant_id=$TID AND agent_id=$AGENT_ID AND source_type='MESSAGE'")
echo "  抽取出的记忆条数=$MEM_TOTAL"
check_true "抽取出了记忆（0 条说明 prompt 或解析坏了）" "$([ "${MEM_TOTAL:-0}" -ge 1 ] && echo True || echo False)"
check "每条抽取记忆都有来源行（可追溯）" "0" \
  "$(psql "SELECT count(*) FROM agent_memory m WHERE m.tenant_id=$TID AND m.agent_id=$AGENT_ID AND m.source_type='MESSAGE' AND m.deleted_at IS NULL AND NOT EXISTS (SELECT 1 FROM memory_source s WHERE s.memory_id=m.id)")"
check "抽取写了 CREATE 版本快照" "True" \
  "$([ "$(psql "SELECT count(*) FROM memory_version v JOIN agent_memory m ON m.id=v.memory_id WHERE m.tenant_id=$TID AND m.agent_id=$AGENT_ID AND v.change_type='CREATE'")" -ge 1 ] && echo True || echo False)"
# 死信里只该有「这个环境注定失败」的 EMBEDDING（无 embeddings 上游 → 1509），
# 不该有抽取。原断言直接数 DLQ 长度，把 EMBEDDING 的死信也算进来，
# 于是「记忆抽取一切正常」的轮次照样红。按 failedJobType 精确过滤。
check "抽取失败没有进死信" "0" \
  "$(REDIS XRANGE diewei:queue:jobs:dlq - + 2>/dev/null \
      | grep -A1 '^failedJobType$' | grep -c '^MEMORY_EXTRACT$')"

echo "=== 6 删除任务 → worker 真删（接口只是排队，副作用在 worker）==="
BODY=$(curl -s -X POST "$BASE/api/v1/agents/$AGENT_ID/memories" -H "$AUTH" \
  -H 'Content-Type: application/json' \
  -d "{\"agentId\":$AGENT_ID,\"memoryType\":\"IMPORTANT_FACT\",\"memoryContent\":\"待删除的记忆：用户有一只猫叫年糕\",\"isSensitive\":false}")
DEL_MEM=$(echo "$BODY" | jget '["data"]["id"]')
check_true "建待删记忆" "$([ -n "$DEL_MEM" ] && [ "$DEL_MEM" != "None" ] && echo True || echo False)"
BODY=$(curl -s -w '\n%{http_code}' -X DELETE "$BASE/api/v1/memories/$DEL_MEM" -H "$AUTH")
DCODE=$(echo "$BODY" | tail -1)
DTOP=$(echo "$BODY" | sed '$d' | jget '["data"]["id"]')
check "删除返回 200 + 任务 id" "200" "$DCODE"
check_true "返回 Dele任务 DTO" "$([ -n "$DTOP" ] && [ "$DTOP" != "None" ] && echo True || echo False)"
# 原断言是「删除瞬间记忆还在」，验证「接口只排队、副作用在 worker」。
# 这条在本地必然失败：worker 与 api 同机，XADD 到消费完成只要几十毫秒，
# curl 拿到响应时记忆往往已经删掉了。断言一个**设计上不保证的时序**，
# 只会得到随机红绿（改完 afterCommit 后它从「侥幸绿」变成稳定红）。
# 换成确定性判据：删除走了队列（有对应的 async_job 行），
# 加上后面「worker 真把记忆软删了」就足以证明副作用不在 api 进程里。
check "删除走了异步队列（不是 api 同步删）" "1" \
  "$(psql "SELECT count(*) FROM async_job WHERE job_type='DELETION' AND dedup_key='memory-deletion:$DTOP'")"

TASK_STATE=""
for _ in $(seq 1 45); do
  TASK_STATE=$(psql "SELECT status FROM memory_deletion_task WHERE id=$DTOP")
  case "$TASK_STATE" in SUCCEEDED|FAILED|CANCELLED) break;; esac
  sleep 2
done
check "删除任务终态=SUCCEEDED" "SUCCEEDED" "$TASK_STATE"
check "worker 真把记忆软删了" "1" \
  "$(psql "SELECT count(*) FROM agent_memory WHERE id=$DEL_MEM AND fact_status='DELETED' AND deleted_at IS NOT NULL")"
check "deletedMemoryCount=1" "1" \
  "$(psql "SELECT deleted_memory_count FROM memory_deletion_task WHERE id=$DTOP")"
check "来源行也跟着软删（孤儿来源会泄露已删内容）" "0" \
  "$(psql "SELECT count(*) FROM memory_source WHERE memory_id=$DEL_MEM AND deleted_at IS NULL")"
check "对应的 async_job 也收尾了（两张表状态机同步）" "0" \
  "$(psql "SELECT count(*) FROM async_job WHERE job_type='DELETION' AND dedup_key='memory-deletion:$DTOP' AND status IN ('PENDING','RUNNING')")"

echo "=== 7 向量化 handler 在无 embedding 上游时不得卡死 ==="
EMB_STATE=$(psql "SELECT status FROM async_job WHERE tenant_id=$TID AND job_type='EMBEDDING' ORDER BY id DESC LIMIT 1")
echo "  EMBEDDING 任务终态=$EMB_STATE"
check "EMBEDDING 任务不是 PENDING（要么成功要么明确失败）" "True" \
  "$([ "$EMB_STATE" != "PENDING" ] && [ "$EMB_STATE" != "RUNNING" ] && [ -n "$EMB_STATE" ] && echo True || echo False)"
check "EMBEDDING 失败已用尽重试（attempts 到上限，证明重投路径真的跑了）" "3" \
  "$(psql "SELECT attempts FROM async_job WHERE tenant_id=$TID AND job_type='EMBEDDING' ORDER BY id DESC LIMIT 1")"
check_true "worker 没有因为向量化失败而整体退出" "$(kill -0 $WORKERPID 2>/dev/null && echo True || echo False)"

echo "=== 8 worker 日志无异常残留 ==="
# 「日志里一条 ERROR 都不能有」是错的：本环境没有 embedding 上游，
# EMBEDDING 任务必然 1509 失败并重试到上限，那 3 条 ERROR 是**预期**的，
# 而且正是重投路径生效的证据。真正要钉的是「除了这个已知失败，没有别的 ERROR」。
UNEXPECTED_ERROR=$(grep ' ERROR ' "$WORKER_LOG" 2>/dev/null | grep -v 'jobType=EMBEDDING' | wc -l | tr -d ' ')
check "worker 日志无预期外的 ERROR（EMBEDDING 1509 除外）" "0" "${UNEXPECTED_ERROR:-0}"
check "worker 无 UnsupportedJobType" "0" \
  "$(grep -c 'UnsupportedJobType' "$WORKER_LOG" 2>/dev/null | head -1)"
echo "--- worker 日志尾部 ---"
tail -5 "$WORKER_LOG"

echo
echo "==== 结果 PASS=$pass FAIL=$fail ===="
[ "$fail" -eq 0 ] || exit 1
