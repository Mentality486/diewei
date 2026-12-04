#!/usr/bin/env bash
# 阶段 6 第 3 批（Agent 与人格）出厂门禁。
#
# 五组分别覆盖：单测 / 打包与架构 / 契约生成物一致 / 管理后台构建 / App 静态检查。
# 第 1 组与第 2 组刻意分开：ArchitectureTest 在 test 阶段看到的是兄弟模块的
# target/classes 目录，在 package 阶段看到的是 jar，两者可见性不同。
# 阶段 5 踩过「mvn test 绿而 mvn clean package 红」，所以这里两道都跑。
set -u
ROOT=/home/wangchong/projects/diewei
cd "$ROOT/diewei-server" || exit 1

echo "===== 1/5 单测（含 ArchUnit AR-01~AR-08） ====="
mvn -o -B test > /tmp/g3_t1.log 2>&1
GATE1=$?
grep -E '^\[INFO\] Tests run:|^\[ERROR\] Tests run:' /tmp/g3_t1.log | tail -8
echo "GATE1_TEST_EXIT=$GATE1"

echo "===== 2/5 打包（clean package） ====="
mvn -o -B clean package -DskipTests > /tmp/g3_t2.log 2>&1
GATE2=$?
echo "GATE2_PKG_EXIT=$GATE2"
if [ "$GATE2" = "0" ]; then
  ls -la diewei-boot/target/*.jar | awk '{print "JAR_BYTES="$5}'
else
  tail -20 /tmp/g3_t2.log
fi

echo "===== 3/5 契约与生成物一致性 ====="
cd "$ROOT" || exit 1
python3 tools/codegen/gen_java_errorcode.py --check
GATE3A=$?
python3 tools/codegen/gen_rate_policies.py --check
GATE3B=$?
python3 tools/api/gen_openapi.py --check
GATE3C=$?
echo "GATE3A_ERRCODE=$GATE3A GATE3B_RATE=$GATE3B GATE3C_OPENAPI=$GATE3C"

echo "===== 4/5 管理后台构建 ====="
cd "$ROOT/diewei-admin-web" || exit 1
export PATH="$HOME/.npm-global/bin:$PATH"
pnpm build > /tmp/g3_t4.log 2>&1
GATE4=$?
tail -3 /tmp/g3_t4.log
echo "GATE4_ADMIN_BUILD_EXIT=$GATE4"

echo "===== 5/5 App 静态检查与测试 ====="
cd "$ROOT/diewei-app" || exit 1
export PATH="$HOME/flutter/bin:$PATH"
export PUB_HOSTED_URL=https://pub.flutter-io.cn
export FLUTTER_STORAGE_BASE_URL=https://storage.flutter-io.cn
flutter analyze > /tmp/g3_t5a.log 2>&1
GATE5A=$?
tail -2 /tmp/g3_t5a.log
flutter test > /tmp/g3_t5b.log 2>&1
GATE5B=$?
tail -2 /tmp/g3_t5b.log
echo "GATE5A_ANALYZE=$GATE5A GATE5B_TEST=$GATE5B"

echo
echo "==== 汇总 ===="
echo "1 单测      $GATE1"
echo "2 打包      $GATE2"
echo "3 契约      $GATE3A/$GATE3B/$GATE3C"
echo "4 后台      $GATE4"
echo "5 App       $GATE5A/$GATE5B"
FAILED=0
for v in "$GATE1" "$GATE2" "$GATE3A" "$GATE3B" "$GATE3C" "$GATE4" "$GATE5A" "$GATE5B"; do
  [ "$v" = "0" ] || FAILED=1
done
if [ "$FAILED" = "0" ]; then echo "ALL_GATES_PASSED"; else echo "SOME_GATES_FAILED"; fi
exit $FAILED
