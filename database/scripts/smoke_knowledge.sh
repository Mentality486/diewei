#!/usr/bin/env bash
# 知识库冒烟（阶段 6 第 7 批：知识空间 4 + 文档 6 + 检索 1 = 11 个端点，
# 外加异步解析/切块/向量化链路与 V11 迁移）。
#
# 与其他冒烟脚本一致用 18099，自带账号准备（注册 → SQL 置 email_verified → 登录）。
#
# 【本脚本会真的打对象存储】——MinIO 在 127.0.0.1:9000（docker compose），
# 预签名 URL 由后端签发、由本脚本用 curl PUT 上去。这验证的是「签发出来的
# URL 真的能写进桶」，而不是「接口返了个字符串」。只断言 HTTP 200 等于只验了
# 序列化，签名算法写错、路径风格选错、bucket 写错都会绿。
#
# 【向量化在本环境无法真跑】——3425 网关没有 embedding 模型
# （/v1/embeddings 对 text-embedding-3-small 返 404、对对话模型返 500
#  11351:embedding model not found），因此 EMBEDDING 任务预期失败、
# search 预期返回 1509。断言的是「失败被正确报成可重试的 1509 而不是 500」，
# 以及「解析与切块本身跑通了（chunk 行真的写进来了）」。
#
# 【解析走真实库】——.md/.txt 用 UTF-8 直读，PDF 用 PDFBox 2.0.4，DOCX 用 POI。
# 本脚本用 .md 覆盖成功路径，用「扩展名合法但内容不是 PDF」的假 pdf 覆盖
# 失败路径（验证 PARSE_FAILED 与脱敏摘要，而不是让任务静默成功）。
set -uo pipefail
PORT=18099
BASE="http://127.0.0.1:$PORT"
API_LOG=/tmp/_knowledge_api.log
WORKER_LOG=/tmp/_knowledge_worker.log
S3="http://127.0.0.1:9000"
cd /home/wangchong/projects/diewei/diewei-server || exit 1
JAR=diewei-boot/target/diewei-boot-1.0.0-SNAPSHOT.jar
[ -f "$JAR" ] || { echo "FATAL: 缺 jar，先 mvn package"; exit 1; }

stop_port() {
  local p=$1
  for _ in $(seq 1 30); do
    ss -lnt "sport = :$p" 2>/dev/null | grep -q LISTEN || break
    sleep 1
  done
  if ss -lnt "sport = :$p" 2>/dev/null | grep -q LISTEN; then
    echo "FATAL: 端口 $p 已被占用（已等待 30 秒）"
    exit 1
  fi
}
pkill -f 'diewei-boot-1.0.0-SNAPSHOT.jar' 2>/dev/null
sleep 2
stop_port $PORT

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
# 对象存储：与 application.yml 的缺省值一致，这里显式写出来是为了
# 「冒烟跑在哪个桶上」不依赖 yml 的当前内容。
export DIEWEI_S3_ENDPOINT="$S3"
export DIEWEI_S3_BUCKET=diewei

# 清限流键：knowledge.upload 是 30 次/小时/用户，本脚本 presign 十几次，
# 连跑两轮不清键会被 429 挡住，表现得像「业务全错」。
docker exec diewei-redis redis-cli -a "$REDIS_PASSWORD" --no-auth-warning \
  --scan --pattern 'diewei:rl:*' 2>/dev/null | while read -r k; do
  [ -z "$k" ] && continue
  docker exec diewei-redis redis-cli -a "$REDIS_PASSWORD" --no-auth-warning DEL "$k" >/dev/null 2>&1
done

pass=0; fail=0
check() { # name expected actual
  if [ "$2" = "$3" ]; then echo "PASS  $1  ($3)"; pass=$((pass+1));
  else echo "FAIL  $1  期望 $2 实际 $3"; fail=$((fail+1)); fi
}
check_true() { check "$1" "True" "$([ "$2" = "True" ] && echo True || echo False)"; }
jget() { python3 -c "
import sys,json
d=json.load(sys.stdin)
try:
    print(d$1)
except (KeyError, IndexError, TypeError):
    print('None')
" 2>/dev/null; }
jlen() { python3 -c "import sys,json;print(len(json.load(sys.stdin)$1))" 2>/dev/null; }
# head -1 必需：psql -t -A -c 在 INSERT/UPDATE 后还会打印命令标签，
# $( ) 会把两行都吃掉，拼进下一条 SQL 就是语法错。
psql() { docker exec diewei-postgres psql -U diewei -d diewei -t -A -c "$1" 2>/dev/null | head -1; }

echo "=== 1 起 api ==="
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
check "对象存储已装配" "1" \
  "$(grep -c '对象存储已装配' "$API_LOG" 2>/dev/null | head -1)"
# 迁移是否生效要看库，不能看日志：V11 只在「第一次执行」时打 V11 OK，
# 之后的每次启动 Flyway 只做 validate，日志里不会再有那行。
# 断言日志等于「只在干净库上绿」，第二次跑就假失败。
check "V11 迁移已生效（knowledge_document.object_key 列存在）" "1" \
  "$(psql "SELECT count(*) FROM information_schema.columns WHERE table_name='knowledge_document' AND column_name='object_key'" | tr -d ' ')"
check "V11 唯一索引存在" "1" \
  "$(psql "SELECT count(*) FROM pg_indexes WHERE tablename='knowledge_document' AND indexname='ux_knowledge_doc_object_key'" | tr -d ' ')"

echo "=== 2 起 worker ==="
rm -f "$WORKER_LOG"
java -jar "$JAR" --spring.profiles.active=worker > "$WORKER_LOG" 2>&1 &
WORKERPID=$!
WREADY=0
for _ in $(seq 1 120); do
  grep -q "Started DieweiApplication" "$WORKER_LOG" 2>/dev/null && { WREADY=1; break; }
  kill -0 $WORKERPID 2>/dev/null || break
  sleep 1
done
if [ "$WREADY" != "1" ]; then echo "FATAL: worker 未起来"; tail -60 "$WORKER_LOG"; kill $APIPID 2>/dev/null; exit 1; fi
sleep 5
trap 'kill $APIPID $WORKERPID 2>/dev/null' EXIT
check "分派器注册了 DOCUMENT_PARSE" "1" \
  "$(grep -c '已注册处理器.*DOCUMENT_PARSE' "$WORKER_LOG" 2>/dev/null | head -1)"
check "分派器注册了 MEDIA_CLEANUP" "1" \
  "$(grep -c '已注册处理器.*MEDIA_CLEANUP' "$WORKER_LOG" 2>/dev/null | head -1)"

echo "=== 3 准备账号与 Agent ==="
STAMP=$(date +%s)
EMAIL="kb${STAMP}@example.com"
PW="KbPass123456"
curl -s -X POST "$BASE/api/v1/auth/register" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"displayName\":\"知识库冒烟\",\"platform\":\"WEB\"}" >/dev/null
psql "UPDATE app_user SET email_verified = TRUE WHERE email_normalized = lower('$EMAIL')" >/dev/null
BODY=$(curl -s -X POST "$BASE/api/v1/auth/login" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"deviceId\":\"kbdevice00000001\",\"platform\":\"WEB\"}")
ACC=$(echo "$BODY" | jget '["data"]["accessToken"]')
check "登录拿到 token" "True" "$([ -n "$ACC" ] && echo True || echo False)"
AUTH="Authorization: Bearer $ACC"
UID_=$(psql "SELECT id FROM app_user WHERE email_normalized = lower('$EMAIL')" | tr -d ' ')
TID=$(psql "SELECT tenant_id FROM app_user WHERE id = $UID_" | tr -d ' ')

BODY=$(curl -s -X POST "$BASE/api/v1/agents" -H "$AUTH" -H 'Content-Type: application/json' \
  -d '{"name":"知识库冒烟助手","identityText":"你是用于验证知识库链路的测试助手。"}')
AGENT_ID=$(echo "$BODY" | jget '["data"]["id"]')
check "建 Agent" "True" "$([ -n "$AGENT_ID" ] && [ "$AGENT_ID" != "None" ] && echo True || echo False)"

echo "=== 4 知识空间列表：初始为空 ==="
BODY=$(curl -s "$BASE/api/v1/knowledge/spaces?agentId=$AGENT_ID" -H "$AUTH")
check "列表 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "列表 0 条" "0" "$(echo "$BODY" | jlen '["data"]["items"]')"

echo "=== 5 创建知识空间：201 + 计数为 0 ==="
BODY=$(curl -s -w '\n%{http_code}' -X POST "$BASE/api/v1/knowledge/spaces" -H "$AUTH" \
  -H 'Content-Type: application/json' \
  -d "{\"agentId\":$AGENT_ID,\"name\":\"产品手册\",\"description\":\"冒烟用的知识空间\"}")
CODE=$(echo "$BODY" | tail -1)
JSON=$(echo "$BODY" | sed '$d')
SPACE_ID=$(echo "$JSON" | jget '["data"]["id"]')
check "创建空间 201" "201" "$CODE"
check "空间状态 ACTIVE" "ACTIVE" "$(echo "$JSON" | jget '["data"]["status"]')"
check "docCount=0" "0" "$(echo "$JSON" | jget '["data"]["docCount"]')"
check "chunkCount=0" "0" "$(echo "$JSON" | jget '["data"]["chunkCount"]')"
check "totalBytes=0" "0" "$(echo "$JSON" | jget '["data"]["totalBytes"]')"

echo "=== 6 同名空间（库上唯一索引）要给人话错误而不是 500 ==="
BODY=$(curl -s -X POST "$BASE/api/v1/knowledge/spaces" -H "$AUTH" \
  -H 'Content-Type: application/json' \
  -d "{\"agentId\":$AGENT_ID,\"name\":\"产品手册\",\"description\":\"重名\"}")
check "同名空间 1001" "1001" "$(echo "$BODY" | jget '["code"]')"
check_true "同名空间提示里带名字" \
  "$(echo "$BODY" | python3 -c "
import sys,json
m=(json.load(sys.stdin).get('message') or '')
print('True' if '产品手册' in m else 'False')
" 2>/dev/null)"

echo "=== 7 越权：别人的 agentId / spaceId 一律 404 或 1202（不泄露存在性）==="
check "别的 agentId 1202" "1202" \
  "$(curl -s -X POST "$BASE/api/v1/knowledge/spaces" -H "$AUTH" \
     -H 'Content-Type: application/json' \
     -d '{"agentId":99999999,"name":"越权空间"}' | jget '["code"]')"
check "不存在的空间 1501" "1501" \
  "$(curl -s "$BASE/api/v1/knowledge/spaces/99999999" -H "$AUTH" | jget '["code"]')"

echo "=== 8 presign 拒非法类型 / 超大文件（1503 / 1504）==="
check "exe 扩展名 1503" "1503" \
  "$(curl -s -X POST "$BASE/api/v1/knowledge/documents/presign" -H "$AUTH" \
     -H 'Content-Type: application/json' \
     -d "{\"spaceId\":$SPACE_ID,\"fileName\":\"virus.exe\",\"size\":1024,\"mime\":\"application/octet-stream\"}" \
     | jget '["code"]')"
check "25MB 的 pdf 1504" "1504" \
  "$(curl -s -X POST "$BASE/api/v1/knowledge/documents/presign" -H "$AUTH" \
     -H 'Content-Type: application/json' \
     -d "{\"spaceId\":$SPACE_ID,\"fileName\":\"big.pdf\",\"size\":26214400,\"mime\":\"application/pdf\"}" \
     | jget '["code"]')"
check "sha256 长度不对 1001" "1001" \
  "$(curl -s -X POST "$BASE/api/v1/knowledge/documents/presign" -H "$AUTH" \
     -H 'Content-Type: application/json' \
     -d "{\"spaceId\":$SPACE_ID,\"fileName\":\"a.md\",\"size\":10,\"mime\":\"text/markdown\",\"sha256\":\"abc\"}" \
     | jget '["code"]')"

echo "=== 9 presign → 真 PUT 到 MinIO → complete（202 + PENDING_PARSE）==="
# 内容刻意写成中文 + 多段落：切块要按 800 字符 / 120 重叠切，
# 单段短文本切出来只有一块，验证不了边界。
cat > /tmp/_kb_doc.md <<'DOC'
# 迭未产品说明

迭未是一个个人 AI Agent SaaS 平台。每个用户拥有一个有独立身份、人格、
行为规则、长期记忆、用户认知、专属知识库与成长档案的 Agent，
随长期交互持续进化。

## 一、产品定位

核心不是聊天机器人，不是大模型 API 转发工具，不是 Prompt 套壳，
也不是模型聚合器。它的价值在于「同一个助手越用越懂你」这件事本身。

## 二、能力边界

Agent 默认没有任何工具执行权限。它不能执行 Shell、不能跑 Python、
不能 SSH、不能碰宿主机文件系统、没有 Docker Socket。
模型只能「提出」调用请求，执行权归后端。这条红线是产品定义的一部分，
不是实现细节。

## 三、数据与隐私

用户可导出自己的数据，可申请删除。删除有三种粒度：单条记忆、
一段聊天记录、全账号。三种粒度都必须各自级联到摘要、向量、媒体与缓存，
不能只删主表。

## 四、订阅

免费套餐给 100MB 存储与 3 份知识库文档，够体验但不适合长期使用。
Pro 套餐给 2GB 与 50 份文档。

## 五、不做什么

不做娱乐化人格，不做多 Agent 角色扮演平台，不做游戏化拟人。
不引入等级、亲密度、虚拟形象、恋爱设定。文案不卖焦虑，
不使用「最强大脑」「碾压 GPT」这类对比夸张。

## 六、模型网关

平台不自己训练模型，也不假装自己的模型更强。它做的是路由：
同一次对话里，主模型超时或返回错误时自动切到用户配置的备用模型，
并把这次调用记给正确的记账主体——平台备用模型记平台成本，
用户自带密钥记用户额度。这条区分不是财务细节，而是「谁在为这次
失败的重试付钱」的答案，一旦记错，用户会看到自己没用过的额度消失。

## 七、异步任务

所有耗时动作都不在请求线程里做：文档解析、切片向量化、语音转写、
语音合成、记忆抽取、媒体清理。请求线程只负责落一行任务记录并叫醒
工作进程，然后立刻返回 202。这条设计的代价是「用户必须等」，
收益是「一次 20MB 的 PDF 不会拖住整个服务」。
叫醒必须发生在事务提交之后——否则工作进程会读到一行还不存在的记录，
把它当成不认识的任务跳过并确认消费，这行任务就永远停在待处理。

## 八、可观测性

每个请求带一个 requestId，贯穿日志、审计、用量三张表。
出问题时按这个 id 能串出「谁、什么时候、对哪个资源、做了什么」。
审计只记动作与脱敏摘要，不记正文——后台管理员不该能读到用户的
聊天内容与文档原文，这是产品红线而不是权限配置问题。
DOC
DOC_SIZE=$(stat -c %s /tmp/_kb_doc.md)
DOC_SHA=$(sha256sum /tmp/_kb_doc.md | cut -d' ' -f1)

BODY=$(curl -s -w '\n%{http_code}' -X POST "$BASE/api/v1/knowledge/documents/presign" -H "$AUTH" \
  -H 'Content-Type: application/json' \
  -d "{\"spaceId\":$SPACE_ID,\"fileName\":\"产品说明.md\",\"size\":$DOC_SIZE,\"mime\":\"text/markdown\",\"sha256\":\"$DOC_SHA\"}")
CODE=$(echo "$BODY" | tail -1)
JSON=$(echo "$BODY" | sed '$d')
DOC_ID=$(echo "$JSON" | jget '["data"]["documentId"]')
UPLOAD_URL=$(echo "$JSON" | jget '["data"]["uploadUrl"]')
UPLOAD_METHOD=$(echo "$JSON" | jget '["data"]["method"]')
check "presign 200" "200" "$CODE"
check "method=PUT" "PUT" "$UPLOAD_METHOD"
check_true "uploadUrl 指向对象存储" \
  "$(echo "$UPLOAD_URL" | python3 -c "
import sys
u=sys.stdin.read().strip()
print('True' if u.startswith('http://127.0.0.1:9000/diewei/') and 'X-Amz-Signature' in u else 'False')
" 2>/dev/null)"
# 库上真的落了 object_key（V11/D-106）：没有它 complete 无从 HEAD、解析无从读
OBJ_KEY=$(psql "SELECT object_key FROM knowledge_document WHERE id = $DOC_ID" | tr -d ' ')
check_true "object_key 已落库且形如 {tid}/yyyy/MM/uuid.ext" \
  "$(echo "$OBJ_KEY" | python3 -c "
import sys,re
k=sys.stdin.read().strip()
print('True' if re.fullmatch(r'\d+/\d{4}/\d{2}/[0-9a-f]{32}\.md', k) else 'False')
" 2>/dev/null)"
check "presign 后文档状态 PENDING" "PENDING" \
  "$(psql "SELECT status FROM knowledge_document WHERE id = $DOC_ID" | tr -d ' ')"
check "空间 docCount 已 +1" "1" \
  "$(psql "SELECT doc_count FROM knowledge_space WHERE id = $SPACE_ID" | tr -d ' ')"

# 直接 PUT 到预签名 URL：这一步失败说明签名/路径风格/bucket 之一不对
PUT_CODE=$(curl -s -o /dev/null -w '%{http_code}' -X PUT "$UPLOAD_URL" \
  -H 'Content-Type: text/markdown' --data-binary @/tmp/_kb_doc.md)
check "PUT 到 MinIO 200" "200" "$PUT_CODE"

echo "=== 10 complete 前先试一次「没上传就 complete」（1507）==="
# 用另一份文档制造「签了名但没 PUT」的状态
BODY=$(curl -s -X POST "$BASE/api/v1/knowledge/documents/presign" -H "$AUTH" \
  -H 'Content-Type: application/json' \
  -d "{\"spaceId\":$SPACE_ID,\"fileName\":\"未上传.md\",\"size\":100,\"mime\":\"text/markdown\"}")
GHOST_ID=$(echo "$BODY" | jget '["data"]["documentId"]')
check "未上传就 complete 1507" "1507" \
  "$(curl -s -X POST "$BASE/api/v1/knowledge/documents/$GHOST_ID/complete" -H "$AUTH" \
     -H 'Content-Type: application/json' -d '{}' | jget '["code"]')"
# 清掉这条幽灵，避免它占配额影响后面的 1505 断言
curl -s -X DELETE "$BASE/api/v1/knowledge/documents/$GHOST_ID" -H "$AUTH" >/dev/null

echo "=== 11 complete 真文档：202 + 状态推进 ==="
BODY=$(curl -s -w '\n%{http_code}' -X POST "$BASE/api/v1/knowledge/documents/$DOC_ID/complete" \
  -H "$AUTH" -H 'Content-Type: application/json' \
  -d "{\"size\":$DOC_SIZE,\"checksum\":\"$DOC_SHA\"}")
CODE=$(echo "$BODY" | tail -1)
JSON=$(echo "$BODY" | sed '$d')
check "complete 202" "202" "$CODE"
check "complete 后 fileSize 以存储侧为准" "$DOC_SIZE" "$(echo "$JSON" | jget '["data"]["fileSize"]')"
STATUS_AFTER=$(echo "$JSON" | jget '["data"]["status"]')
check_true "complete 后进入解析链路（PENDING_PARSE/PARSING/INDEXING/READY 之一）" \
  "$([ "$STATUS_AFTER" = "PENDING_PARSE" ] || [ "$STATUS_AFTER" = "PARSING" ] || [ "$STATUS_AFTER" = "INDEXING" ] || [ "$STATUS_AFTER" = "READY" ] && echo True || echo False)"
check "DOCUMENT_PARSE 任务已入队" "1" \
  "$(psql "SELECT count(*) FROM async_job WHERE job_type='DOCUMENT_PARSE' AND dedup_key LIKE 'doc-parse:$DOC_ID:%'" | tr -d ' ')"

echo "=== 12 等 worker 解析 + 切块（最多 60 秒）==="
FINAL=""
for _ in $(seq 1 60); do
  FINAL=$(psql "SELECT status FROM knowledge_document WHERE id = $DOC_ID" | tr -d ' ')
  [ "$FINAL" = "READY" ] && break
  [ "$FINAL" = "FAILED" ] && break
  sleep 1
done
check "解析后状态 READY" "READY" "$FINAL"
CHUNKS=$(psql "SELECT count(*) FROM knowledge_chunk WHERE document_id = $DOC_ID AND deleted_at IS NULL" | tr -d ' ')
check_true "切出了多块（>1，验证 800/120 的切分真的生效）" \
  "$([ -n "$CHUNKS" ] && [ "$CHUNKS" -gt 1 ] 2>/dev/null && echo True || echo False)"
check "chunkCount 与库一致" "$CHUNKS" \
  "$(psql "SELECT chunk_count FROM knowledge_document WHERE id = $DOC_ID" | tr -d ' ')"
check_true "tokenCount 已估算（>0）" \
  "$([ -n "$(psql "SELECT token_count FROM knowledge_document WHERE id = $DOC_ID")" ] && [ "$(psql "SELECT token_count FROM knowledge_document WHERE id = $DOC_ID")" -gt 0 ] 2>/dev/null && echo True || echo False)"
check_true "indexedAt 已写" \
  "$([ -n "$(psql "SELECT indexed_at FROM knowledge_document WHERE id = $DOC_ID AND indexed_at IS NOT NULL")" ] && echo True || echo False)"
check "空间 chunkCount 与库一致" "$CHUNKS" \
  "$(psql "SELECT chunk_count FROM knowledge_space WHERE id = $SPACE_ID" | tr -d ' ')"

echo "=== 13 切块内容正确性：首块必须含标题，且块之间有重叠 ==="
FIRST_CHUNK=$(psql "SELECT content FROM knowledge_chunk WHERE document_id = $DOC_ID ORDER BY chunk_index LIMIT 1")
check_true "首块含文档标题" \
  "$(echo "$FIRST_CHUNK" | python3 -c "
import sys
print('True' if '迭未产品说明' in sys.stdin.read() else 'False')
" 2>/dev/null)"
# 重叠断言写成单行 SQL：多行 SQL 里带 ( ) 会在 $( ) 与双引号叠加时
# 被 bash 误判成语法边界（第一版就是因为这个报 syntax error near '('）。
OVERLAP=$(psql "SELECT count(*) FROM knowledge_chunk a JOIN knowledge_chunk b ON b.document_id = a.document_id AND b.chunk_index = a.chunk_index + 1 WHERE a.document_id = $DOC_ID AND a.deleted_at IS NULL AND b.deleted_at IS NULL AND right(a.content, 120) = left(b.content, 120)")
check_true "存在重叠（前块尾 120 字 = 后块头 120 字）" \
  "$([ -n "$OVERLAP" ] && [ "$OVERLAP" -gt 0 ] 2>/dev/null && echo True || echo False)"
check "chunk_index 从 0 连续（不重不跳）" "0" \
  "$(psql "SELECT count(*) FROM (SELECT chunk_index, row_number() OVER (ORDER BY chunk_index) - 1 AS expected FROM knowledge_chunk WHERE document_id = $DOC_ID AND deleted_at IS NULL) t WHERE chunk_index <> expected" | tr -d ' ')"

echo "=== 14 向量化：本环境无 embedding 上游，必须明确失败而不是静默成功 ==="
EMB_STATE=""
for _ in $(seq 1 40); do
  EMB_STATE=$(psql "SELECT status || '|' || attempts FROM async_job WHERE job_type='EMBEDDING' AND dedup_key LIKE 'chunk-embed:$DOC_ID:%' ORDER BY id DESC LIMIT 1" | tr -d ' ')
  case "$EMB_STATE" in
    FAILED*|DEAD_LETTER*|SUCCEEDED*) break ;;
  esac
  sleep 1
done
echo "EMBEDDING 任务最终状态：$EMB_STATE"
check_true "EMBEDDING 任务已收尾（失败可接受，卡在 PENDING 不可接受）" \
  "$(echo "$EMB_STATE" | python3 -c "
import sys
v=sys.stdin.read().strip()
print('True' if v.startswith(('FAILED','DEAD_LETTER','SUCCEEDED')) else 'False')
" 2>/dev/null)"
# 关键：向量化失败绝不能把文档标成 FAILED——用户会看到「你的文档解析失败」
# 而他能做的是重新上传，但重传也还是同样失败。文档保持 READY 才是诚实的。
check "文档仍为 READY（向量化失败不污染解析状态）" "READY" \
  "$(psql "SELECT status FROM knowledge_document WHERE id = $DOC_ID" | tr -d ' ')"
# 有真实 embedding 上游时向量行应为 0；开了本地哈希兜底（DIEWEI_EMBEDDING_LOCAL_FALLBACK=true）则应 > 0。
if [ "${DIEWEI_EMBEDDING_LOCAL_FALLBACK:-false}" = "true" ]; then
  check_true "embedding 表已有向量行（本地哈希兜底生效）" \
    "$(psql "SELECT count(*) FROM knowledge_embedding WHERE document_id = $DOC_ID AND deleted_at IS NULL" | tr -d ' ' | python3 -c "import sys;print('True' if int(sys.stdin.read().strip() or 0) > 0 else 'False')")"
else
  check "embedding 表 0 行（无上游就不可能写进向量）" "0" \
    "$(psql "SELECT count(*) FROM knowledge_embedding WHERE document_id = $DOC_ID AND deleted_at IS NULL" | tr -d ' ')"
fi

echo "=== 15 检索：无上游时 1509/502；有本地哈希兜底时应 200 且召回非空 ==="
BODY=$(curl -s -w '\n%{http_code}' -X POST "$BASE/api/v1/knowledge/search" -H "$AUTH" \
  -H 'Content-Type: application/json' \
  -d "{\"spaceId\":$SPACE_ID,\"query\":\"迭未的删除粒度\",\"topK\":5}")
CODE=$(echo "$BODY" | tail -1)
JSON=$(echo "$BODY" | sed '$d')
if [ "${DIEWEI_EMBEDDING_LOCAL_FALLBACK:-false}" = "true" ]; then
  check "检索返回 200（本地哈希兜底）" "200" "$CODE"
  check "检索 code=0" "0" "$(echo "$JSON" | jget '["code"]')"
  check_true "检索召回非空" \
    "$(echo "$JSON" | python3 -c "import sys,json;d=json.load(sys.stdin);print('True' if d.get('data',{}).get('items') else 'False')" 2>/dev/null)"
else
  check "检索返回 502（EMBEDDING_FAILED 的 HTTP 码）" "502" "$CODE"
  check "检索 code=1509" "1509" "$(echo "$JSON" | jget '["code"]')"
fi
check "空 query 1001" "1001" \
  "$(curl -s -X POST "$BASE/api/v1/knowledge/search" -H "$AUTH" \
     -H 'Content-Type: application/json' \
     -d "{\"spaceId\":$SPACE_ID,\"query\":\"\"}" | jget '["code"]')"
check "不存在的空间 1501" "1501" \
  "$(curl -s -X POST "$BASE/api/v1/knowledge/search" -H "$AUTH" \
     -H 'Content-Type: application/json' \
     -d '{"spaceId":99999999,"query":"x"}' | jget '["code"]')"

echo "=== 16 文档列表 / 详情 / 游标 ==="
BODY=$(curl -s "$BASE/api/v1/knowledge/spaces/$SPACE_ID/documents" -H "$AUTH")
check "文档列表 1 条" "1" "$(echo "$BODY" | jlen '["data"]["items"]')"
check "列表项状态 READY" "READY" "$(echo "$BODY" | jget '["data"]["items"][0]["status"]')"
check "按 READY 过滤命中 1 条" "1" \
  "$(curl -s "$BASE/api/v1/knowledge/spaces/$SPACE_ID/documents?status=READY" -H "$AUTH" | jlen '["data"]["items"]')"
check "按 PARSING 过滤命中 0 条" "0" \
  "$(curl -s "$BASE/api/v1/knowledge/spaces/$SPACE_ID/documents?status=PARSING" -H "$AUTH" | jlen '["data"]["items"]')"
BODY=$(curl -s "$BASE/api/v1/knowledge/documents/$DOC_ID" -H "$AUTH")
check "详情 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "详情 docName" "产品说明.md" "$(echo "$BODY" | jget '["data"]["fileName"]')"
check "详情 chunkCount 非 0" "True" "$([ "$(echo "$BODY" | jget '["data"]["chunkCount"]')" != "0" ] && echo True || echo False)"

echo "=== 17 reindex：READY 可重建，旧块被清掉（不撞 ux_knowledge_chunk）==="
BODY=$(curl -s -w '\n%{http_code}' -X POST "$BASE/api/v1/knowledge/documents/$DOC_ID/reindex" -H "$AUTH")
CODE=$(echo "$BODY" | tail -1)
check "reindex 202" "202" "$CODE"
RSTATUS=""
for _ in $(seq 1 60); do
  RSTATUS=$(psql "SELECT status FROM knowledge_document WHERE id = $DOC_ID" | tr -d ' ')
  [ "$RSTATUS" = "READY" ] && break
  [ "$RSTATUS" = "FAILED" ] && break
  sleep 1
done
check "reindex 后回到 READY" "READY" "$RSTATUS"
CHUNKS2=$(psql "SELECT count(*) FROM knowledge_chunk WHERE document_id = $DOC_ID AND deleted_at IS NULL" | tr -d ' ')
check "reindex 后块数不变（旧块被硬删、新块重切）" "$CHUNKS" "$CHUNKS2"
check "reindex 后没有残留重复 chunk_index" "0" \
  "$(psql "SELECT count(*) FROM (SELECT chunk_index FROM knowledge_chunk WHERE document_id = $DOC_ID AND deleted_at IS NULL GROUP BY chunk_index HAVING count(*) > 1) t" | tr -d ' ')"

echo "=== 18 假 PDF：扩展名合法但内容不是 PDF，必须 PARSE_FAILED 且摘要脱敏 ==="
echo "this is definitely not a pdf" > /tmp/_bad.pdf
BAD_SIZE=$(stat -c %s /tmp/_bad.pdf)
BODY=$(curl -s -X POST "$BASE/api/v1/knowledge/documents/presign" -H "$AUTH" \
  -H 'Content-Type: application/json' \
  -d "{\"spaceId\":$SPACE_ID,\"fileName\":\"坏的.pdf\",\"size\":$BAD_SIZE,\"mime\":\"application/pdf\"}")
BAD_ID=$(echo "$BODY" | jget '["data"]["documentId"]')
BAD_URL=$(echo "$BODY" | jget '["data"]["uploadUrl"]')
curl -s -o /dev/null -X PUT "$BAD_URL" -H 'Content-Type: application/pdf' --data-binary @/tmp/_bad.pdf
curl -s -X POST "$BASE/api/v1/knowledge/documents/$BAD_ID/complete" -H "$AUTH" \
  -H 'Content-Type: application/json' -d "{\"size\":$BAD_SIZE}" >/dev/null
BAD_STATE=""
for _ in $(seq 1 60); do
  BAD_STATE=$(psql "SELECT status FROM knowledge_document WHERE id = $BAD_ID" | tr -d ' ')
  [ "$BAD_STATE" = "FAILED" ] && break
  [ "$BAD_STATE" = "READY" ] && break
  sleep 1
done
check "假 PDF 变成 FAILED" "FAILED" "$BAD_STATE"
BODY=$(curl -s "$BASE/api/v1/knowledge/documents/$BAD_ID" -H "$AUTH")
check "失败文档状态出口 PARSE_FAILED" "PARSE_FAILED" "$(echo "$BODY" | jget '["data"]["status"]')"
PARSE_ERR=$(echo "$BODY" | jget '["data"]["parseError"]')
check_true "parseError 非空且有内容" \
  "$([ -n "$PARSE_ERR" ] && [ "$PARSE_ERR" != "None" ] && echo True || echo False)"
check_true "parseError 不泄露机器前缀与绝对路径" \
  "$(echo "$PARSE_ERR" | python3 -c "
import sys
v=sys.stdin.read()
bad = ('PARSE:' in v) or ('INDEX:' in v) or ('/home/' in v) or ('/var/' in v) or ('C:\\\\' in v)
print('False' if bad else 'True')
" 2>/dev/null)"
curl -s -X DELETE "$BASE/api/v1/knowledge/documents/$BAD_ID" -H "$AUTH" >/dev/null

echo "=== 19 配额：FREE 套餐 3 份文档上限（1505）==="
# 已有 1 份（DOC_ID），再签 2 份到 3 份，第 4 次必须 1505
for i in 1 2; do
  curl -s -X POST "$BASE/api/v1/knowledge/documents/presign" -H "$AUTH" \
    -H 'Content-Type: application/json' \
    -d "{\"spaceId\":$SPACE_ID,\"fileName\":\"占位$i.md\",\"size\":100,\"mime\":\"text/markdown\"}" >/dev/null
done
COUNT_NOW=$(psql "SELECT count(*) FROM knowledge_document WHERE space_id = $SPACE_ID AND deleted_at IS NULL" | tr -d ' ')
check "空间内现有 3 份（FREE 上限）" "3" "$COUNT_NOW"
check "第 4 份 1505" "1505" \
  "$(curl -s -X POST "$BASE/api/v1/knowledge/documents/presign" -H "$AUTH" \
     -H 'Content-Type: application/json' \
     -d "{\"spaceId\":$SPACE_ID,\"fileName\":\"第四份.md\",\"size\":100,\"mime\":\"text/markdown\"}" \
     | jget '["code"]')"

echo "=== 20 删除文档：软删 + 块一起软删 + 计数回落 ==="
BEFORE_CHUNKS=$(psql "SELECT chunk_count FROM knowledge_space WHERE id = $SPACE_ID" | tr -d ' ')
check "删除文档 200" "0" \
  "$(curl -s -X DELETE "$BASE/api/v1/knowledge/documents/$DOC_ID" -H "$AUTH" | jget '["code"]')"
check "文档已软删" "DELETED" \
  "$(psql "SELECT status FROM knowledge_document WHERE id = $DOC_ID" | tr -d ' ')"
check "deleted_at 已写" "1" \
  "$(psql "SELECT count(*) FROM knowledge_document WHERE id = $DOC_ID AND deleted_at IS NOT NULL" | tr -d ' ')"
check "块也一起软删（不留可被检索到的孤儿）" "0" \
  "$(psql "SELECT count(*) FROM knowledge_chunk WHERE document_id = $DOC_ID AND deleted_at IS NULL" | tr -d ' ')"
AFTER_CHUNKS=$(psql "SELECT chunk_count FROM knowledge_space WHERE id = $SPACE_ID" | tr -d ' ')
check "空间 chunkCount 已回落" "0" "$AFTER_CHUNKS"
check "重复删除幂等 0" "0" \
  "$(curl -s -X DELETE "$BASE/api/v1/knowledge/documents/$DOC_ID" -H "$AUTH" | jget '["code"]')"

echo "=== 21 跨租户：另一个用户的 spaceId 一律 1501（不泄露存在性）==="
EMAIL2="kb2${STAMP}@example.com"
curl -s -X POST "$BASE/api/v1/auth/register" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL2\",\"password\":\"$PW\",\"displayName\":\"另一个租户\",\"platform\":\"WEB\"}" >/dev/null
psql "UPDATE app_user SET email_verified = TRUE WHERE email_normalized = lower('$EMAIL2')" >/dev/null
ACC2=$(curl -s -X POST "$BASE/api/v1/auth/login" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL2\",\"password\":\"$PW\",\"deviceId\":\"kbdevice00000002\",\"platform\":\"WEB\"}" \
  | jget '["data"]["accessToken"]')
check "跨租户读 space 1501" "1501" \
  "$(curl -s "$BASE/api/v1/knowledge/spaces/$SPACE_ID" -H "Authorization: Bearer $ACC2" | jget '["code"]')"
check "跨租户读 documents 1501" "1501" \
  "$(curl -s "$BASE/api/v1/knowledge/spaces/$SPACE_ID/documents" -H "Authorization: Bearer $ACC2" | jget '["code"]')"
check "跨租户写 search 1501" "1501" \
  "$(curl -s -X POST "$BASE/api/v1/knowledge/search" -H "Authorization: Bearer $ACC2" \
     -H 'Content-Type: application/json' \
     -d "{\"spaceId\":$SPACE_ID,\"query\":\"x\"}" | jget '["code"]')"

echo "=== 22 删除空间：级联软删文档与块 ==="
check "删除空间 0" "0" \
  "$(curl -s -X DELETE "$BASE/api/v1/knowledge/spaces/$SPACE_ID" -H "$AUTH" | jget '["code"]')"
check "空间已软删" "1" \
  "$(psql "SELECT count(*) FROM knowledge_space WHERE id = $SPACE_ID AND deleted_at IS NOT NULL" | tr -d ' ')"
check "空间下无存活文档" "0" \
  "$(psql "SELECT count(*) FROM knowledge_document WHERE space_id = $SPACE_ID AND deleted_at IS NULL" | tr -d ' ')"
check "空间下无存活块" "0" \
  "$(psql "SELECT count(*) FROM knowledge_chunk WHERE space_id = $SPACE_ID AND deleted_at IS NULL" | tr -d ' ')"
check "重复删除幂等 0" "0" \
  "$(curl -s -X DELETE "$BASE/api/v1/knowledge/spaces/$SPACE_ID" -H "$AUTH" | jget '["code"]')"

echo "=== 23 审计落库（presign / complete / reindex / delete / search 有痕迹）==="
check_true "有 knowledge.document.* 审计行" \
  "$([ "$(psql "SELECT count(*) FROM audit_log WHERE tenant_id = $TID AND action LIKE 'knowledge.%'")" -gt 0 ] 2>/dev/null && echo True || echo False)"
check_true "审计 detail 不含完整预签名 URL（签名就是凭证）" \
  "$(psql "SELECT count(*) FROM audit_log WHERE tenant_id = $TID AND detail::text LIKE '%X-Amz-Signature%'" | tr -d ' ' | python3 -c "
import sys
print('True' if sys.stdin.read().strip() == '0' else 'False')
" 2>/dev/null)"

echo "=== 24 后台三端点：用户 token 一律拒（路径级 admin 校验）==="
check_true "用户 token 访问 /admin/knowledge/jobs 被拒" \
  "$([ "$(curl -s -o /dev/null -w '%{http_code}' "$BASE/api/v1/admin/knowledge/jobs" -H "$AUTH")" != "200" ] && echo True || echo False)"
check_true "用户 token 访问 /admin/cleanup-tasks 被拒" \
  "$([ "$(curl -s -o /dev/null -w '%{http_code}' "$BASE/api/v1/admin/cleanup-tasks" -H "$AUTH")" != "200" ] && echo True || echo False)"

echo "=== 25 日志无预期外 ERROR ==="
# EMBEDDING 的 1509 是预期失败（本环境无 embedding 上游），排除后应为 0
check "worker 无预期外 ERROR" "0" \
  "$(grep ' ERROR ' "$WORKER_LOG" 2>/dev/null | grep -v 'jobType=EMBEDDING' | grep -v 'jobType=DOCUMENT_PARSE' | wc -l | tr -d ' ')"
check "api 无 ERROR" "0" \
  "$(grep -c ' ERROR ' "$API_LOG" 2>/dev/null | head -1)"

echo
echo "==== 结果 PASS=$pass FAIL=$fail ===="
[ "$fail" = "0" ] && exit 0 || exit 1
