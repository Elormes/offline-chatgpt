# Offline ChatGPT

A chat app for an Android phone. **Qwen3.5 4B** runs on the phone, inside the
app. No account, no API key, no internet. The model file is built into the APK,
so the phone downloads nothing.

## How it works

```
GitHub Action  ->  downloads the model  ->  puts it in the APK  ->  release
Phone          ->  installs the APK     ->  copies the model    ->  chat
```

- The app is native Android (Kotlin) with llama.cpp in C++.
- The phone needs no network. The app has **no internet permission** at all.
- One build makes one APK with one model inside.

## Get the APK

1. Open **Actions** in this repository.
2. Pick **Build APK**, then **Run workflow**.
3. Wait about 20 minutes: it compiles llama.cpp and builds the APK.
4. Open **Releases** and download the APK of that run.
5. Copy it to the phone, then open it. Allow "install unknown apps" for the
   browser or file manager when Android asks.

Or use the newest APK from a build that already ran.

### Sizes

| Model file inside the APK | APK size | RAM while answering |
| --- | --- | --- |
| `Qwen3.5-4B-UD-IQ3_XXS` (default) | about 2.0 GB | about 2.8 GB |
| `Qwen3.5-4B-UD-IQ2_XXS` | about 1.6 GB | about 2.4 GB |
| `Qwen3.5-4B-Q4_K_M` | about 2.8 GB | about 3.6 GB |

An APK over 2 GiB cannot be a GitHub release asset. The first two fit.
`Q4_K_M` builds and runs, but you must download it from the workflow run
yourself if GitHub refuses the file.

## Use

1. Open the app. The first start copies the model out of the APK: about
   2 GB, so keep 5 GB free on the phone.
2. Wait for **Ready**. Loading the model takes 5 to 20 seconds.
3. Type a message and press **↑**. The answer appears token by token.
4. Press **■** to stop a long answer.
5. Press **⋮** for a new chat, the system prompt, the temperature, the answer
   length and a longer memory (4096 tokens).

The app has no internet permission, so nothing can leave the phone.

## Build it yourself

You need Java 17, Gradle 8.11.1, the Android SDK with NDK 27 and CMake 3.22,
and about 10 GB of free disk. Then:

```sh
# Put a model in the app. Use any GGUF file that llama.cpp can read.
curl -L -o app/src/main/assets/model.gguf \
  https://huggingface.co/unsloth/Qwen3.5-4B-GGUF/resolve/main/Qwen3.5-4B-UD-IQ3_XXS.gguf

gradle :app:assembleRelease
# APK: app/build/outputs/apk/release/app-release.apk
```

The APK is signed with the debug key. It installs on a phone, but it is not
ready for the Play Store.

## Project layout

```
.github/workflows/build-apk.yml   Build cloud: model, NDK, APK, release
app/build.gradle.kts              App settings, native build, model packing
app/src/main/cpp/CMakeLists.txt   Builds llama.cpp for Android
app/src/main/cpp/llama_jni.cpp    C++ bridge: load model, chat, stream tokens
app/src/main/java/.../            Kotlin: screen, engine, model copy, storage
app/src/main/assets/model.gguf    The model. Not in Git; the build adds it
```

## Limits

- **Text only.** No pictures. A vision build needs the extra `mmproj` file.
- **One phone, one user.** No server, no login, no other device.
- **CPU only.** The app keeps the model on the CPU, because phone GPU drivers
  often give wrong text or crash.
- **ARM64 only.** The APK fits arm64 phones, which all 8 GB phones are.
- **Small model.** A 4B model makes mistakes. Check important answers.
- **Speed.** Expect 3 to 8 tokens per second. It depends on the chip and on
  how warm the phone is.
- The model sits in the APK **and** in app storage after the first start. That
  uses about 4 GB of storage.

## Troubleshooting

**"The APK has no model."**
The build did not put the model in the APK. Run the workflow again.

**"The model file cannot be loaded."**
The copy is broken or the disk is full. Free 5 GB and open the app again.

**The app closes when the answer starts.**
The phone is out of memory. Open **⋮**, set **Longest answer** to 256, keep
memory at 2048 tokens, then restart the app.

**An answer stops after a few words.**
The same cause: memory. Use a smaller model in the build, or a shorter answer.

## Credits

- [llama.cpp](https://github.com/ggml-org/llama.cpp), MIT license.
- [Qwen3.5-4B](https://huggingface.co/Qwen/Qwen3.5-4B) by Alibaba Qwen.
- GGUF files from [unsloth](https://huggingface.co/unsloth/Qwen3.5-4B-GGUF).
