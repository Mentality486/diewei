#!/usr/bin/env bash
# 阶段 6 第 2 批（限流 + 会话安全加固）五组门禁。
# 与第 1 批同构：故意不合并成一条 mvn —— 两阶段的依赖形态不同，
# ArchUnit 的规则可见性会变（见 ArchitectureTest 类注释）。
set -uo pipefail
cd /home/wangchong/projects/diewei || exit 1
export PATH="$HOME/.npm-global/bin:$HOME/flutter/bin:$PATH"

echo "=== 门禁 1：mvn test（全 reactor） ==="
( cd diewei-server && mvn -o -B test ) 2>&1 | tail -25
GATE1=${PIPESTATUS[0]}
echo "GATE1_TEST_EXIT=$GATE1"

echo
echo "=== 门禁 2：mvn clean package ==="
( cd diewei-server && mvn -o -B clean package -DskipTests ) 2>&1 | tail -12
GATE2=${PIPESTATUS[0]}
echo "GATE2_PKG_EXIT=$GATE2"
ls -la diewei-server/diewei-boot/target/diewei-boot-*.jar 2>/dev/null | awk '{print "JAR_BYTES="$5}'

echo
echo "=== 门禁 3：生成器一致性 ==="
python3 tools/codegen/gen_java_errorcode.py --check
GATE3A=$?
python3 tools/codegen/gen_rate_policies.py --check
GATE3B=$?
python3 tools/api/gen_openapi.py --check
GATE3C=$?
echo "GATE3_EXIT=$((GATE3A + GATE3B + GATE3C))"

echo
echo "=== 门禁 4：管理后台构建 ==="
( cd diewei-admin-web && pnpm build ) 2>&1 | tail -6
echo "GATE4_ADMIN_BUILD_EXIT=${PIPESTATUS[0]}"

echo
echo "=== 门禁 5：Flutter 静态检查与测试 ==="
( cd diewei-app && flutter analyze ) 2>&1 | tail -4
echo "GATE5A_ANALYZE_EXIT=${PIPESTATUS[0]}"
( cd diewei-app && flutter test ) 2>&1 | tail -4
echo "GATE5B_TEST_EXIT=${PIPESTATUS[0]}"

echo
echo "ALL_DONE"
