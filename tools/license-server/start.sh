#!/usr/bin/env bash
# IK 发卡后台 一键启动（幂等：已经在跑就直接告诉你端口）
set -u
DIR="$(cd "$(dirname "$0")" && pwd)"
PORT="${1:-8787}"
LOG="$DIR/server.log"
if (ss -tln 2>/dev/null || netstat -tln 2>/dev/null) | grep -q ":$PORT "; then
  echo "已在运行：http://127.0.0.1:$PORT  （管理页 /admin）"
  exit 0
fi
cd "$DIR" || exit 1
if [ -f "$LOG" ] && [ "$(stat -c%s "$LOG")" -gt 5242880 ]; then mv -f "$LOG" "$LOG.1"; fi
nohup python3 server.py --port "$PORT" >> "$LOG" 2>&1 &
for i in $(seq 1 20); do
  sleep 0.3
  if (ss -tln 2>/dev/null || netstat -tln 2>/dev/null) | grep -q ":$PORT "; then
    echo "已启动：http://127.0.0.1:$PORT  （管理页 /admin，日志 $LOG）"
    awk '/管理口令在/{print; exit}' "$LOG" 2>/dev/null
    exit 0
  fi
done
echo "启动失败，看日志：$LOG"; tail -20 "$LOG" 2>/dev/null; exit 1
