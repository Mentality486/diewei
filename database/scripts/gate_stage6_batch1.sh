#!/usr/bin/env bash
# 阶段 6 第 1 批完整门禁：单测 + 两阶段 Maven + ArchUnit + 冒烟
set -uo pipefail
cd /home/wangchong/projects/diewei/diewei-server || exit 1

echo "===== 1 单测（mvn test，全 reactor） ====="
mvn -o -B test > /tmp/_g1.log 2>&1
R1=$?
grep -E "Tests run:.*in com\.diewei|Tests run: [0-9]+, Failures" /tmp/_g1.log | tail -8
echo "GATE1_TEST_EXIT=$R1"

echo
echo "===== 2 clean package（兄弟模块为 jar，ArchUnit 的另一种依赖形态） ====="
mvn -o -B clean package > /tmp/_g2.log 2>&1
R2=$?
grep -E "Tests run:.*in com\.diewei|BUILD" /tmp/_g2.log | tail -8
echo "GATE2_PKG_EXIT=$R2"
ls -la diewei-boot/target/diewei-boot-1.0.0-SNAPSHOT.jar 2>/dev/null | awk '{print "JAR_BYTES="$5}'

echo
echo "===== 3 生成器一致性（错误码 + OpenAPI） ====="
cd /home/wangchong/projects/diewei || exit 1
python3 tools/codegen/gen_java_errorcode.py --check > /tmp/_g3.log 2>&1
echo "GATE3_ERRCODE_EXIT=$?"
tail -2 /tmp/_g3.log
python3 tools/api/gen_openapi.py --check >> /tmp/_g3.log 2>&1
echo "GATE3_OPENAPI_EXIT=$?"
tail -2 /tmp/_g3.log

echo
echo "===== 4 前端 pnpm build ====="
cd /home/wangchong/projects/diewei/diewei-admin-web || exit 1
export PATH="$HOME/.npm-global/bin:$PATH"
pnpm build > /tmp/_g4.log 2>&1
echo "GATE4_ADMIN_BUILD_EXIT=$?"
grep -E "built in|error" /tmp/_g4.log | tail -3

echo
echo "===== 5 Flutter analyze + test ====="
cd /home/wangchong/projects/diewei/diewei-app || exit 1
export PATH="$HOME/flutter/bin:$PATH"
flutter analyze > /tmp/_g5.log 2>&1
echo "GATE5_ANALYZE_EXIT=$?"
tail -2 /tmp/_g5.log
flutter test > /tmp/_g5b.log 2>&1
echo "GATE5_TEST_EXIT=$?"
tail -2 /tmp/_g5b.log

echo
echo "ALL_DONE"
