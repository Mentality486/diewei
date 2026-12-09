#!/usr/bin/env bash
# 个人自定义 Key 端到端门禁（D-168）。本机无真实模型供应商，用 custom_key_mock.py 冒充
# 「用户自己的 OpenAI 兼容服务」，验证对话与向量化都真的带着用户自己的 baseUrl + Key 出网。
set -uo pipefail
cd /home/wangchong/projects/diewei || exit 1

BASE=http://127.0.0.1:8080
MOCK_PORT=19011
MOCK_URL=http://127.0.0.1:${MOCK_PORT}/v1
LOG=/tmp/custom_key_mock.log
BODY=/tmp/_ck_body.json
PASS=0; FAIL=0
ok()  { PASS=$((PASS+1)); echo "  [PASS] $1"; }
bad() { FAIL=$((FAIL+1)); echo "  [FAIL] $1  (got: $2)"; }
chk() { [ "$3" = "$2" ] && ok "$1" || bad "$1" "$3 (want $2)"; }

jget() { # jget '<dotted.json.path>'  (支持 .data.items.0.id)
  python3 - "$1" <<'PY'
import json,sys,re
p=sys.argv[1]
d=json.load(open('/tmp/_ck_body.json',encoding='utf-8'))
cur=d
for part in re.findall(r"[^.\[\]]+|\[\d+\]",p):
    if part.startswith('['):
        cur=cur[int(part[1:-1])]
    else:
        cur=cur.get(part) if isinstance(cur,dict) else None
    if cur is None: break
print('' if cur is None else cur)
PY
}

call() { # call METHOD PATH [DATA] [EXTRA_HEADER]
  local m=$1 p=$2 d=${3:-} h=${4:-}
  if [ -n "$d" ]; then
    curl -s -o $BODY -w '%{http_code}' -X "$m" "$BASE$p" -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' ${h:+-H "$h"} -d "$d"
  else
    curl -s -o $BODY -w '%{http_code}' -X "$m" "$BASE$p" -H "Authorization: Bearer $TOKEN" ${h:+-H "$h"}
  fi
}

echo "=== 0. 启动 mock 服务 ==="
pkill -f custom_key_mock.py 2>/dev/null || true
sleep 1
nohup python3 database/scripts/custom_key_mock.py $MOCK_PORT > /tmp/custom_key_mock.out 2>&1 &
for i in $(seq 1 30); do curl -s -o /dev/null "$MOCK_URL/models" && break; sleep 0.3; done
chk "mock 可用" "200" "$(curl -s -o /dev/null -w '%{http_code}' $MOCK_URL/models)"

echo "=== 0.5 清理上一轮残留（脚本可重复运行）==="
PSQL="docker exec diewei-postgres psql -U diewei -d diewei -q -v ON_ERROR_STOP=1 -c"
$PSQL "DELETE FROM agent_model_config WHERE tenant_id=9 AND agent_id=45 AND purpose='EMBEDDING';" >/dev/null
$PSQL "UPDATE agent_model_config SET model_id=9, credential_mode='PLATFORM', user_api_key_id=NULL WHERE tenant_id=9 AND agent_id=45 AND purpose='CHAT';" >/dev/null
$PSQL "DELETE FROM model_definition WHERE owner_user_id=7;" >/dev/null
$PSQL "DELETE FROM user_api_key WHERE tenant_id=9 AND base_url IS NOT NULL;" >/dev/null
$PSQL "DELETE FROM knowledge_embedding WHERE tenant_id=9 AND space_id IN (SELECT id FROM knowledge_space WHERE tenant_id=9 AND name='CKE2E空间');" >/dev/null
$PSQL "DELETE FROM knowledge_chunk WHERE tenant_id=9 AND space_id IN (SELECT id FROM knowledge_space WHERE tenant_id=9 AND name='CKE2E空间');" >/dev/null
$PSQL "DELETE FROM knowledge_document WHERE tenant_id=9 AND space_id IN (SELECT id FROM knowledge_space WHERE tenant_id=9 AND name='CKE2E空间');" >/dev/null
$PSQL "DELETE FROM knowledge_space WHERE tenant_id=9 AND name='CKE2E空间';" >/dev/null
ok "残留清理完成"

echo "=== 1. 登录演示用户 ==="
TOKEN=$(curl -s -X POST $BASE/api/v1/auth/login -H 'Content-Type: application/json' \
  -d '{"email":"demo@diewei.local","password":"demo12345678","deviceId":"ck-e2e-device-0001","deviceName":"ck","platform":"WEB"}' \
  | python3 -c 'import json,sys; print(json.load(sys.stdin)["data"]["accessToken"])')
[ -n "$TOKEN" ] && ok "登录拿到 token" || bad "登录" "empty"

echo "=== 2. 添加自定义服务 Key（baseUrl 指向 mock）==="
CODE=$(call POST /api/v1/api-keys "{\"apiKey\":\"sk-mock-abcdef123456\",\"label\":\"我的Mock服务\",\"baseUrl\":\"$MOCK_URL\"}")
chk "创建 Key 201" "201" "$CODE"
KEY_ID=$(jget 'data.id'); chk "返回 providerCode=custom-byok" "custom-byok" "$(jget 'data.providerCode')"
chk "返回 baseUrl" "$MOCK_URL" "$(jget 'data.baseUrl')"
chk "不返回明文" "" "$(jget 'data.apiKey')"
chk "masked 只留后4位" "****3456" "$(jget 'data.masked')"

echo "=== 3. 测试连通性（应打到 mock 的 /v1/models）==="
CODE=$(call POST /api/v1/api-keys/$KEY_ID/test "")
chk "测试 200" "200" "$CODE"
chk "状态 VERIFIED" "VERIFIED" "$(jget 'data.status')"
MODELS=$(python3 -c "import json;d=json.load(open('$BODY',encoding='utf-8'))['data']['models'];print(','.join(sorted(d)))")
chk "列出上游模型" "mock-embed,mock-gpt" "$MODELS"

echo "=== 4. 建两个自定义模型（对话 + 向量化）==="
CODE=$(call POST /api/v1/me/models '{"code":"my-mock-chat","displayName":"我的对话模型","modelType":"CHAT","upstreamName":"mock-gpt"}')
chk "建对话模型 201" "201" "$CODE"; CHAT_MODEL=$(jget 'data.id')
chk "custom=true" "True" "$(jget 'data.custom')"
CODE=$(call POST /api/v1/me/models '{"code":"my-mock-embed","displayName":"我的向量模型","modelType":"EMBEDDING","upstreamName":"mock-embed"}')
chk "建向量模型 201" "201" "$CODE"; EMB_MODEL=$(jget 'data.id')
CODE=$(call POST /api/v1/me/models '{"code":"my-mock-chat","displayName":"重复","modelType":"CHAT"}')
chk "重复 code 拒绝 400" "400" "$CODE"

echo "=== 5. 我的模型列表含平台模型与自定义模型 ==="
CODE=$(call GET /api/v1/me/models)
chk "列表 200" "200" "$CODE"
N=$(python3 - <<PY
import json;d=json.load(open('$BODY',encoding='utf-8'))['data']['items']
print(sum(1 for m in d if m.get('custom')))
PY
)
chk "至少 2 个自定义模型" "2" "$N"

echo "=== 6. 绑定到 Agent 用途（BYOK；此处用 psql 模拟 Agent 设置页保存）==="
docker exec diewei-postgres psql -U diewei -d diewei -q -c \
  "UPDATE agent_model_config SET model_id=$CHAT_MODEL, credential_mode='BYOK', user_api_key_id=$KEY_ID WHERE tenant_id=9 AND agent_id=45 AND purpose='CHAT';" >/dev/null
docker exec diewei-postgres psql -U diewei -d diewei -q -c \
  "INSERT INTO agent_model_config (tenant_id,agent_id,purpose,model_id,credential_mode,user_api_key_id,created_at,updated_at) VALUES (9,45,'EMBEDDING',$EMB_MODEL,'BYOK',$KEY_ID,now(),now()) ON CONFLICT DO NOTHING;" >/dev/null 2>&1
ROWCNT=$(docker exec diewei-postgres psql -U diewei -d diewei -tAc "SELECT count(*) FROM agent_model_config WHERE tenant_id=9 AND agent_id=45 AND credential_mode='BYOK';")
chk "两条用途已绑定 BYOK" "2" "$ROWCNT"

echo "=== 7. 知识库检索 → 走用户自己的向量服务 ==="
CODE=$(call POST /api/v1/knowledge/spaces '{"agentId":45,"name":"CKE2E空间","description":"个人Key验证"}')
chk "建知识空间 201" "201" "$CODE"; SPACE=$(jget 'data.id')
CODE=$(call POST /api/v1/knowledge/search "{\"spaceId\":$SPACE,\"query\":\"个人key向量化\",\"topK\":3}")
chk "检索 200（说明向量化成功）" "200" "$CODE"
EMB_HIT=$(grep -c "/v1/embeddings" $LOG 2>/dev/null); EMB_HIT=${EMB_HIT:-0}
chk "mock 收到 embeddings 调用" "1" "$([ "$EMB_HIT" -ge 1 ] && echo 1 || echo 0)"

echo "=== 8. 发一条消息 → 走用户自己的对话服务 ==="
CODE=$(call POST /api/v1/conversations '{"agentId":45,"title":"个人Key对话"}')
chk "建会话 201" "201" "$CODE"; CONV=$(jget 'data.id')
CODE=$(call POST /api/v1/conversations/$CONV/messages '{"content":"你好，用我自己的 key 回答","stream":true}' "Idempotency-Key: ck-$(date +%s)")
chk "发消息 200" "200" "$CODE"
SURL=$(jget 'data.streamUrl')
TICKET=$(jget 'data.streamTicket')
if [ -n "$SURL" ]; then URL="$BASE$SURL"; else URL="$BASE/api/v1/conversations/$CONV/messages/stream?ticket=$TICKET"; fi
timeout 30 curl -sN "$URL" -H "Authorization: Bearer $TOKEN" > /tmp/_ck_sse.txt 2>/dev/null || true
CHAT_HIT=$(grep -c "/v1/chat/completions" $LOG 2>/dev/null); CHAT_HIT=${CHAT_HIT:-0}
chk "mock 收到 chat 调用" "1" "$([ "$CHAT_HIT" -ge 1 ] && echo 1 || echo 0)"
grep -q "sk-mock-abcdef123456" $LOG && ok "上游确实收到用户自己的 Key" || bad "上游收到用户 Key" "$(head -3 $LOG)"

echo "=== 9. 删除自定义模型（含绑定保护）==="
CODE=$(call DELETE /api/v1/me/models/$CHAT_MODEL)
chk "被绑定拒绝 400" "400" "$CODE"

echo "=== 结果 ==="
echo "PASS=$PASS FAIL=$FAIL"
[ "$FAIL" -eq 0 ] && echo "CUSTOM_KEY_E2E_PASSED" || echo "CUSTOM_KEY_E2E_FAILED"
