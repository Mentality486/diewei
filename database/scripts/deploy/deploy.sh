#!/usr/bin/env bash
# ---------------------------------------------------------------------------
# DIEWEI 迭未 · 生产发布脚本（阶段 8 交付物）
#
# 用法：bash deploy.sh [TAG]
#   TAG 缺省 = 日期-短提交号（如 20261208-a1b2c3d）。保留最近 3 个镜像便于回滚。
#
# 步骤：构建镜像 → compose up → 等 api 健康 → 打印状态；未通过则提示回滚命令。
# ---------------------------------------------------------------------------
set -euo pipefail
cd "$(dirname "$0")/../../.." || exit 1
COMPOSE_FILE=${COMPOSE_FILE:-docker/docker-compose.prod.yml}
TAG=${1:-"$(date +%Y%m%d)-$(git rev-parse --short HEAD 2>/dev/null || echo nogit)"}
IMAGE="diewei-server:$TAG"

echo "[$(date -Is)] 1/4 构建镜像 $IMAGE"
docker build -f docker/Dockerfile -t "$IMAGE" -t diewei-server:latest .

echo "[$(date -Is)] 2/4 更新编排中的镜像标签 -> $IMAGE"
# prod compose 用 image: diewei-server:latest；这里给 latest 打上版本化 tag 便于回滚
docker tag "$IMAGE" diewei-server:latest

echo "[$(date -Is)] 3/4 起服"
docker compose -f "$COMPOSE_FILE" up -d

echo "[$(date -Is)] 4/4 健康检查"
OK=0
for i in $(seq 1 60); do
  if curl -fsSk https://127.0.0.1/actuator/health 2>/dev/null | grep -q '"status":"UP"'; then OK=1; break; fi
  sleep 3
done
if [ "$OK" != "1" ]; then
  echo "FATAL: 健康检查未通过。回滚到上一镜像："
  docker images diewei-server --format '{{.Tag}}' | grep -v latest | head -5
  exit 1
fi
echo "DEPLOY_OK image=$IMAGE"
echo "保留最近 3 个版本镜像（手工清理更早的）：docker images diewei-server"
