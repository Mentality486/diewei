#!/usr/bin/env bash
# 停 → 构建 → 起。顺序不可换：服务运行中打包会让 fat jar 的懒加载类
# 抛出 ClassNotFoundException（文件已被替换），表现为请求线程静默消失、curl 拿 HTTP=000。
set -uo pipefail
cd /home/wangchong/projects/diewei || exit 1

port_busy() { ss -lnt 2>/dev/null | grep -q ':8080 '; }

if port_busy; then
  echo "停止旧后端…"
  PIDS=$(ss -lntp 2>/dev/null | grep ':8080 ' | grep -oP 'pid=\K[0-9]+' | sort -u)
  for p in $PIDS; do kill "$p" 2>/dev/null; done
  for i in $(seq 1 30); do
    port_busy || break
    sleep 1
  done
  if port_busy; then
    for p in $PIDS; do kill -9 "$p" 2>/dev/null; done
    sleep 2
  fi
  if port_busy; then
    echo "FATAL: 8080 仍被占用"; exit 1
  fi
  echo "端口已释放"
fi

echo "构建…"
cd /home/wangchong/projects/diewei/diewei-server || exit 1
if ! mvn -q -DskipTests clean package > /tmp/diewei-build.log 2>&1; then
  echo "构建失败："
  grep -a -E '\[ERROR\]|BUILD FAILURE' /tmp/diewei-build.log | head -30
  exit 1
fi
ls -l target/../diewei-boot/target/*.jar 2>/dev/null | tail -2
cd /home/wangchong/projects/diewei || exit 1

bash database/scripts/dev_restart.sh
