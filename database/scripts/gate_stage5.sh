#!/usr/bin/env bash
# 阶段 5 出口门禁：七道全部通过才允许声称阶段 5 完成。
# 每次改动后端/后台/App 或契约后都应重跑；CI 直接调用本脚本。
# 用法：bash database/scripts/gate_stage5.sh
set -u
export PATH="$HOME/.npm-global/bin:$HOME/flutter/bin:/opt/apache-maven-3.9.9/bin:/usr/local/bin:/usr/bin:/bin"
export PUB_HOSTED_URL=https://pub.flutter-io.cn
export FLUTTER_STORAGE_BASE_URL=https://storage.flutter-io.cn
cd "$HOME/projects/diewei" || exit 1

fail=0
step() { echo; echo "########## $* ##########"; }

# ---------- 1. 错误码生成器一致性 ----------
step "1/7 生成器：ErrorCode.java 与源数据一致"
python3 tools/codegen/gen_java_errorcode.py --check 2>&1 | tail -5
rc=${PIPESTATUS[0]}
echo "rc=$rc"; [ $rc -ne 0 ] && fail=1

# ---------- 2. API 契约生成物一致性 ----------
step "2/7 生成器：docs/04-api 四份与源数据一致"
python3 tools/api/gen_openapi.py --check 2>&1 | tail -8
rc=${PIPESTATUS[0]}
echo "rc=$rc"; [ $rc -ne 0 ] && fail=1

# ---------- 3. 后端编译 + 打包 ----------
step "3/7 后端 mvn clean package"
cd diewei-server || exit 1
mvn -q -B clean package 2>&1 | tail -25
rc=${PIPESTATUS[0]}
echo "mvn_package_rc=$rc"; [ $rc -ne 0 ] && fail=1

echo "--- jar 产物 ---"
ls -lh diewei-boot/target/*.jar 2>/dev/null | awk '{print "  "$5"  "$9}'
echo "--- class 数 ---"
echo "  $(find . -name '*.class' -not -path '*/test-classes/*' | wc -l) main classes"

# ---------- 4. 后端测试（ArchUnit） ----------
step "4/7 后端 mvn test（ArchUnit AR-01~AR-08）"
mvn -B test 2>&1 | grep -E 'Tests run|BUILD|ERROR.*Test' | head -20
rc=${PIPESTATUS[0]}
echo "mvn_test_rc=$rc"; [ $rc -ne 0 ] && fail=1

cd "$HOME/projects/diewei" || exit 1

# ---------- 5. 后台构建 ----------
step "5/7 后台 pnpm build"
cd diewei-admin-web || exit 1
pnpm build 2>&1 | tail -22
rc=${PIPESTATUS[0]}
echo "pnpm_build_rc=$rc"; [ $rc -ne 0 ] && fail=1
echo "--- dist 大小 ---"
du -sh dist 2>/dev/null

# ---------- 6. Flutter analyze ----------
step "6/7 Flutter flutter analyze"
cd ../diewei-app || exit 1
flutter analyze 2>&1 | tail -6
rc=${PIPESTATUS[0]}
echo "flutter_analyze_rc=$rc"; [ $rc -ne 0 ] && fail=1

# ---------- 7. Flutter test ----------
step "7/7 Flutter flutter test"
flutter test 2>&1 | tail -6
rc=${PIPESTATUS[0]}
echo "flutter_test_rc=$rc"; [ $rc -ne 0 ] && fail=1

echo
echo "########## 汇总 ##########"
if [ $fail -eq 0 ]; then echo "ALL_GATES_PASSED"; else echo "SOME_GATES_FAILED"; fi
