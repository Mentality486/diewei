#!/usr/bin/env bash
# 阶段 6 第 7 批（知识库与媒体）出厂门禁。
#
# 八组：单测 / 打包与架构 / 契约生成物一致 / 管理后台构建 / App 静态检查 /
#       知识库冒烟（11 端点 + 解析与切块链路）/ 媒体与语音冒烟（10 端点）/
#       上游网关与对象存储连通性。
#
# 第 1 组与第 2 组刻意分开：ArchitectureTest 在 test 阶段看到的是兄弟模块的
# target/classes 目录，在 package 阶段看到的是 jar，两者可见性不同。
#
# 第 6/7 组依赖第 2 组的 jar，顺序不能反，否则测的是上一版产物。
# 这两组还会真起 api 与 worker：它们共用同一个 fat jar，靠 profile 区分，
# 所以同时也是「runtime.role 隔离仍然生效」的证据。
#
# 第 8 组单独验外部依赖：3425 网关与 MinIO。第 6/7 组若有失败，
# 这一组能立刻区分「代码错了」还是「桶没了 / 网关没开」。
# 本批有**两个已知环境缺口**（见 RISK_REGISTER）：
#   ①3425 没有 embeddings 端点 → 文档向量化必然 1509 失败。第 6 组因此只断言
#     「检索明确报 1509 且不 500」「向量化失败不污染解析状态」，不断言向量成功；
#   ②R-EXT-10 曾判「网关不接受图片输入」，2026-12-07 复测推翻：base64 与公网
#     URL 都能识图，只有私网 URL（MinIO 127.0.0.1:9000）拉不到。图片链路已改
#     base64 内联（D-118），故第 7 组现在断言「分析真的成功、正文认得出颜色」，
#     不再只断言「错误可解释」。
set -u
ROOT=/home/wangchong/projects/diewei
GATEWAY_URL=${DIEWEI_GATEWAY_URL:-http://127.0.0.1:3425}
S3_URL=${DIEWEI_S3_ENDPOINT:-http://127.0.0.1:9000}
S3_BUCKET=${DIEWEI_S3_BUCKET:-diewei}
cd "$ROOT/diewei-server" || exit 1

# 服务必须停着打包：mvn clean package 在服务运行中执行会让 fat jar 的懒加载类
# 抛 ClassNotFoundException，请求线程静默消失。先停在跑的两个角色。
pkill -f 'diewei-boot-1.0.0-SNAPSHOT.jar' 2>/dev/null
for _ in $(seq 1 30); do
  pgrep -f 'diewei-boot-1.0.0-SNAPSHOT.jar' >/dev/null 2>&1 || break
  sleep 1
done
pkill -9 -f 'diewei-boot-1.0.0-SNAPSHOT.jar' 2>/dev/null
sleep 1

echo "===== 1/8 单测（含 ArchUnit AR-01~AR-08） ====="
mvn -o -B test > /tmp/g7_t1.log 2>&1
GATE1=$?
grep -E '^\[INFO\] Tests run:|^\[ERROR\] Tests run:' /tmp/g7_t1.log | tail -12
echo "GATE1_TEST_EXIT=$GATE1"

echo "===== 2/8 打包（clean package） ====="
mvn -o -B clean package -DskipTests > /tmp/g7_t2.log 2>&1
GATE2=$?
echo "GATE2_PKG_EXIT=$GATE2"
if [ "$GATE2" = "0" ]; then
  ls -la diewei-boot/target/*.jar | awk '{print "JAR_BYTES="$5}'
else
  tail -20 /tmp/g7_t2.log
fi

echo "===== 3/8 契约与生成物一致性 ====="
cd "$ROOT" || exit 1
python3 tools/codegen/gen_java_errorcode.py --check
GATE3A=$?
python3 tools/codegen/gen_rate_policies.py --check
GATE3B=$?
python3 tools/api/gen_openapi.py --check
GATE3C=$?
echo "GATE3A_ERRCODE=$GATE3A GATE3B_RATE=$GATE3B GATE3C_OPENAPI=$GATE3C"

echo "===== 4/8 管理后台构建 ====="
cd "$ROOT/diewei-admin-web" || exit 1
export PATH="$HOME/.npm-global/bin:$PATH"
pnpm build > /tmp/g7_t4.log 2>&1
GATE4=$?
tail -3 /tmp/g7_t4.log
echo "GATE4_ADMIN_BUILD_EXIT=$GATE4"

echo "===== 5/8 App 静态检查与测试 ====="
cd "$ROOT/diewei-app" || exit 1
export PATH="$HOME/flutter/bin:$PATH"
export PUB_HOSTED_URL=https://pub.flutter-io.cn
export FLUTTER_STORAGE_BASE_URL=https://storage.flutter-io.cn
flutter analyze > /tmp/g7_t5a.log 2>&1
GATE5A=$?
tail -2 /tmp/g7_t5a.log
flutter test > /tmp/g7_t5b.log 2>&1
GATE5B=$?
tail -2 /tmp/g7_t5b.log
echo "GATE5A_ANALYZE=$GATE5A GATE5B_TEST=$GATE5B"

echo "===== 6/8 冒烟：知识库 11 端点 + 解析切块链路（smoke_knowledge.sh） ====="
bash "$ROOT/database/scripts/smoke_knowledge.sh" > /tmp/g7_t6.log 2>&1
GATE6=$?
grep -E '^(FAIL|==== 结果)' /tmp/g7_t6.log | tail -12
echo "GATE6_KNOWLEDGE_SMOKE_EXIT=$GATE6"

echo "===== 7/8 冒烟：媒体与语音 10 端点（smoke_media.sh） ====="
bash "$ROOT/database/scripts/smoke_media.sh" > /tmp/g7_t7.log 2>&1
GATE7=$?
grep -E '^(FAIL|==== 结果)' /tmp/g7_t7.log | tail -12
echo "GATE7_MEDIA_SMOKE_EXIT=$GATE7"

echo "===== 8/8 外部依赖：上游网关（$GATEWAY_URL）+ 对象存储（$S3_URL） ====="
# 3425 网关没有 /health 也没有 /status（实测均 404），探活只能用 /v1/models。
GW_CODE=$(curl -s -o /tmp/g7_gw.json -w '%{http_code}' --max-time 10 "$GATEWAY_URL/v1/models")
GATE8A=1
if [ "$GW_CODE" = "200" ]; then
  MODELS=$(python3 -c "import json;d=json.load(open('/tmp/g7_gw.json'));print(','.join(m['id'] for m in d.get('data',[])))" 2>/dev/null)
  if [ -n "$MODELS" ]; then
    echo "GATEWAY_MODELS=$MODELS"
    GATE8A=0
  else
    echo "GATEWAY_EMPTY_MODEL_LIST"
  fi
else
  echo "GATEWAY_HTTP=$GW_CODE（若第 6/7 组同时失败，先起网关再看代码）"
fi
# 两个已知缺口的探针：有就记一笔，没有也**不算门禁失败**——
# 它们只影响向量检索与图片分析的可用性，不影响本批的端点行为
# （第 6 组已断言「检索明确 1509」「解析状态不被向量化失败污染」，
#   第 7 组已断言「上游不可用时错误可解释」）。
EMB_CODE=$(curl -s -o /tmp/g7_emb.json -w '%{http_code}' --max-time 10 \
  -X POST "$GATEWAY_URL/v1/embeddings" -H 'Content-Type: application/json' \
  -d '{"model":"text-embedding-3-small","input":"probe"}')
echo "EMBEDDINGS_ENDPOINT_HTTP=$EMB_CODE（非 200 属已知缺口 R-EXT-09：向量化待真实上游）"
# 图片探针用一张**真的** PNG（96x96 纯色），不是 1x1 占位：
# 1x1 透明图会被上游按「解码失败」拒成 400/400101，和「不支持视觉」不可区分，
# 拿它探活会得出相反的结论（这正是 R-EXT-10 当初误判的来源之一）。
VIS_B64=$(python3 - <<'PY'
import base64, struct, zlib
w = h = 96
raw = b''.join(b'\x00' + bytes((63, 81, 181)) * w for _ in range(h))
def chunk(t, d):
    return struct.pack('>I', len(d)) + t + d + struct.pack('>I', zlib.crc32(t + d) & 0xffffffff)
png = (b'\x89PNG\r\n\x1a\n'
       + chunk(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 2, 0, 0, 0))
       + chunk(b'IDAT', zlib.compress(raw, 9))
       + chunk(b'IEND', b''))
print(base64.b64encode(png).decode())
PY
)
VIS_CODE=$(curl -s -o /tmp/g7_vis.json -w '%{http_code}' --max-time 30 \
  -X POST "$GATEWAY_URL/v1/chat/completions" -H 'Content-Type: application/json' \
  -d "{\"model\":\"group/never-stuck\",\"max_tokens\":16,\"messages\":[{\"role\":\"user\",\"content\":[{\"type\":\"text\",\"text\":\"只说这张图的主色调\"},{\"type\":\"image_url\",\"image_url\":{\"url\":\"data:image/png;base64,$VIS_B64\"}}]}]}")
GATE8C=1
if [ "$VIS_CODE" = "200" ]; then
  echo "VISION_INPUT_HTTP=200（base64 识图可用；R-EXT-10 残留缺口只是私网 URL 不被接受）"
  GATE8C=0
else
  echo "VISION_INPUT_HTTP=$VIS_CODE（base64 识图不可用，第 7 组的 analyze 必然也红）"
  head -c 300 /tmp/g7_vis.json
  echo
fi

# 桶必须存在：presign 用的是给具体 key 签名的 PUT，桶不存在时
# 签名能生成但上传 404，第 6/7 组的失败会看起来像代码问题。
S3_CODE=$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 "$S3_URL/minio/health/live")
GATE8B=1
if [ "$S3_CODE" = "200" ]; then
  # 匿名 GET 桶返回 403 是正常的（桶不开公共读）；能拿到 HTTP 码就说明服务在。
  BOOTSTRAP=$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 "$S3_URL/$S3_BUCKET/")
  echo "S3_HEALTH=200 S3_BUCKET_PROBE=$BOOTSTRAP S3_BUCKET=$S3_BUCKET"
  GATE8B=0
else
  echo "S3_HEALTH=$S3_CODE（对象存储不可用，第 6/7 组必然失败）"
fi
GATE8=1
[ "$GATE8A" = "0" ] && [ "$GATE8B" = "0" ] && [ "$GATE8C" = "0" ] && GATE8=0
echo "GATE8_GATEWAY=$GATE8A GATE8_VISION=$GATE8C GATE8_S3=$GATE8B GATE8_EXIT=$GATE8"

echo
echo "==== 汇总 ===="
echo "1 单测        $GATE1"
echo "2 打包        $GATE2"
echo "3 契约        $GATE3A/$GATE3B/$GATE3C"
echo "4 后台        $GATE4"
echo "5 App         $GATE5A/$GATE5B"
echo "6 知识库冒烟  $GATE6"
echo "7 媒体冒烟    $GATE7"
echo "8 外部依赖    $GATE8"
FAILED=0
for v in "$GATE1" "$GATE2" "$GATE3A" "$GATE3B" "$GATE3C" "$GATE4" "$GATE5A" "$GATE5B" "$GATE6" "$GATE7" "$GATE8"; do
  [ "$v" = "0" ] || FAILED=1
done
if [ "$FAILED" = "0" ]; then echo "ALL_GATES_PASSED"; else echo "SOME_GATES_FAILED"; fi
exit $FAILED
