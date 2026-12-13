#!/usr/bin/env bash
# Offline ChatGPT - stop a llama-server that is still running.
set -u

HERE="$(cd "$(dirname "$0")" && pwd)"
PID_FILE="${LOG_DIR:-$HERE/.data}/llama.pid"

if [ ! -f "$PID_FILE" ]; then
  echo "No pid file. Nothing to stop."
  exit 0
fi

pid="$(cat "$PID_FILE")"
if kill -0 "$pid" 2>/dev/null; then
  kill "$pid"
  echo "Stopped llama-server (pid $pid)."
else
  echo "llama-server (pid $pid) is not running."
fi
rm -f "$PID_FILE"
