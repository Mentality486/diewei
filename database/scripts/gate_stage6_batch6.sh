#!/usr/bin/env bash
# 阶段 6 第 6 批（记忆与用户认知 + 人格生成 + 异步链路）出厂门禁。
#
# 八组：单测 / 打包与架构 / 契约生成物一致 / 管理后台构建 / App 静态检查 /
#       记忆域冒烟（15 端点 + 人格生成 SSE）/ worker 异步链路冒烟 / 上游网关连通性。
#
# 第 1 组与第 2 组刻意分开：ArchitectureTest 在 test 阶段看到的是兄弟模块的
# target/classes 目录，在 package 阶段看到的是 jar，两者可见性不同。
# 阶段 5 踩过「mvn test 绿而 mvn clean package 红」，所以这里两道都跑。
#
# 第 6/7 组依赖第 2 组的 jar，顺序不能反，否则测的是上一版产物。
# 第 7 组还会真起 driver：api 与 worker 共用同一个 fat jar，靠 profile 区分，
# 所以它同时也是「runtime.role 隔离是否真的生效」的证据。
#
# 第 8 组单独验一次上游：第 6/7 组里若有失败，这一组能立刻区分
# 「代码错了」还是「3425 网关没开」。本批还有一个**已知环境缺口**：
# 3425 网关没有 embeddings 端点，所以 EMBEDDING 任务必然 1509 失败——
# 第 7 组不断言向量化成功，只断言它「明确失败且不卡死」。
set -u
ROOT=/home/wangchong/projects/diewei
GATEWAY_URL=${DIEWEI_GATEWAY_URL:-http://127.0.0.1:3425}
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
mvn -o -B test > /tmp/g6_t1.log 2>&1
GATE1=$?
grep -E '^\[INFO\] Tests run:|^\[ERROR\] Tests run:' /tmp/g6_t1.log | tail -12
echo "GATE1_TEST_EXIT=$GATE1"

echo "===== 2/8 打包（clean package） ====="
mvn -o -B clean package -DskipTests > /tmp/g6_t2.log 2>&1
GATE2=$?
echo "GATE2_PKG_EXIT=$GATE2"
if [ "$GATE2" = "0" ]; then
  ls -la diewei-boot/target/*.jar | awk '{print "JAR_BYTES="$5}'
else
  tail -20 /tmp/g6_t2.log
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
pnpm build > /tmp/g6_t4.log 2>&1
GATE4=$?
tail -3 /tmp/g6_t4.log
echo "GATE4_ADMIN_BUILD_EXIT=$GATE4"

echo "===== 5/8 App 静态检查与测试 ====="
cd "$ROOT/diewei-app" || exit 1
export PATH="$HOME/flutter/bin:$PATH"
export PUB_HOSTED_URL=https://pub.flutter-io.cn
export FLUTTER_STORAGE_BASE_URL=https://storage.flutter-io.cn
flutter analyze > /tmp/g6_t5a.log 2>&1
GATE5A=$?
tail -2 /tmp/g6_t5a.log
flutter test > /tmp/g6_t5b.log 2>&1
GATE5B=$?
tail -2 /tmp/g6_t5b.log
echo "GATE5A_ANALYZE=$GATE5A GATE5B_TEST=$GATE5B"

echo "===== 6/8 冒烟：记忆域 15 端点 + 人格生成 SSE（smoke_memory.sh） ====="
bash "$ROOT/database/scripts/smoke_memory.sh" > /tmp/g6_t6.log 2>&1
GATE6=$?
grep -E '^(FAIL|==== 结果)' /tmp/g6_t6.log | tail -12
echo "GATE6_MEMORY_SMOKE_EXIT=$GATE6"

echo "===== 7/8 冒烟：worker 异步链路端到端（smoke_worker.sh，32 条断言） ====="
bash "$ROOT/database/scripts/smoke_worker.sh" > /tmp/g6_t7.log 2>&1
GATE7=$?
grep -E '^(FAIL|==== 结果)' /tmp/g6_t7.log | tail -12
echo "GATE7_WORKER_SMOKE_EXIT=$GATE7"

echo "===== 8/8 上游网关连通性（$GATEWAY_URL） ====="
# 3425 网关没有 /health 也没有 /status（实测均 404），探活只能用 /v1/models。
GW_CODE=$(curl -s -o /tmp/g6_gw.json -w '%{http_code}' --max-time 10 "$GATEWAY_URL/v1/models")
GATE8=1
if [ "$GW_CODE" = "200" ]; then
  MODELS=$(python3 -c "import json;d=json.load(open('/tmp/g6_gw.json'));print(','.join(m['id'] for m in d.get('data',[])))" 2>/dev/null)
  if [ -n "$MODELS" ]; then
    echo "GATEWAY_MODELS=$MODELS"
    GATE8=0
  else
    echo "GATEWAY_EMPTY_MODEL_LIST"
  fi
else
  echo "GATEWAY_HTTP=$GW_CODE（若第 6/7 组同时失败，先起网关再看代码）"
fi
# 记录本批的已知环境缺口：有 embeddings 端点就顺手记一笔，没有也**不算门禁失败**
# ——它只影响向量检索质量，不影响记忆读写与删除（第 6/7 组已各自验过）。
EMB_CODE=$(curl -s -o /tmp/g6_emb.json -w '%{http_code}' --max-time 10 \
  -X POST "$GATEWAY_URL/v1/embeddings" -H 'Content-Type: application/json' \
  -d '{"model":"text-embedding-3-small","input":"probe"}')
echo "EMBEDDINGS_ENDPOINT_HTTP=$EMB_CODE（非 200 属已知环境缺口：向量化待真实上游，见 RISK_REGISTER）"
echo "GATE8_GATEWAY_EXIT=$GATE8"

echo
echo "==== 汇总 ===="
echo "1 单测      $GATE1"
echo "2 打包      $GATE2"
echo "3 契约      $GATE3A/$GATE3B/$GATE3C"
echo "4 后台      $GATE4"
echo "5 App       $GATE5A/$GATE5B"
echo "6 记忆冒烟  $GATE6"
echo "7 worker冒烟 $GATE7"
echo "8 上游网关  $GATE8"
FAILED=0
for v in "$GATE1" "$GATE2" "$GATE3A" "$GATE3B" "$GATE3C" "$GATE4" "$GATE5A" "$GATE5B" "$GATE6" "$GATE7" "$GATE8"; do
  [ "$v" = "0" ] || FAILED=1
done
if [ "$FAILED" = "0" ]; then echo "ALL_GATES_PASSED"; else echo "SOME_GATES_FAILED"; fi
exit $FAILED
