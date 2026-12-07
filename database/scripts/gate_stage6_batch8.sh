#!/usr/bin/env bash
# 阶段 6 第 8 批（订阅 / 额度 / 用量 / 账号注销）出厂门禁。
#
# 八组：单测 / 打包与架构 / 契约生成物一致 / 管理后台构建 / App 静态检查 /
#       计费冒烟（11 端点 + 注销冷静期 + 真实执行）/ 既有九套冒烟回归 /
#       外部依赖（上游网关 + 对象存储）。
#
# 第 1 组与第 2 组刻意分开：ArchitectureTest 在 test 阶段看到的是兄弟模块的
# target/classes 目录，在 package 阶段看到的是 jar，两者可见性不同。
#
# 第 6/7 组依赖第 2 组的 jar，顺序不能反，否则测的是上一版产物。
#
# 第 7 组是本批的**回归防线**：第 8 批动了四个横切面——
#   ① JobQueue 新增带 tenantId 的重载（定时任务线程没有租户上下文）
#   ② AuthService.refresh 放行 PENDING_DELETION（契约 refresh 端点本来就没有 1113）
#   ③ MeService 的额度与订阅改委托给 QuotaQueryService / SubscriptionService
#   ④ PUBLIC_PATHS 加了 /api/v1/plans（全平台唯一公开业务接口）
# 这四处任何一个写坏，症状都会出现在别的批次（对话、Agent、BYOK、记忆、
# 知识库、媒体、worker），不会出现在本批的冒烟里。所以必须整套跑一遍。
set -u
ROOT=/home/wangchong/projects/diewei
GATEWAY_URL=${DIEWEI_GATEWAY_URL:-http://127.0.0.1:3425}
S3_URL=${DIEWEI_S3_ENDPOINT:-http://127.0.0.1:9000}
S3_BUCKET=${DIEWEI_S3_BUCKET:-diewei}
cd "$ROOT/diewei-server" || exit 1

# 服务必须停着打包：mvn clean package 在服务运行中执行会让 fat jar 的懒加载类
# 抛 ClassNotFoundException，请求线程静默消失。先停在跑的两个角色。
# 注意 pkill 的匹配串要转义点号：写成 'diewei-boot-1.0.0-SNAPSHOT.jar' 会连带
# 把执行它的这条 bash 自己也匹配上。
pkill -f 'diewei-boot-1[.]0[.]0-SNAPSHOT[.]jar' 2>/dev/null
for _ in $(seq 1 30); do
  pgrep -f 'diewei-boot-1[.]0[.]0-SNAPSHOT[.]jar' >/dev/null 2>&1 || break
  sleep 1
done
pkill -9 -f 'diewei-boot-1[.]0[.]0-SNAPSHOT[.]jar' 2>/dev/null
sleep 1

echo "===== 1/8 单测（含 ArchUnit AR-01~AR-08） ====="
mvn -o -B test > /tmp/g8_t1.log 2>&1
GATE1=$?
grep -E '^\[INFO\] Tests run:|^\[ERROR\] Tests run:' /tmp/g8_t1.log | tail -12
echo "GATE1_TEST_EXIT=$GATE1"

echo "===== 2/8 打包（clean package） ====="
mvn -o -B clean package -DskipTests > /tmp/g8_t2.log 2>&1
GATE2=$?
echo "GATE2_PKG_EXIT=$GATE2"
if [ "$GATE2" = "0" ]; then
  ls -la diewei-boot/target/*.jar | awk '{print "JAR_BYTES="$5}'
else
  tail -20 /tmp/g8_t2.log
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
pnpm build > /tmp/g8_t4.log 2>&1
GATE4=$?
tail -3 /tmp/g8_t4.log
echo "GATE4_ADMIN_BUILD_EXIT=$GATE4"

echo "===== 5/8 App 静态检查与测试 ====="
cd "$ROOT/diewei-app" || exit 1
export PATH="$HOME/flutter/bin:$PATH"
export PUB_HOSTED_URL=https://pub.flutter-io.cn
export FLUTTER_STORAGE_BASE_URL=https://storage.flutter-io.cn
flutter analyze > /tmp/g8_t5a.log 2>&1
GATE5A=$?
tail -2 /tmp/g8_t5a.log
flutter test > /tmp/g8_t5b.log 2>&1
GATE5B=$?
tail -2 /tmp/g8_t5b.log
echo "GATE5A_ANALYZE=$GATE5A GATE5B_TEST=$GATE5B"

echo "===== 6/8 冒烟：订阅/额度/用量/账号 11 端点（smoke_billing.sh） ====="
bash "$ROOT/database/scripts/smoke_billing.sh" > /tmp/g8_t6.log 2>&1
GATE6=$?
grep -E '^(FAIL|==== 结果)' /tmp/g8_t6.log | tail -12
echo "GATE6_BILLING_SMOKE_EXIT=$GATE6"

echo "===== 7/8 冒烟：既有九套回归（认证/Agent/模型/对话/BYOK/记忆/worker/额度/知识库/媒体） ====="
# smoke_quota.sh 需要 8080 上的常驻服务，其余自带起停。先用 dev_restart 拉起 8080，
# 跑完不关（它是演示链路的默认后台服务）。
bash "$ROOT/database/scripts/dev_restart.sh" > /tmp/g8_t7a.log 2>&1
GATE7A_RESTART=$?
echo "DEV_RESTART_EXIT=$GATE7A_RESTART pid=$(pgrep -f 'diewei-boot-1[.]0[.]0-SNAPSHOT[.]jar' | head -1)"
GATE7=0
for s in smoke_auth smoke_agent smoke_model smoke_chat smoke_byok smoke_memory smoke_worker smoke_quota smoke_knowledge smoke_media; do
  bash "$ROOT/database/scripts/$s.sh" > "/tmp/g8_t7_$s.log" 2>&1
  rc=$?
  p=$(grep -c '^PASS' "/tmp/g8_t7_$s.log")
  x=$(grep -c '^FAIL' "/tmp/g8_t7_$s.log")
  echo "  $s PASS=$p FAIL=$x EXIT=$rc"
  [ "$rc" = "0" ] || GATE7=1
  [ "$x" = "0" ] || GATE7=1
done
echo "GATE7_REGRESSION_EXIT=$GATE7"

echo "===== 8/8 外部依赖：上游网关（$GATEWAY_URL）+ 对象存储（$S3_URL） ====="
# 3425 网关没有 /health 也没有 /status（实测均 404），探活只能用 /v1/models。
GW_CODE=$(curl -s -o /tmp/g8_gw.json -w '%{http_code}' --max-time 10 "$GATEWAY_URL/v1/models")
GATE8A=1
if [ "$GW_CODE" = "200" ]; then
  MODELS=$(python3 -c "import json;d=json.load(open('/tmp/g8_gw.json'));print(','.join(m['id'] for m in d.get('data',[])))" 2>/dev/null)
  if [ -n "$MODELS" ]; then
    echo "GATEWAY_MODELS=$MODELS"
    GATE8A=0
  else
    echo "GATEWAY_EMPTY_MODEL_LIST"
  fi
else
  echo "GATEWAY_HTTP=$GW_CODE（若第 6/7 组同时失败，先起网关再看代码）"
fi
# 向量化上游仍缺（R-EXT-09）：只记录，不参与判定——
# 第 8 批不碰向量链路，而知识库冒烟已断言「检索明确 1509、状态不被污染」。
EMB_CODE=$(curl -s -o /tmp/g8_emb.json -w '%{http_code}' --max-time 10 \
  -X POST "$GATEWAY_URL/v1/embeddings" -H 'Content-Type: application/json' \
  -d '{"model":"text-embedding-3-small","input":"probe"}')
echo "EMBEDDINGS_ENDPOINT_HTTP=$EMB_CODE（非 200 属已知缺口 R-EXT-09：向量化待真实上游）"

S3_CODE=$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 "$S3_URL/minio/health/live")
GATE8B=1
if [ "$S3_CODE" = "200" ]; then
  BOOTSTRAP=$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 "$S3_URL/$S3_BUCKET/")
  echo "S3_HEALTH=200 S3_BUCKET_PROBE=$BOOTSTRAP S3_BUCKET=$S3_BUCKET"
  GATE8B=0
else
  echo "S3_HEALTH=$S3_CODE（对象存储不可用，知识库与媒体冒烟必然失败）"
fi
GATE8=1
[ "$GATE8A" = "0" ] && [ "$GATE8B" = "0" ] && GATE8=0
echo "GATE8_GATEWAY=$GATE8A GATE8_S3=$GATE8B GATE8_EXIT=$GATE8"

echo
echo "==== 汇总 ===="
echo "1 单测        $GATE1"
echo "2 打包        $GATE2"
echo "3 契约        $GATE3A/$GATE3B/$GATE3C"
echo "4 后台        $GATE4"
echo "5 App         $GATE5A/$GATE5B"
echo "6 计费冒烟    $GATE6"
echo "7 九套回归    $GATE7"
echo "8 外部依赖    $GATE8"
FAILED=0
for v in "$GATE1" "$GATE2" "$GATE3A" "$GATE3B" "$GATE3C" "$GATE4" "$GATE5A" "$GATE5B" "$GATE6" "$GATE7" "$GATE8"; do
  [ "$v" = "0" ] || FAILED=1
done
if [ "$FAILED" = "0" ]; then echo "ALL_GATES_PASSED"; else echo "SOME_GATES_FAILED"; fi
exit $FAILED
