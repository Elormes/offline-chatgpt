#!/usr/bin/env bash
# Offline ChatGPT - start the model server and the chat page.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
LLAMA_DIR="${LLAMA_DIR:-$HOME/llama.cpp}"
LLAMA_BIN="${LLAMA_BIN:-$LLAMA_DIR/build/bin/llama-server}"
MODEL="${MODEL:-$HOME/models/Qwen3.5-4B-Q4_K_M.gguf}"
MODEL_NAME="${MODEL_NAME:-Qwen3.5-4B}"
CTX="${CTX:-4096}"
THREADS="${THREADS:-4}"
GPU_LAYERS="${GPU_LAYERS:-0}"
LLAMA_PORT="${LLAMA_PORT:-8080}"
WEB_PORT="${WEB_PORT:-3000}"
HOST="${HOST:-127.0.0.1}"
LOG_DIR="${LOG_DIR:-$HERE/.data}"
PID_FILE="$LOG_DIR/llama.pid"

mkdir -p "$LOG_DIR"

if [ ! -x "$LLAMA_BIN" ]; then
  echo "llama-server not found at $LLAMA_BIN. Run ./install.sh first." >&2
  exit 1
fi
if [ ! -f "$MODEL" ]; then
  echo "Model not found at $MODEL. Run ./install.sh first, or set MODEL=/path/to/file.gguf." >&2
  exit 1
fi
if [ -f "$PID_FILE" ] && kill -0 "$(cat "$PID_FILE")" 2>/dev/null; then
  echo "llama-server is already running (pid $(cat "$PID_FILE"))."
  echo "Run ./stop.sh to stop it."
  exit 1
fi

echo "Starting llama-server..."
"$LLAMA_BIN" \
  -m "$MODEL" \
  --host 127.0.0.1 --port "$LLAMA_PORT" \
  -c "$CTX" -t "$THREADS" -ngl "$GPU_LAYERS" \
  --jinja -cb --metrics \
  >"$LOG_DIR/llama.log" 2>&1 &
echo $! >"$PID_FILE"

cleanup() {
  echo
  echo "Stopping llama-server..."
  kill "$(cat "$PID_FILE")" 2>/dev/null || true
  rm -f "$PID_FILE"
}
trap cleanup EXIT INT TERM

printf 'Loading the model'
for _ in $(seq 1 180); do
  if curl -fsS "http://127.0.0.1:$LLAMA_PORT/health" >/dev/null 2>&1; then
    printf '\n'
    break
  fi
  if ! kill -0 "$(cat "$PID_FILE")" 2>/dev/null; then
    echo
    echo "llama-server stopped. Last lines of the log:" >&2
    tail -n 20 "$LOG_DIR/llama.log" >&2
    exit 1
  fi
  printf '.'
  sleep 1
done

echo "Model is ready. Log: $LOG_DIR/llama.log"
echo "Open http://$HOST:$WEB_PORT in the phone browser."

LLAMA_URL="http://127.0.0.1:$LLAMA_PORT" \
MODEL_NAME="$MODEL_NAME" \
PORT="$WEB_PORT" \
HOST="$HOST" \
node "$HERE/server.mjs"
