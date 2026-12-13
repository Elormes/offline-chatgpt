# Offline ChatGPT

A private chat app for an Android phone. The model runs on the phone.
No account, no API key, no internet after setup.

It runs **Qwen3.5 4B** (a small language model from Alibaba) with
[llama.cpp](https://github.com/ggml-org/llama.cpp). The chat page is a local
web page. Taps on "Send" go to the model on the same phone.

```
Phone browser  ->  server.mjs (port 3000)  ->  llama-server (port 8080)  ->  Qwen3.5 4B
```

## What you need

- An Android phone with **8 GB of RAM** and **6 GB of free storage**.
- Android 9 or newer.
- Termux from **F-Droid** or **GitHub**. Do not use the Play Store build: it is old.
- About 20 to 40 minutes for the first setup. Most of it is the build.

The 4B model uses about 2.8 GB for the file and about 3.5 GB of RAM while it
answers. That leaves room for Android on an 8 GB phone.

## Install

Open Termux and run:

```sh
pkg install -y git
git clone https://github.com/Elormes/offline-chatgpt.git
cd offline-chatgpt
chmod +x *.sh
./install.sh
```

`install.sh` does three things:

1. Installs `cmake`, `clang`, `nodejs-lts` and the other packages.
2. Builds `llama.cpp` from source. This takes 10 to 30 minutes on a phone.
3. Downloads `Qwen3.5-4B-Q4_K_M.gguf` (about 2.7 GB) to `~/models/`.

Keep the screen on during the download. If it stops, run `./install.sh` again:
the script continues the download and skips the build.

## Start

```sh
./start.sh
```

Wait for `Model is ready.` Then open this address in the phone browser:

```
http://127.0.0.1:3000
```

The first answer is slow, about 10 to 20 seconds, because the model warms up.
Later answers start in 1 or 2 seconds.

To stop, press `Ctrl+C` in Termux. If the model server stays alive, run `./stop.sh`.

## Use

- Type a message and press **Send** (or the Enter key on the keyboard).
- Press **■** to stop a long answer. The text that arrived stays.
- **＋** starts a new chat.
- **⚙** sets the system prompt, the temperature and the answer length.

Chats stay in the browser storage on the phone. Nothing leaves the phone.
The system prompt is the instruction the model gets before every answer.
Change it to set the tone, for example: `You are a patient tutor. Use short sentences.`

## Tune it for your phone

`start.sh` reads these values from the environment:

| Variable | Default | What it does |
| --- | --- | --- |
| `CTX` | `4096` | Context window in tokens. Higher uses more RAM. |
| `THREADS` | `4` | CPU threads. Use the number of fast cores, not all cores. |
| `GPU_LAYERS` | `0` | Layers on the GPU. `0` means CPU only. |
| `WEB_PORT` | `3000` | Port of the chat page. |
| `LLAMA_PORT` | `8080` | Port of the model server. |
| `MODEL` | `~/models/Qwen3.5-4B-Q4_K_M.gguf` | Model file. |

Example: a smaller context, to save memory:

```sh
CTX=2048 ./start.sh
```

If the phone has 8 GB or less, keep `GPU_LAYERS=0`. Vulkan on many phones
gives wrong output or crashes. CPU is slower, but it is stable.

If the phone gets very hot, lower `THREADS` to `3` or `2`. The answer will be
slower, but the phone will not throttle as hard.

## Files

```
install.sh        Setup: packages, build llama.cpp, download the model
start.sh          Start llama-server and the chat page
stop.sh           Stop a llama-server that is still running
server.mjs        Local web server: static page + chat proxy, no dependencies
web/index.html    Chat page
web/app.js        Chat logic: streaming, history, settings
web/style.css     Styles, dark and light
```

## Limits

- **Text only.** The Q4_K_M file here reads text. Vision needs a second file
  (`mmproj-Qwen3.5-4B-f16.gguf`, about 670 MB). See the
  [model page](https://huggingface.co/SoAIHQ/Qwen3.5-4B-GGUF).
- **One user.** The page binds to `127.0.0.1`, so only this phone can open it.
  Other devices cannot reach it. There is no login.
- **No tools.** The model cannot use the internet, the camera or other apps.
- **Small model.** A 4B model makes mistakes. Check important answers.
- **Speed.** Expect 3 to 8 tokens per second on a phone CPU. This depends on
  the chip and on the phone temperature.

## Troubleshooting

**`Model server is off` in the header.**
llama-server is not running. Run `./start.sh` and wait for `Model is ready.`

**`llama-server stopped` at start.**
Read the end of `.data/llama.log`. The common cause is a full disk or a broken
model file. Delete `~/models/Qwen3.5-4B-Q4_K_M.gguf` and run `./install.sh`.

**The build fails with an `ld` error.**
Run `pkg install -y binutils` and `./install.sh` again.

**The page is slow or the phone closes Termux.**
Open the Termux notification and choose **Acquire wakelock**. Android then
keeps the process alive.

**Answers stop in the middle.**
The phone ran out of memory. Start again with `CTX=2048`.

## Credits

- [llama.cpp](https://github.com/ggml-org/llama.cpp) by ggml-org. MIT license.
- [Qwen3.5-4B](https://huggingface.co/Qwen/Qwen3.5-4B) by Alibaba Qwen.
  Check the model page for its license.
- GGUF file from [unsloth](https://huggingface.co/unsloth/Qwen3.5-4B-GGUF).
