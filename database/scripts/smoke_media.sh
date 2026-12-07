#!/usr/bin/env bash
# 媒体与语音冒烟（阶段 6 第 7 批：媒体 8 + 语音 2 = 10 个端点）。
#
# 与 smoke_knowledge.sh 同一套骨架（18099 / 自带账号 / 真打 MinIO）。
#
# 【为什么每个媒体都要真 PUT 一次】预签名 URL 是后端签的、桶是 MinIO 的，
# 只断言「接口返回了一个字符串」等于只验了序列化；签名算法、路径风格、
# bucket 名任一写错都还是会绿。所以这里真的 PUT 上去，再让后端 HEAD 回来。
#
# 【本环境没有 ASR/TTS 供应商】这两条验证「明确失败」而不是伪造成功：
#   - analyze    → 走 base64 内联，本环境**真的能识图**（D-118），验证成功路径
#   - transcribe → 1806（平台未配置 ASR）
#   - speech     → 1807（平台未配置 TTS），且文本仍可读（AC-MM-04）
# 后两条恰好是 AGENTS §5 第 10 条「不确定的第三方能力必须标注待验证，
# 禁止编造」在冒烟里的落地形式。
set -uo pipefail
PORT=18099
BASE="http://127.0.0.1:$PORT"
API_LOG=/tmp/_media_api.log
WORKER_LOG=/tmp/_media_worker.log
S3="http://127.0.0.1:9000"
cd /home/wangchong/projects/diewei/diewei-server || exit 1
JAR=diewei-boot/target/diewei-boot-1.0.0-SNAPSHOT.jar
[ -f "$JAR" ] || { echo "FATAL: 缺 jar，先 mvn package"; exit 1; }

pkill -f 'diewei-boot-1.0.0-SNAPSHOT.jar' 2>/dev/null
sleep 2
for _ in $(seq 1 30); do
  ss -lnt "sport = :$PORT" 2>/dev/null | grep -q LISTEN || break
  sleep 1
done
if ss -lnt "sport = :$PORT" 2>/dev/null | grep -q LISTEN; then
  echo "FATAL: 端口 $PORT 已被占用"; exit 1
fi

ENV_FILE=/home/wangchong/projects/diewei/docker/.env
g() { grep -E "^$1=" "$ENV_FILE" | cut -d= -f2-; }
export DIEWEI_DB_PASSWORD="$(g DB_PASSWORD)"
export DIEWEI_REDIS_PORT=6380
export DIEWEI_REDIS_PASSWORD="$(g REDIS_PASSWORD)"
export DIEWEI_JWT_USER_SECRET="$(g JWT_USER_SECRET)"
export DIEWEI_JWT_ADMIN_SECRET="$(g JWT_ADMIN_SECRET)"
export AES_MASTER_KEY="$(g AES_MASTER_KEY)"
export DIEWEI_S3_ENDPOINT="$S3"
export DIEWEI_S3_BUCKET=diewei

REDIS_PASSWORD="$DIEWEI_REDIS_PASSWORD"
docker exec diewei-redis redis-cli -a "$REDIS_PASSWORD" --no-auth-warning \
  --scan --pattern 'diewei:rl:*' 2>/dev/null | while read -r k; do
  [ -z "$k" ] && continue
  docker exec diewei-redis redis-cli -a "$REDIS_PASSWORD" --no-auth-warning DEL "$k" >/dev/null 2>&1
done

pass=0; fail=0
check() {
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
trap 'kill $APIPID 2>/dev/null' EXIT
check "对象存储已装配" "1" "$(grep -c '对象存储已装配' "$API_LOG" 2>/dev/null | head -1)"

echo "=== 2 起 worker（媒体清理任务要用）==="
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
trap 'kill $APIPID $WORKERPID 2>/dev/null' EXIT
sleep 3
check "分派器注册了 MEDIA_CLEANUP" "1" \
  "$(grep -c '已注册处理器.*MEDIA_CLEANUP' "$WORKER_LOG" 2>/dev/null | head -1)"
check "分派器注册了 ASR" "1" \
  "$(grep -c '已注册处理器.*ASR' "$WORKER_LOG" 2>/dev/null | head -1)"
check "分派器注册了 TTS" "1" \
  "$(grep -c '已注册处理器.*TTS' "$WORKER_LOG" 2>/dev/null | head -1)"

echo "=== 3 准备账号与 Agent ==="
STAMP=$(date +%s)
EMAIL="md${STAMP}@example.com"
PW="MdPass123456"
curl -s -X POST "$BASE/api/v1/auth/register" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"displayName\":\"媒体冒烟\",\"platform\":\"WEB\"}" >/dev/null
psql "UPDATE app_user SET email_verified = TRUE WHERE email_normalized = lower('$EMAIL')" >/dev/null
ACC=$(curl -s -X POST "$BASE/api/v1/auth/login" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"deviceId\":\"mddevice00000001\",\"platform\":\"WEB\"}" \
  | jget '["data"]["accessToken"]')
check "登录拿到 token" "True" "$([ -n "$ACC" ] && [ "$ACC" != "None" ] && echo True || echo False)"
AUTH="Authorization: Bearer $ACC"
UID_=$(psql "SELECT id FROM app_user WHERE email_normalized = lower('$EMAIL')" | tr -d ' ')
TID=$(psql "SELECT tenant_id FROM app_user WHERE id = $UID_" | tr -d ' ')
BODY=$(curl -s -X POST "$BASE/api/v1/agents" -H "$AUTH" -H 'Content-Type: application/json' \
  -d '{"name":"媒体冒烟助手","identityText":"你是用于验证媒体链路的测试助手。"}')
AGENT_ID=$(echo "$BODY" | jget '["data"]["id"]')
check "建 Agent" "True" "$([ -n "$AGENT_ID" ] && [ "$AGENT_ID" != "None" ] && echo True || echo False)"

echo "=== 4 presign 拒非法类型 / 超大（1802 / 1803）==="
check "VIDEO 类型 1802" "1802" \
  "$(curl -s -X POST "$BASE/api/v1/media/presign" -H "$AUTH" -H 'Content-Type: application/json' \
     -d '{"type":"VIDEO","mime":"video/mp4","size":5000}' | jget '["code"]')"
check "IMAGE 但 mime 是 pdf 1802" "1802" \
  "$(curl -s -X POST "$BASE/api/v1/media/presign" -H "$AUTH" -H 'Content-Type: application/json' \
     -d '{"type":"IMAGE","mime":"application/pdf","size":5000}' | jget '["code"]')"
check "11MiB 图 1803" "1803" \
  "$(curl -s -X POST "$BASE/api/v1/media/presign" -H "$AUTH" -H 'Content-Type: application/json' \
     -d '{"type":"IMAGE","mime":"image/jpeg","size":11534336}' | jget '["code"]')"
check "音频超时长 1803" "1803" \
  "$(curl -s -X POST "$BASE/api/v1/media/presign" -H "$AUTH" -H 'Content-Type: application/json' \
     -d '{"type":"AUDIO","mime":"audio/m4a","size":5000,"durationMs":180000}' | jget '["code"]')"
check "FILE 类型本版本未开放 1802" "1802" \
  "$(curl -s -X POST "$BASE/api/v1/media/presign" -H "$AUTH" -H 'Content-Type: application/json' \
     -d '{"type":"FILE","mime":"application/pdf","size":5000}' | jget '["code"]')"

echo "=== 5 图片：presign → 真 PUT（带 EXIF 的 JPEG）→ complete ==="
# 造一张 320x200、带 APP1(Exif) 段的 JPEG。complete 时后端要剥掉 APP1，
# 所以断言「存储里那份字节数 < 上传的字节数」+ 尺寸 320x200 解析正确。
python3 - <<'PY' > /tmp/_media_exif.jpg
import sys
b = bytearray()
b += b'\xff\xd8'
exif = b'Exif\x00\x00' + b'MM\x00\x2a' + b'\x00\x00\x00\x08' + b'GPS_LAT_VISIBLE_STUB_0123456789abcdef'
b += b'\xff\xe1' + (len(exif) + 2).to_bytes(2, 'big') + exif
sof = b'\x08' + (200).to_bytes(2, 'big') + (320).to_bytes(2, 'big') + b'\x03' \
    + b'\x01\x11\x00' + b'\x02\x11\x00' + b'\x03\x11\x00'
b += b'\xff\xc0' + (len(sof) + 2).to_bytes(2, 'big') + sof
b += b'\xff\xda' + (6).to_bytes(2, 'big') + b'\x01\x01\x00'
b += b'\x00' * 4000
b += b'\xff\xd9'
sys.stdout.buffer.write(bytes(b))
PY
UP_BYTES=$(stat -c %s /tmp/_media_exif.jpg)
check_true "测试 JPEG 含 Exif 标记（否则剥不剥无法区分）" \
  "$(python3 -c "
data=open('/tmp/_media_exif.jpg','rb').read()
print('True' if (b'\\xff\\xe1' in data and b'Exif' in data) else 'False')
")"

BODY=$(curl -s -w '\n%{http_code}' -X POST "$BASE/api/v1/media/presign" -H "$AUTH" \
  -H 'Content-Type: application/json' \
  -d "{\"type\":\"IMAGE\",\"mime\":\"image/jpeg\",\"size\":$UP_BYTES}")
CODE=$(echo "$BODY" | tail -1)
JSON=$(echo "$BODY" | sed '$d')
IMG_ID=$(echo "$JSON" | jget '["data"]["assetId"]')
IMG_URL=$(echo "$JSON" | jget '["data"]["uploadUrl"]')
check "图片 presign 200" "200" "$CODE"
check "presign 返回 PUT 方法" "PUT" "$(echo "$JSON" | jget '["data"]["method"]')"
check "presign expiresIn=900" "900" "$(echo "$JSON" | jget '["data"]["expiresIn"]')"
check_true "uploadUrl 带签名参数（不是裸路径）" \
  "$(echo "$IMG_URL" | python3 -c "
import sys
u=sys.stdin.read().strip()
print('True' if ('X-Amz-Signature' in u or 'Signature' in u) else 'False')
" 2>/dev/null)"
OBJ_KEY=$(psql "SELECT object_key FROM media_asset WHERE id = $IMG_ID")
check_true "object_key 不含原文文件名（只含租户/年月/uuid）" \
  "$(echo "$OBJ_KEY" | python3 -c "
import sys,re
k=sys.stdin.read().strip()
bad = ('exif' in k.lower()) or ('.jpg.' in k) or ('_' in k.split('/')[-1].rsplit('.',1)[0])
print('False' if bad else 'True')
" 2>/dev/null)"
PUT_CODE=$(curl -s -o /dev/null -w '%{http_code}' -X PUT "$IMG_URL" \
  -H 'Content-Type: image/jpeg' --data-binary @/tmp/_media_exif.jpg)
check "预签名 URL 真能 PUT 进桶" "200" "$PUT_CODE"

BODY=$(curl -s -X POST "$BASE/api/v1/media/$IMG_ID/complete" -H "$AUTH" \
  -H 'Content-Type: application/json' -d "{\"size\":$UP_BYTES}")
check "complete code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "complete 后 READY" "READY" "$(echo "$BODY" | jget '["data"]["status"]')"
check "宽度从 SOF0 解析出 320" "320" "$(echo "$BODY" | jget '["data"]["width"]')"
check "高度从 SOF0 解析出 200" "200" "$(echo "$BODY" | jget '["data"]["height"]')"
check "mediaType=IMAGE" "IMAGE" "$(echo "$BODY" | jget '["data"]["mediaType"]')"
check_true "expiresAt 已设置（30 天保留期）" \
  "$([ "$(echo "$BODY" | jget '["data"]["expiresAt"]')" != "None" ] && echo True || echo False)"
STORED_BYTES=$(psql "SELECT file_size FROM media_asset WHERE id = $IMG_ID")
check_true "剥掉 EXIF 后存储字节数变小" \
  "$([ "$STORED_BYTES" -lt "$UP_BYTES" ] && echo True || echo False)"
# 不能只判「mc stat 成功」——别名配错时会被 403 拒绝，那样断言在根本没读到
# 对象的情况下也会变绿。这里真的把桶里的 size 取出来与库里比。
check_true "对象存储里的字节数 == 库里 file_size（真的回写了）" \
  "$(OBJ_KEY="$OBJ_KEY" DB_BYTES="$STORED_BYTES" python3 -c "
import os,subprocess,json
k=os.environ['OBJ_KEY']
r=subprocess.run(['docker','exec','diewei-minio','mc','stat','--json','probe/diewei/'+k],
                 capture_output=True,text=True)
try:
    obj=json.loads(r.stdout.strip())
except Exception:
    print('False'); raise SystemExit
print('True' if str(obj.get('size'))==os.environ['DB_BYTES'].strip() else 'False')
" 2>/dev/null)"

echo "=== 6 详情 / 签名 URL / 未上传即 complete（1804）==="
BODY=$(curl -s "$BASE/api/v1/media/$IMG_ID" -H "$AUTH")
check "GET 详情 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check_true "详情里的 url 是预签名 GET（带签名）" \
  "$(echo "$BODY" | jget '["data"]["url"]' | python3 -c "
import sys
u=sys.stdin.read().strip()
print('True' if ('X-Amz-Signature' in u or 'Signature' in u) else 'False')
" 2>/dev/null)"
BODY=$(curl -s -X POST "$BASE/api/v1/media/presign" -H "$AUTH" -H 'Content-Type: application/json' \
  -d '{"type":"IMAGE","mime":"image/png","size":1000}')
NOT_ID=$(echo "$BODY" | jget '["data"]["assetId"]')
check "没 PUT 就 complete 报 1804" "1804" \
  "$(curl -s -X POST "$BASE/api/v1/media/$NOT_ID/complete" -H "$AUTH" \
     -H 'Content-Type: application/json' -d '{"size":1000}' | jget '["code"]')"
check "不存在的媒体 1801" "1801" \
  "$(curl -s "$BASE/api/v1/media/99999999" -H "$AUTH" | jget '["code"]')"

echo "=== 7 过期媒体 410（1805）==="
psql "UPDATE media_asset SET expires_at = now() - interval '1 day' WHERE id = $IMG_ID" >/dev/null
BODY=$(curl -s -w '\n%{http_code}' "$BASE/api/v1/media/$IMG_ID" -H "$AUTH")
check "过期媒体 HTTP 410" "410" "$(echo "$BODY" | tail -1)"
check "过期媒体 code=1805" "1805" "$(echo "$BODY" | sed '$d' | jget '["code"]')"
psql "UPDATE media_asset SET expires_at = now() + interval '30 days' WHERE id = $IMG_ID" >/dev/null
check "恢复后又能读（说明判定看 expires_at 而不是写死）" "0" \
  "$(curl -s "$BASE/api/v1/media/$IMG_ID" -H "$AUTH" | jget '["code"]')"

echo "=== 8 图片分析：base64 内联真的能识图（D-118）==="
# 第 7 批时这里断言的是「400 被翻译成 1605」。2026-12-07 复测推翻了那个前提：
# 网关的 400 不是「不支持视觉」，而是「它把 image_url 透传给云端 provider、
# 云端拉不到 MinIO 的 127.0.0.1:9000」。改成 base64 内联后本环境真的能识图，
# 所以这一节从此验证成功路径，而不是验证错误码翻译。
#
# 【为什么这里必须另上传一张真 PNG】第 5 节那张 320x200 的 JPEG 是手工拼的
# stub：只有 SOF0 头和 4000 个 0x00，没有任何扫描数据。它对
# ImageSanitizer / 尺寸解析足够（那两件事只看字节结构），但云端 provider
# 解码会失败，实测返回 400 + 400101。拿它做 analyze 断言成功必然变红。
# 所以这里生成一张能真正解码的纯色 PNG（IHDR + zlib IDAT + IEND）。
python3 - <<'PY' > /tmp/_media_color.png
import sys, zlib, struct
def chunk(tag, data):
    return (struct.pack('>I', len(data)) + tag + data
            + struct.pack('>I', zlib.crc32(tag + data) & 0xffffffff))
w, h, rgb = 240, 160, (63, 81, 181)
raw = b''
for _ in range(h):
    raw += b'\x00' + bytes(rgb) * w
sys.stdout.buffer.write(
    b'\x89PNG\r\n\x1a\n'
    + chunk(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 2, 0, 0, 0))
    + chunk(b'IDAT', zlib.compress(raw, 9))
    + chunk(b'IEND', b''))
PY
PNG_BYTES=$(stat -c %s /tmp/_media_color.png)
BODY=$(curl -s -X POST "$BASE/api/v1/media/presign" -H "$AUTH" \
  -H 'Content-Type: application/json' \
  -d "{\"type\":\"IMAGE\",\"mime\":\"image/png\",\"size\":$PNG_BYTES}")
PNG_ID=$(echo "$BODY" | jget '["data"]["assetId"]')
PNG_URL=$(echo "$BODY" | jget '["data"]["uploadUrl"]')
check "真 PNG presign 200（assetId 非空）" "True" \
  "$([ -n "$PNG_ID" ] && [ "$PNG_ID" != "None" ] && echo True || echo False)"
PNG_PUT=$(curl -s -o /dev/null -w '%{http_code}' -X PUT "$PNG_URL" \
  -H 'Content-Type: image/png' --data-binary @/tmp/_media_color.png)
check "真 PNG 真 PUT 进桶" "200" "$PNG_PUT"
BODY=$(curl -s -X POST "$BASE/api/v1/media/$PNG_ID/complete" -H "$AUTH" \
  -H 'Content-Type: application/json' -d "{\"size\":$PNG_BYTES}")
check "真 PNG complete 后 READY" "READY" "$(echo "$BODY" | jget '["data"]["status"]')"
check "PNG 宽度从 IHDR 解析出 240" "240" "$(echo "$BODY" | jget '["data"]["width"]')"
check "PNG 高度从 IHDR 解析出 160" "160" "$(echo "$BODY" | jget '["data"]["height"]')"

BODY=$(curl -s -w '\n%{http_code}' -X POST \
  "$BASE/api/v1/media/$PNG_ID/analyze?analysisType=DESCRIBE&agentId=$AGENT_ID" \
  -H "$AUTH" -H 'Content-Type: application/json' -d '{"prompt":"用一句话描述这张图"}')
ACODE=$(echo "$BODY" | tail -1)
AJ=$(echo "$BODY" | sed '$d')
check "analyze HTTP 200" "200" "$ACODE"
check "analyze code=0" "0" "$(echo "$AJ" | jget '["code"]')"
# 契约值是 SUCCESS（D-099：库 SUCCEEDED → 契约 SUCCESS），库侧仍叫 SUCCEEDED，
# 下面那条 media_analysis 断言查的是库，所以两边写法不同不是笔误。
check "analyze status=SUCCESS（契约值）" "SUCCESS" "$(echo "$AJ" | jget '["data"]["status"]')"
check_true "analyze 返回了非空描述（真的看到了图，不是空串）" \
  "$(echo "$AJ" | python3 -c "
import sys,json
t=(json.load(sys.stdin).get('data') or {}).get('resultText') or ''
print('True' if len(t.strip()) > 1 else 'False')
" 2>/dev/null)"
check_true "analyze 的描述不含思维链残留（reasoning 兜底没被当正文）" \
  "$(echo "$AJ" | python3 -c "
import sys,json
t=(json.load(sys.stdin).get('data') or {}).get('resultText') or ''
bad = ('我需要' in t) or ('用户说' in t) or ('用户要求' in t) or ('思考' in t)
print('False' if bad else 'True')
" 2>/dev/null)"
check "成功也被记进 media_analysis（可追溯）" "SUCCEEDED" \
  "$(psql "SELECT status FROM media_analysis WHERE media_id = $PNG_ID AND analysis_type = 'IMAGE_DESCRIBE' AND status = 'SUCCEEDED' ORDER BY id DESC LIMIT 1" | tr -d ' ')"
# 同 media + 同 analysisType 只能有一行（ux_media_analysis 部分唯一索引）：
# 再调一次必须走 upsert 而不是插入第二行。
curl -s -X POST "$BASE/api/v1/media/$PNG_ID/analyze?analysisType=DESCRIBE&agentId=$AGENT_ID" \
  -H "$AUTH" -H 'Content-Type: application/json' -d '{"prompt":"再描述一次"}' >/dev/null
check "同类型重复分析走 upsert（仍只有 1 行）" "1" \
  "$(psql "SELECT count(*) FROM media_analysis WHERE media_id = $PNG_ID AND analysis_type = 'IMAGE_DESCRIBE'" | tr -d ' ')"
check "QA 缺 prompt 报 1001" "1001" \
  "$(curl -s -X POST "$BASE/api/v1/media/$PNG_ID/analyze?analysisType=QA&agentId=$AGENT_ID" \
     -H "$AUTH" -H 'Content-Type: application/json' -d '{}' | jget '["code"]')"
check "非法 analysisType 报 1001" "1001" \
  "$(curl -s -X POST "$BASE/api/v1/media/$PNG_ID/analyze?analysisType=WRONG&agentId=$AGENT_ID" \
     -H "$AUTH" -H 'Content-Type: application/json' -d '{}' | jget '["code"]')"
BODY=$(curl -s "$BASE/api/v1/media/$PNG_ID/analysis" -H "$AUTH")
check "分析列表 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "分析列表至少 1 条" "True" \
  "$([ "$(echo "$BODY" | jlen '["data"]["items"]')" -ge 1 ] 2>/dev/null && echo True || echo False)"
check_true "分析列表里的错误摘要不含绝对路径" \
  "$(echo "$BODY" | python3 -c "
import sys,json
d=json.load(sys.stdin)
txt=json.dumps(d, ensure_ascii=False)
bad = ('/home/' in txt) or ('/var/' in txt) or ('C:\\\\\\\\' in txt)
print('False' if bad else 'True')
" 2>/dev/null)"

echo "=== 9 音频：presign → PUT → complete ==="
head -c 6000 /dev/urandom > /tmp/_media_audio.m4a
AU_BYTES=$(stat -c %s /tmp/_media_audio.m4a)
BODY=$(curl -s -X POST "$BASE/api/v1/media/presign" -H "$AUTH" -H 'Content-Type: application/json' \
  -d "{\"type\":\"AUDIO\",\"mime\":\"audio/m4a\",\"size\":$AU_BYTES,\"durationMs\":4200}")
AU_ID=$(echo "$BODY" | jget '["data"]["assetId"]')
AU_URL=$(echo "$BODY" | jget '["data"]["uploadUrl"]')
check "音频 presign 拿到 assetId" "True" \
  "$([ -n "$AU_ID" ] && [ "$AU_ID" != "None" ] && echo True || echo False)"
check "音频真 PUT 200" "200" \
  "$(curl -s -o /dev/null -w '%{http_code}' -X PUT "$AU_URL" \
     -H 'Content-Type: audio/m4a' --data-binary @/tmp/_media_audio.m4a)"
BODY=$(curl -s -X POST "$BASE/api/v1/media/$AU_ID/complete" -H "$AUTH" \
  -H 'Content-Type: application/json' -d "{\"size\":$AU_BYTES,\"durationMs\":4200}")
check "音频 complete READY" "READY" "$(echo "$BODY" | jget '["data"]["status"]')"
check "音频 mediaType=AUDIO" "AUDIO" "$(echo "$BODY" | jget '["data"]["mediaType"]')"
check "音频时长落库 4200" "4200" "$(echo "$BODY" | jget '["data"]["durationMs"]')"

echo "=== 10 转写：平台无 ASR，必须 1806 而不是伪造文本 ==="
BODY=$(curl -s -w '\n%{http_code}' -X POST "$BASE/api/v1/media/$AU_ID/transcribe?agentId=$AGENT_ID" \
  -H "$AUTH" -H 'Content-Type: application/json' -d '{}')
check "transcribe HTTP 503" "503" "$(echo "$BODY" | tail -1)"
check "transcribe 报 1806" "1806" "$(echo "$BODY" | sed '$d' | jget '["code"]')"
check "没有留下注定失败的转写行（先探路由再建任务）" "0" \
  "$(psql "SELECT count(*) FROM audio_processing_job WHERE media_id = $AU_ID" | tr -d ' ')"
check "GET transcription 报 1808（从未发起过）" "1808" \
  "$(curl -s "$BASE/api/v1/media/$AU_ID/transcription" -H "$AUTH" | jget '["code"]')"
check "对图片转写报 1802（类型不对）" "1802" \
  "$(curl -s -X POST "$BASE/api/v1/media/$IMG_ID/transcribe?agentId=$AGENT_ID" \
     -H "$AUTH" -H 'Content-Type: application/json' -d '{}' | jget '["code"]')"

echo "=== 11 语音合成：平台无 TTS，1807 且文本仍可读（AC-MM-04）==="
BODY=$(curl -s -w '\n%{http_code}' -X POST "$BASE/api/v1/conversations" -H "$AUTH" \
  -H 'Content-Type: application/json' -d "{\"agentId\":$AGENT_ID,\"title\":\"媒体冒烟会话\"}")
CONV_ID=$(echo "$BODY" | sed '$d' | jget '["data"]["id"]')
check "建会话 201" "201" "$(echo "$BODY" | tail -1)"
BODY=$(curl -s -m 90 -X POST "$BASE/api/v1/conversations/$CONV_ID/messages" -H "$AUTH" \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: media-smoke-msg-0001' \
  -d '{"content":"请用一句话说明你是谁。","stream":false}')
ASST_ID=$(echo "$BODY" | jget '["data"]["assistantMessageId"]')
check "对话成功（真打上游）" "0" "$(echo "$BODY" | jget '["code"]')"
check_true "拿到 assistantMessageId" \
  "$([ -n "$ASST_ID" ] && [ "$ASST_ID" != "None" ] && echo True || echo False)"
check "消息正文确实可读（AC-MM-04 的前提）" "True" \
  "$([ -n "$(psql "SELECT content FROM message WHERE id = $ASST_ID")" ] && echo True || echo False)"
BODY=$(curl -s -w '\n%{http_code}' -X POST "$BASE/api/v1/messages/$ASST_ID/speech?agentId=$AGENT_ID" \
  -H "$AUTH" -H 'Content-Type: application/json' -d '{}')
check "speech HTTP 503" "503" "$(echo "$BODY" | tail -1)"
check "speech 报 1807" "1807" "$(echo "$BODY" | sed '$d' | jget '["code"]')"
check "没有留下注定失败的合成行" "0" \
  "$(psql "SELECT count(*) FROM speech_generation WHERE message_id = $ASST_ID" | tr -d ' ')"
check "GET speech 也报 1807（没合成过）" "1807" \
  "$(curl -s "$BASE/api/v1/messages/$ASST_ID/speech" -H "$AUTH" | jget '["code"]')"

echo "=== 12 引用计数：消息带图 → +1 → 1809；硬删会话 → -1 → 可删 ==="
# 这一节不手改库。ref_count 是唯一能拦住「删掉还在被消息用的图」的东西，
# 如果它是靠 psql 手工拨出来的，那断言证明的只是「读它并拒绝」这半条，
# 而「谁把它加上去」从来没被验证过（本项目确实出现过两边都没人改的时期）。
BODY=$(curl -s -X POST "$BASE/api/v1/conversations" -H "$AUTH" \
  -H 'Content-Type: application/json' -d "{\"agentId\":$AGENT_ID,\"title\":\"媒体引用会话\"}")
REF_CONV=$(echo "$BODY" | jget '["data"]["id"]')
# 【为什么用 PNG_ID 而不是第 5 节那张 JPEG】图片现在会真的发给上游（D-119），
# 那张手工 stub 解不了码，上游会 400，这一节就变成了在测错误路径。
BODY=$(curl -s -m 90 -X POST "$BASE/api/v1/conversations/$REF_CONV/messages" -H "$AUTH" \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: media-smoke-ref-0001' \
  -d "{\"content\":\"这张图是什么颜色？只回答颜色。\",\"stream\":false,\"mediaAssetIds\":[$PNG_ID]}")
check "带图对话成功（真打上游）" "0" "$(echo "$BODY" | jget '["code"]')"
# 断言模型真的看见了图，而不是「接口 200 就算过」：这张 PNG 是纯色 (63,81,181)，
# 不把图发给上游时模型只会瞎猜，「成功」照样绿——本项目就是这么漏掉 D-119 的。
# 同步响应只回 assistantMessageId（不回正文），所以正文要从库里读。
REF_ASST=$(echo "$BODY" | jget '["data"]["assistantMessageId"]')
REF_TEXT=$(psql "SELECT content FROM message WHERE id = $REF_ASST" | tr -d '\n')
check_true "带图对话的回复认得出颜色（证明图片真的发到了上游）" \
  "$(python3 -c "
import sys
c = '''$REF_TEXT'''
keys = ('蓝', '紫', '靛')
print('True' if any(k in c for k in keys) else 'False')
" 2>/dev/null)"
REF_N=$(psql "SELECT ref_count FROM media_asset WHERE id = $PNG_ID" | tr -d ' ')
check "消息携带媒体后 ref_count=1" "1" "$REF_N"
BODY=$(curl -s -w '\n%{http_code}' -X DELETE "$BASE/api/v1/media/$PNG_ID" -H "$AUTH")
check "被引用删除 HTTP 409" "409" "$(echo "$BODY" | tail -1)"
check "被引用删除报 1809" "1809" "$(echo "$BODY" | sed '$d' | jget '["code"]')"
check_true "1809 带 refCount（客户端能解释原因）" \
  "$(echo "$BODY" | sed '$d' | jget '["data"]["refCount"]' | python3 -c "
import sys
print('True' if sys.stdin.read().strip() == '1' else 'False')
" 2>/dev/null)"
BODY=$(curl -s -w '\n%{http_code}' -X DELETE "$BASE/api/v1/conversations/$REF_CONV?mode=hard" -H "$AUTH")
check "硬删会话 200" "200" "$(echo "$BODY" | tail -1)"
REF_N=$(psql "SELECT ref_count FROM media_asset WHERE id = $PNG_ID" | tr -d ' ')
check "硬删会话后 ref_count 归零（否则这张图永远删不掉）" "0" "$REF_N"

echo "=== 13 删除：软删 + 建清理任务 + worker 真删对象 ==="
check "删除媒体 200" "0" \
  "$(curl -s -X DELETE "$BASE/api/v1/media/$IMG_ID" -H "$AUTH" | jget '["code"]')"
check "media_asset 已软删" "1" \
  "$(psql "SELECT count(*) FROM media_asset WHERE id = $IMG_ID AND deleted_at IS NOT NULL" | tr -d ' ')"
check "建了 MEDIA_CLEANUP 任务" "1" \
  "$(psql "SELECT count(*) FROM media_cleanup_task WHERE media_id = $IMG_ID AND reason = 'USER_DELETED'" | tr -d ' ')"
check "重复删除幂等 0" "0" \
  "$(curl -s -X DELETE "$BASE/api/v1/media/$IMG_ID" -H "$AUTH" | jget '["code"]')"
CLEAN_STATE=""
for _ in $(seq 1 60); do
  CLEAN_STATE=$(psql "SELECT status FROM media_cleanup_task WHERE media_id = $IMG_ID ORDER BY id DESC LIMIT 1" | tr -d ' ')
  [ "$CLEAN_STATE" = "SUCCEEDED" ] && break
  [ "$CLEAN_STATE" = "FAILED" ] && break
  sleep 1
done
check "清理任务执行完 SUCCEEDED" "SUCCEEDED" "$CLEAN_STATE"
check "清理任务记了 before/after 引用数" "0" \
  "$(psql "SELECT after_count FROM media_cleanup_task WHERE media_id = $IMG_ID ORDER BY id DESC LIMIT 1" | tr -d ' ')"
# 只看 returncode 不够：别名配错时 mc 会被 403 拒绝，同样非 0，
# 于是「对象已删掉」会在根本没查成功的情况下变绿。必须看输出里的
# status=success 与 NoSuchKey 才分别是「还在」与「真没了」。
check_true "对象真的从桶里删掉了（不是只改了库）" \
  "$(OBJ_KEY="$OBJ_KEY" python3 -c "
import os,subprocess,json
k=os.environ['OBJ_KEY']
r=subprocess.run(['docker','exec','diewei-minio','mc','stat','--json','probe/diewei/'+k],
                 capture_output=True,text=True)
out=r.stdout.strip()
try:
    obj=json.loads(out)
except Exception:
    print('False'); raise SystemExit
print('False' if obj.get('status')=='success' else 'True')
" 2>/dev/null)"

echo "=== 14 跨租户：别人的媒体一律 1801（不泄露存在性）==="
EMAIL2="md2${STAMP}@example.com"
curl -s -X POST "$BASE/api/v1/auth/register" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL2\",\"password\":\"$PW\",\"displayName\":\"另一个租户\",\"platform\":\"WEB\"}" >/dev/null
psql "UPDATE app_user SET email_verified = TRUE WHERE email_normalized = lower('$EMAIL2')" >/dev/null
ACC2=$(curl -s -X POST "$BASE/api/v1/auth/login" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL2\",\"password\":\"$PW\",\"deviceId\":\"mddevice00000002\",\"platform\":\"WEB\"}" \
  | jget '["data"]["accessToken"]')
check "跨租户读音频 1801" "1801" \
  "$(curl -s "$BASE/api/v1/media/$AU_ID" -H "Authorization: Bearer $ACC2" | jget '["code"]')"
check "跨租户删音频 1801" "1801" \
  "$(curl -s -X DELETE "$BASE/api/v1/media/$AU_ID" -H "Authorization: Bearer $ACC2" | jget '["code"]')"
check "跨租户查转写 1801" "1801" \
  "$(curl -s "$BASE/api/v1/media/$AU_ID/transcription" -H "Authorization: Bearer $ACC2" | jget '["code"]')"

echo "=== 15 审计落库 ==="
check_true "有 media.* 审计行" \
  "$([ "$(psql "SELECT count(*) FROM audit_log WHERE tenant_id = $TID AND action LIKE 'media.%'")" -gt 0 ] 2>/dev/null && echo True || echo False)"
check "审计 detail 不含完整预签名 URL" "0" \
  "$(psql "SELECT count(*) FROM audit_log WHERE tenant_id = $TID AND detail::text LIKE '%X-Amz-Signature%'" | tr -d ' ')"

echo "=== 16 日志：无预期外 ERROR ==="
# ASR/TTS 的 1806/1807 在「先探路由再建任务」的设计下根本不该走到 worker；
# analyze 改 base64 后走成功路径，失败分支只在真出错时才记 WARN。两边都不该有 ERROR。
check "api 无 ERROR" "0" "$(grep -c ' ERROR ' "$API_LOG" 2>/dev/null | head -1)"
# MEMORY_EXTRACT 的 ERROR 来自网关「非流式请求被中断」，与本批媒体链路无关，
# 且它由 dialogue 触发、不排除的话这条断言会在任何上游抖动时变红。
check "worker 无媒体相关 ERROR" "0" \
  "$(grep ' ERROR ' "$WORKER_LOG" 2>/dev/null | grep -v 'jobType=MEMORY_EXTRACT' | wc -l | tr -d ' ')"
# 反向断言：成功路径不该打出「图片分析上游失败」这条 WARN。
# 留着它是为了将来真有人把 base64 改回 URL 时这条会立刻变红。
check "analyze 走的是成功路径（没有上游失败 WARN）" "0" \
  "$(grep -c '图片分析上游失败' "$API_LOG" 2>/dev/null | head -1)"

echo
echo "==== 结果 PASS=$pass FAIL=$fail ===="
[ "$fail" = "0" ] && exit 0 || exit 1
