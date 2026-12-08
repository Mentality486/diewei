#!/usr/bin/env bash
# ---------------------------------------------------------------------------
# 阶段 7 E2E 编排器（run_e2e.sh）
#
# 依次真跑阶段 6 的 smoke_*.sh + e2e_gap.sh，解析各自 PASS/FAIL，按
# docs/07-testing/E2E_TEST_PLAN.md 的映射汇总到 docs/07-testing/E2E_RESULTS.md。
# 全部打真后端 / 真 PG / 真 worker / 真上游（127.0.0.1:3425），不用 mock。
#
# 用法：  bash database/scripts/e2e/run_e2e.sh
# 结果：  docs/07-testing/E2E_RESULTS.md（覆盖写入） + /tmp/e2e_<name>.log
# 退出码：任一脚本 FAIL 或有 rc!=0 → 非零。
# ---------------------------------------------------------------------------
set -uo pipefail
cd "$(dirname "$0")/../../.." || exit 1
ROOT=$(pwd)
JAR=diewei-server/diewei-boot/target/diewei-boot-1.0.0-SNAPSHOT.jar
RESULTS=docs/07-testing/E2E_RESULTS.md
[ -f "$JAR" ] || { echo "FATAL: 缺 jar，先 mvn -DskipTests package"; exit 1; }

# ---- 确保 8080 dev 后端在跑（smoke_quota 依赖它）----
ensure_8080() {
  if curl -fsSs -m 4 http://127.0.0.1:8080/actuator/health 2>/dev/null | grep -q '"status":"UP"'; then
    echo "8080 已 UP"; return 0
  fi
  echo "8080 未起，尝试 dev_restart.sh 拉起..."
  bash database/scripts/dev_restart.sh >/tmp/e2e_devrestart.log 2>&1 || true
  for _ in $(seq 1 45); do
    curl -fsSs -m 3 http://127.0.0.1:8080/actuator/health 2>/dev/null | grep -q '"status":"UP"' && { echo "8080 UP"; return 0; }
    sleep 2
  done
  echo "WARN: 8080 仍不可用，smoke_quota 可能失败"; return 1
}

declare -A RESULT   # name -> "rc|PASS|FAIL"
run_one() {
  local name=$1; local log=/tmp/e2e_${name}.log
  local script="database/scripts/${name}.sh"
  [ -f "$script" ] || script="database/scripts/e2e/${name}.sh"
  echo ""
  echo "================================================================"
  echo ">>> 运行 $name  ($script)"
  echo "================================================================"
  timeout 1800 bash "$script" > "$log" 2>&1
  local rc=$?
  local pf; pf=$(grep -oE 'PASS=[0-9]+ FAIL=[0-9]+' "$log" | tail -1)
  local p=0 f=0
  [ -n "$pf" ] && { p=$(echo "$pf" | sed -E 's/PASS=([0-9]+).*/\1/'); f=$(echo "$pf" | sed -E 's/.*FAIL=([0-9]+)/\1/'); }
  RESULT[$name]="$rc|$p|$f"
  echo "    -> rc=$rc  ${pf:-（无 PASS/FAIL 行）}  log=$log"
  # 打印尾部便于即时观察
  tail -6 "$log" | sed 's/^/      /'
}

# ---------- 执行顺序：quota 先跑（依赖 8080），其余自起服务 ----------
ensure_8080
run_one smoke_quota
run_one smoke_auth
run_one smoke_agent
run_one smoke_chat
run_one smoke_memory
run_one smoke_byok
run_one smoke_knowledge
run_one smoke_media
run_one smoke_admin
run_one smoke_billing
run_one e2e_gap

# ---------- 汇总 ----------
script_ok() { # name -> 0/1
  local v=${RESULT[$1]:-"-1|0|0"}; local rc=${v%%|*}; local rest=${v#*|}; local f=${rest##*|}
  [ "$rc" = "0" ] && [ "$f" = "0" ]
}
verdict() { # args: script names... -> PASS/FAIL
  local ok=1
  for s in "$@"; do script_ok "$s" || ok=0; done
  [ "$ok" = "1" ] && echo PASS || echo FAIL
}
row() { # e2e  desc  status  scripts  note
  printf '| %s | %s | %s | %s | %s |\n' "$1" "$2" "$3" "$4" "$5"
}

NOW=$(date -Is)
HEAD=$(git rev-parse --short HEAD 2>/dev/null || echo '?')
JARSZ=$(stat -c '%s' "$JAR" 2>/dev/null || echo '?')
GW=$(curl -s -m 5 -o /dev/null -w '%{http_code}' http://127.0.0.1:3425/v1/models 2>/dev/null || echo 'down')
TOTP=0; TOTF=0
for s in smoke_quota smoke_auth smoke_agent smoke_chat smoke_memory smoke_byok smoke_knowledge smoke_media smoke_admin smoke_billing e2e_gap; do
  v=${RESULT[$s]:-"-1|0|0"}; rest=${v#*|}; TOTP=$((TOTP + ${rest%%|*})); TOTF=$((TOTF + ${rest##*|}))
done

{
echo "# E2E 集成测试结果（阶段 7）"
echo ""
echo "> 本文件由 \`database/scripts/e2e/run_e2e.sh\` 于真跑后覆盖生成，数字均为**本次实测**，非估算、非历史。"
echo "> 生成时间：$NOW ｜ git HEAD：\`$HEAD\` ｜ jar：$JARSZ bytes ｜ 上游 3425 \`/v1/models\`：$GW"
echo ""
echo "## 1. 场景结果总表"
echo ""
echo "| E2E | 场景 | 结果 | 映射脚本 | 备注 |"
echo "| --- | --- | --- | --- | --- |"
row "E2E-01" "注册→登录→资料→创建Agent→首页"        "$(verdict smoke_auth smoke_agent)"            "smoke_auth / smoke_agent" ""
row "E2E-02" "三种创建方式→人格→生成→预览→保存→开聊"   "$(verdict smoke_agent)"                       "smoke_agent" ""
row "E2E-03" "发送→保存→上下文→调模型→流式→存回复→展示" "$(verdict smoke_chat)"                        "smoke_chat" ""
row "E2E-04" "聊天→抽取→分类→置信→确认→下轮检索注入"    "$(verdict smoke_memory)"                      "smoke_memory" "嵌入/向量部分视上游而定"
row "E2E-05" "模型A→累积记忆→切模型B→人格/记忆/历史一致" "$(verdict e2e_gap)"                          "e2e_gap §A" ""
row "E2E-06" "加Key→加密→测试→使用→统计→删除→失效"    "$(verdict smoke_byok)"                        "smoke_byok" ""
row "E2E-07" "上传→解析→切片→Embedding→存储→检索→来源"  "$(verdict smoke_knowledge)"                   "smoke_knowledge" "R-EXT-09：无 embedding 上游；本地哈希仅演示兜底"
row "E2E-08" "图片分析 + 语音 ASR/TTS"              "$(verdict smoke_media)"                       "smoke_media" "ASR/TTS 无供应商(1806/1807)，图片分析可 PASS"
row "E2E-09" "免费额度→扣减→达限→停平台→引导BYOK→续用"  "$(verdict smoke_quota smoke_byok)"            "smoke_quota / smoke_byok" "付费引导受 1706"
row "E2E-10" "管理员→总览→管用户→配模型→调额度→任务→审计" "$(verdict smoke_admin)"                       "smoke_admin" ""
row "E2E-11" "三种删除粒度（记忆/聊天/注销）级联"        "$(verdict smoke_memory smoke_billing)"        "smoke_memory / smoke_billing" ""
row "E2E-12" "多设备同步与断线恢复"                  "$(verdict e2e_gap)"                          "e2e_gap §B" ""
row "E2E-13" "幂等与重试（不重复数据/不重复扣费）"        "$(verdict smoke_chat)"                        "smoke_chat §9 幂等" ""
echo ""
echo "## 2. 原始脚本结果（逐脚本 PASS/FAIL）"
echo ""
echo "| 脚本 | rc | PASS | FAIL | 判定 | 日志 |"
echo "| --- | --- | --- | --- | --- | --- |"
forall="smoke_quota smoke_auth smoke_agent smoke_chat smoke_memory smoke_byok smoke_knowledge smoke_media smoke_admin smoke_billing e2e_gap"
for s in $forall; do
  v=${RESULT[$s]:-"-1|0|0"}; rc=${v%%|*}; rest=${v#*|}; p=${rest%%|*}; f=${rest##*|}
  j="FAIL"; [ "$rc" = "0" ] && [ "$f" = "0" ] && j="PASS"
  echo "| $s | $rc | $p | $f | $j | /tmp/e2e_$s.log |"
done
echo ""
echo "## 3. 口径与限制"
echo ""
echo "- **总断言数：PASS=$TOTP / FAIL=$TOTF**（11 个脚本合计）。PASS 判定＝该脚本 \`rc=0\` 且输出末行 \`FAIL=0\`。"
echo "- **外部依赖受限（LIMITED，非真实全功能）**——这些项脚本按「链路正确到边界 + 诚实失败码」验收，**不声称功能已完成**："
echo "  - **E2E-07 检索**：本环境无真实 embedding 上游（R-EXT-09，\`/v1/embeddings\` 404/500）。当前通过依赖并行批次的 \`LocalHashingEmbedder\`（\`embedding.local-fallback\`，**字面 1536 维哈希，非语义向量**）兜底；**语义召回质量未验证**，生产必须接真实 embedding 后复验。"
echo "  - **E2E-08 语音 ASR/TTS**：无供应商，接口按契约返回 \`1807/1806\` 诚实失败；**语音功能实际不可用**，图片分析（analyze）可真实 PASS。"
echo "  - **E2E-09 付费**：支付未接真实商户（R-OPS-03），付费变更按契约返回 \`1706\`，不伪造成功。"
echo "- **安全语义（E2E-12）**：access token 为无状态 JWT（\`jwt.user.access-ttl=900s\`），过滤器只验签+过期、不查会话状态；吊销会话在 **refresh 时生效**（旧 access token 在 ≤15 分钟内仍可用，属已知设计权衡，见 \`docs/TODO.md\`）。E2E-12 断言的是「被吊销会话的 refresh 失效」。"
echo "- **未覆盖**：iOS（需 macOS）、真实支付商户参数与退款、跨区/异地备份、多实例 HA。"
echo "- 逐条日志见 \`/tmp/e2e_<脚本名>.log\`；本文件由 \`bash database/scripts/e2e/run_e2e.sh\` 覆盖生成。"
} > "$RESULTS"

echo ""
echo "================================================================"
echo "E2E 汇总已写入 $RESULTS"
echo "================================================================"
grep -E '^| E2E-' "$RESULTS" >/dev/null 2>&1 || true
sed -n '/^## 1/,/^## 2/p' "$RESULTS"

# 退出码：任一脚本 FAIL → 1
bad=0
for s in smoke_quota smoke_auth smoke_agent smoke_chat smoke_memory smoke_byok smoke_knowledge smoke_media smoke_admin smoke_billing e2e_gap; do
  script_ok "$s" || bad=1
done
[ "$bad" = "0" ] && echo "E2E_ALL_SCRIPTS_PASSED" || echo "E2E_HAS_FAILURES"
exit $bad
