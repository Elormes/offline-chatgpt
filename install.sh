#!/usr/bin/env bash
# Offline ChatGPT - one time setup in Termux.
# Builds llama.cpp and downloads the Qwen3.5 4B model.
set -euo pipefail

MODEL_DIR="${MODEL_DIR:-$HOME/models}"
LLAMA_DIR="${LLAMA_DIR:-$HOME/llama.cpp}"
MODEL_FILE="${MODEL_FILE:-Qwen3.5-4B-Q4_K_M.gguf}"
MODEL_URL="${MODEL_URL:-https://huggingface.co/unsloth/Qwen3.5-4B-GGUF/resolve/main/Qwen3.5-4B-Q4_K_M.gguf}"

say() { printf '\n==> %s\n' "$*"; }

if ! command -v pkg >/dev/null 2>&1; then
  echo "This script is for Termux. Install Termux from F-Droid, then run it again." >&2
  exit 1
fi

say "Installing packages"
pkg update -y
pkg install -y git cmake make clang wget nodejs-lts libandroid-spawn

say "Checking free storage"
free_kb=$(df -Pk "$HOME" | awk 'NR==2 {print $4}')
if [ "$free_kb" -lt 6000000 ]; then
  echo "Warning: less than 6 GB free. The build and the model need about that much." >&2
fi

if [ ! -d "$LLAMA_DIR/.git" ]; then
  say "Downloading llama.cpp"
  git clone --depth 1 https://github.com/ggml-org/llama.cpp "$LLAMA_DIR"
else
  say "llama.cpp is present, skipping the download"
fi

say "Building llama.cpp (this takes 10 to 30 minutes on a phone)"
cd "$LLAMA_DIR"
cmake -B build -DCMAKE_BUILD_TYPE=Release -DGGML_NATIVE=ON -DLLAMA_CURL=OFF -DGGML_OPENMP=OFF
cmake --build build --config Release -j"$(nproc)"

mkdir -p "$MODEL_DIR"
if [ -f "$MODEL_DIR/$MODEL_FILE" ]; then
  say "Model is present, skipping the download"
else
  say "Downloading $MODEL_FILE (about 2.7 GB)"
  wget -c -O "$MODEL_DIR/$MODEL_FILE.part" "$MODEL_URL"
  mv "$MODEL_DIR/$MODEL_FILE.part" "$MODEL_DIR/$MODEL_FILE"
fi

say "Done"
echo "Model:   $MODEL_DIR/$MODEL_FILE"
echo "Server:  $LLAMA_DIR/build/bin/llama-server"
echo "Next:    ./start.sh"
