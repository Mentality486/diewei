#!/usr/bin/env bash
# 阶段 6 第 9 批（后台 51 端点 + RBAC）出厂门禁。
#
# 十组：单测 / 打包与架构 / 契约生成物一致 / SQL 静态检查 / 管理后台构建 /
#       App 静态检查 / 后台冒烟（51 端点 + 权限 + 审计）/ 既有十套冒烟回归 /
#       外部依赖（上游网关 + 对象存储）/ R-OPS-02 真 SMTP 端到端。
#
# 第 1 组与第 2 组刻意分开：ArchitectureTest 在 test 阶段看到的是兄弟模块的
# target/classes 目录，在 package 阶段看到的是 jar，两者可见性不同。
#
# 第 4 组是本批新增的**静态检查组**，理由是第 9 批踩了两个只在启动/运行期才炸、
# 编译与单测都发现不了的坑：
#   ① MyBatis 注解 SQL 里写了裸 `<>`——`<script>` 走 XML 解析，`<` 是非法字符，
#      启动即 SAXParseException；而 Mapper 在 `mvn test` 里根本不被解析。
#   ② 文本块拼接 `SELECT """ + COLUMNS + """` 中文本块剥掉了尾随空格，
#      拼出 `SELECTid, ...`——语法错只在第一次真调用时出现。
# 两者都是「代码看着对、编译过、测试绿、一上请求就 500」，所以必须用不跑代码的
# 静态扫描兜住，而不是再加一条冒烟断言。
#
# 第 7 组是本批的**回归防线**：第 9 批动了五个横切面——
#   ① 新增 PermissionAspect（每个带注解的后台请求都多一次权限判定）
#   ② TokenIssuer 扩了管理员方法（用户端签发路径与它共用 JwtTokenProvider）
#   ③ user_session 表开始承载 audience=ADMIN 的行（端用户查会话的 SQL 若漏过滤会串）
#   ④ 新增 V13 迁移（app_user 加 username/totp 列 → 所有 SELECT * 的映射都受影响）
#   ⑤ AdminOrUserTokenFilter 对后端白名单的语义没变，但后台路径的分支变复杂了
# 这五处任何一个写坏，症状都会出现在别的批次（对话、Agent、BYOK、记忆、知识库、
# 媒体、worker），不会出现在本批的冒烟里。所以必须整套跑一遍。
#
# 第 8 组依赖第 2 组的 jar，顺序不能反，否则测的是上一版产物。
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

echo "===== 1/10 单测（含 ArchUnit AR-01~AR-08） ====="
mvn -o -B test > /tmp/g9_t1.log 2>&1
GATE1=$?
grep -E '^\[INFO\] Tests run:|^\[ERROR\] Tests run:' /tmp/g9_t1.log | tail -12
echo "GATE1_TEST_EXIT=$GATE1"

echo "===== 2/10 打包（clean package） ====="
mvn -o -B clean package -DskipTests > /tmp/g9_t2.log 2>&1
GATE2=$?
echo "GATE2_PKG_EXIT=$GATE2"
if [ "$GATE2" = "0" ]; then
  ls -la diewei-boot/target/*.jar | awk '{print "JAR_BYTES="$5}'
else
  tail -20 /tmp/g9_t2.log
fi

echo "===== 3/10 契约与生成物一致性 ====="
cd "$ROOT" || exit 1
python3 tools/codegen/gen_java_errorcode.py --check
GATE3A=$?
python3 tools/codegen/gen_rate_policies.py --check
GATE3B=$?
python3 tools/api/gen_openapi.py --check
GATE3C=$?
echo "GATE3A_ERRCODE=$GATE3A GATE3B_RATE=$GATE3B GATE3C_OPENAPI=$GATE3C"

echo "===== 4/10 SQL 静态检查（XML 非法字符 / 文本块拼接丢空格） ====="
python3 database/scripts/gate_sql_xml.py diewei-server
GATE4A=$?
python3 database/scripts/gate_sql_concat.py diewei-server
GATE4B=$?
echo "GATE4A_SQL_XML=$GATE4A GATE4B_SQL_CONCAT=$GATE4B"
GATE4=1
[ "$GATE4A" = "0" ] && [ "$GATE4B" = "0" ] && GATE4=0

echo "===== 5/10 管理后台构建 ====="
cd "$ROOT/diewei-admin-web" || exit 1
export PATH="$HOME/.npm-global/bin:$PATH"
pnpm build > /tmp/g9_t5.log 2>&1
GATE5=$?
tail -3 /tmp/g9_t5.log
echo "GATE5_ADMIN_BUILD_EXIT=$GATE5"

echo "===== 6/10 App 静态检查与测试 ====="
cd "$ROOT/diewei-app" || exit 1
export PATH="$HOME/flutter/bin:$PATH"
export PUB_HOSTED_URL=https://pub.flutter-io.cn
export FLUTTER_STORAGE_BASE_URL=https://storage.flutter-io.cn
flutter analyze > /tmp/g9_t6a.log 2>&1
GATE6A=$?
tail -2 /tmp/g9_t6a.log
flutter test > /tmp/g9_t6b.log 2>&1
GATE6B=$?
tail -2 /tmp/g9_t6b.log
echo "GATE6A_ANALYZE=$GATE6A GATE6B_TEST=$GATE6B"

echo "===== 7/10 冒烟：后台 51 端点 + RBAC + 审计（smoke_admin.sh） ====="
bash "$ROOT/database/scripts/smoke_admin.sh" > /tmp/g9_t7.log 2>&1
GATE7=$?
grep -E '^(FAIL|==== 结果)' /tmp/g9_t7.log | tail -12
echo "GATE7_ADMIN_SMOKE_EXIT=$GATE7"

echo "===== 8/10 冒烟：既有十套回归（认证/Agent/模型/对话/BYOK/记忆/worker/额度/知识库/媒体/计费） ====="
# smoke_quota.sh 需要 8080 上的常驻服务，其余自带起停。先用 dev_restart 拉起 8080，
# 跑完不关（它是演示链路的默认后台服务）。
bash "$ROOT/database/scripts/dev_restart.sh" > /tmp/g9_t8a.log 2>&1
GATE8A_RESTART=$?
echo "DEV_RESTART_EXIT=$GATE8A_RESTART pid=$(pgrep -f 'diewei-boot-1[.]0[.]0-SNAPSHOT[.]jar' | head -1)"
GATE8=0
for s in smoke_auth smoke_agent smoke_model smoke_chat smoke_byok smoke_memory smoke_worker smoke_quota smoke_knowledge smoke_media smoke_billing; do
  bash "$ROOT/database/scripts/$s.sh" > "/tmp/g9_t8_$s.log" 2>&1
  rc=$?
  p=$(grep -c '^PASS' "/tmp/g9_t8_$s.log")
  x=$(grep -c '^FAIL' "/tmp/g9_t8_$s.log")
  echo "  $s PASS=$p FAIL=$x EXIT=$rc"
  [ "$rc" = "0" ] || GATE8=1
  [ "$x" = "0" ] || GATE8=1
done
echo "GATE8_REGRESSION_EXIT=$GATE8"

echo "===== 9/10 外部依赖：上游网关（$GATEWAY_URL）+ 对象存储（$S3_URL） ====="
# 3425 网关没有 /health 也没有 /status（实测均 404），探活只能用 /v1/models。
GW_CODE=$(curl -s -o /tmp/g9_gw.json -w '%{http_code}' --max-time 10 "$GATEWAY_URL/v1/models")
GATE9A=1
if [ "$GW_CODE" = "200" ]; then
  MODELS=$(python3 -c "import json;d=json.load(open('/tmp/g9_gw.json'));print(','.join(m['id'] for m in d.get('data',[])))" 2>/dev/null)
  if [ -n "$MODELS" ]; then
    echo "GATEWAY_MODELS=$MODELS"
    GATE9A=0
  else
    echo "GATEWAY_EMPTY_MODEL_LIST"
  fi
else
  echo "GATEWAY_HTTP=$GW_CODE（若第 7/8 组同时失败，先起网关再看代码）"
fi
# 向量化上游仍缺（R-EXT-09）：只记录，不参与判定——
# 第 9 批不碰向量链路，而知识库冒烟已断言「检索明确 1509、状态不被污染」。
EMB_CODE=$(curl -s -o /tmp/g9_emb.json -w '%{http_code}' --max-time 10 \
  -X POST "$GATEWAY_URL/v1/embeddings" -H 'Content-Type: application/json' \
  -d '{"model":"text-embedding-3-small","input":"probe"}')
echo "EMBEDDINGS_ENDPOINT_HTTP=$EMB_CODE（非 200 属已知缺口 R-EXT-09：向量化待真实上游）"

S3_CODE=$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 "$S3_URL/minio/health/live")
GATE9B=1
if [ "$S3_CODE" = "200" ]; then
  BOOTSTRAP=$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 "$S3_URL/$S3_BUCKET/")
  echo "S3_HEALTH=200 S3_BUCKET_PROBE=$BOOTSTRAP S3_BUCKET=$S3_BUCKET"
  GATE9B=0
else
  echo "S3_HEALTH=$S3_CODE（对象存储不可用，知识库与媒体冒烟必然失败）"
fi
GATE9=1
[ "$GATE9A" = "0" ] && [ "$GATE9B" = "0" ] && GATE9=0
echo "GATE9_GATEWAY=$GATE9A GATE9_S3=$GATE9B GATE9_EXIT=$GATE9"

echo "===== 10/10 R-OPS-02 真 SMTP 端到端（smtp_sink + 邀请 / 重置邮件里的口令真能登录） ====="
bash "$ROOT/database/scripts/gate_r_ops_02.sh" > /tmp/g9_t10.log 2>&1
GATE10=$?
grep -E '^(FAIL|PASS=)' /tmp/g9_t10.log | tail -6
echo "GATE10_ROPS02_EXIT=$GATE10"

echo
echo "==== 汇总 ===="
echo "1 单测        $GATE1"
echo "2 打包        $GATE2"
echo "3 契约        $GATE3A/$GATE3B/$GATE3C"
echo "4 SQL 静态    $GATE4A/$GATE4B"
echo "5 后台        $GATE5"
echo "6 App         $GATE6A/$GATE6B"
echo "7 后台冒烟    $GATE7"
echo "8 十套回归    $GATE8"
echo "9 外部依赖    $GATE9"
echo "10 R-OPS-02   $GATE10"
FAILED=0
for v in "$GATE1" "$GATE2" "$GATE3A" "$GATE3B" "$GATE3C" "$GATE4A" "$GATE4B" \
         "$GATE5" "$GATE6A" "$GATE6B" "$GATE7" "$GATE8" "$GATE9" "$GATE10"; do
  [ "$v" = "0" ] || FAILED=1
done
if [ "$FAILED" = "0" ]; then echo "ALL_GATES_PASSED"; else echo "SOME_GATES_FAILED"; fi
exit $FAILED
