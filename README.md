# Offline ChatGPT

A chat app for an Android phone. **Qwen3.5 4B** runs on the phone, inside the
app. The chat needs no internet, no account and no API key. The model file is
built into the APK, so the phone downloads nothing.

The app is also a small assistant. You type, it answers. It can read the newest
emails of your Gmail and it can play music from the phone. No voice.

## What you can type

| You type | The app does |
| --- | --- |
| `show me my emails` | Reads the newest emails and sums them up |
| `any unread mail?` | Reads only the emails that are not read yet |
| `what did Bob write?` | Answers from the email list it just read |
| `play Shape of You` | Plays that song from the phone |
| `play some music` | Plays a song from the phone |
| `pause` / `resume` | Pauses or continues the music |
| `next song` / `skip` | Goes to the next song |
| `stop the music` | Stops the music |

Any other text goes to the model, as usual.

## How it works

```
GitHub Action  ->  downloads the model  ->  puts it in the APK  ->  release
Phone          ->  installs the APK     ->  copies the model    ->  chat
```

- The app is native Android (Kotlin) with llama.cpp in C++.
- The **chat** needs no network. The app has the internet permission only for
  Gmail, and it uses it only when you ask about your emails.
- One build makes one APK with one model inside.

## Get the APK

1. Open **Actions** in this repository.
2. Pick **Build APK**, then **Run workflow**.
3. Wait about 20 minutes: it compiles llama.cpp and builds the APK.
4. Open **Releases** and download the APK of that run.
5. Copy it to the phone, then open it. Allow "install unknown apps" for the
   browser or file manager when Android asks.

### Sizes

| Model file inside the APK | APK size | RAM while answering |
| --- | --- | --- |
| `Qwen3.5-4B-UD-IQ3_XXS` (default) | about 2.0 GB | about 2.8 GB |
| `Qwen3.5-4B-UD-IQ2_XXS` | about 1.6 GB | about 2.4 GB |
| `Qwen3.5-4B-Q4_K_M` | about 2.8 GB | about 3.6 GB |

An APK over 2 GiB cannot be a GitHub release asset. The first two fit.

## Use

1. Open the app. The first start copies the model out of the APK: about
   2 GB, so keep 5 GB free on the phone.
2. Wait for **Ready**. Loading the model takes 5 to 20 seconds.
3. Type a message and press **↑**. The answer appears token by token.
4. Press **■** to stop a long answer.
5. Press **⋮** for a new chat, the Gmail account, the system prompt, the
   temperature, the answer length and a longer memory (4096 tokens).

### Gmail

The app reads Gmail with IMAP. It needs an **app password**, not your normal
password:

1. Open your Google Account, then **Security**.
2. Turn on **2-Step Verification** if it is off.
3. Open **App passwords**. Make one for "Mail" on "Other".
4. In the app, open **⋮**, then **Gmail account**. Type your full Gmail
   address and the 16 letters of the app password. Press **Save**.
5. Also check that IMAP is on: Gmail settings, **Forwarding and POP/IMAP**.

The password is saved on the phone only, in the app storage. The app reads the
newest 3 to 12 emails (you choose the number) and gives them to the model. It
does not send, delete or change anything. It does not write to Gmail. It marks
nothing as read.

### Music

Put songs on the phone storage. The app asks for music access the first time
you say "play". It plays one song, or a list when you say "play some music".
The music stops when you close the app.

## Speed

The app was made faster in three ways:

- **Fast cores only.** The app counts the CPU cores that run at the top speed
  and uses only those (usually 4). Adding the slow cores makes a phone slower,
  not faster.
- **New CPU instructions.** The C++ code is compiled for ARMv8.2 with dot
  product and half precision. The quantized (IQ) model uses these instructions,
  so each token is cheaper. Every 8 GB phone has them.
- **Smaller memory.** The chat keeps 2048 tokens of memory by default. A
  smaller memory is faster to fill.

If you want more speed, use **⋮ → Settings** and set **Longest answer** to
256. Short answers are done sooner. You can also build the APK with
`Qwen3.5-4B-UD-IQ2_XXS`; it is 400 MB smaller and faster, but less exact.

## Is the model really Qwen?

Yes. Two checks:

1. **In the file.** The model is a GGUF file. The GGUF header of
   `Qwen3.5-4B-UD-IQ3_XXS.gguf` says:

   ```
   general.architecture = qwen35
   general.name         = Qwen3.5-4B
   general.quantized_by = Unsloth
   qwen35.block_count   = 32
   qwen35.embedding_length = 2560
   ```

   A file with another model inside cannot say `qwen35` and have these layer
   sizes.
2. **On the phone.** The app copies the model out of the APK to
   `Android/data/com.elormes.offlinechat/files/model.gguf`. The file is
   1,949,047,968 bytes, and its first four bytes are `GGUF`.

The file comes from
[unsloth/Qwen3.5-4B-GGUF](https://huggingface.co/unsloth/Qwen3.5-4B-GGUF),
which is the Qwen3.5-4B model from Alibaba Qwen, packed for llama.cpp.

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
app/src/main/java/.../MainActivity.kt   Screen, chat, settings
app/src/main/java/.../LlamaEngine.kt    Kotlin side of the model
app/src/main/java/.../Assistant.kt      Reads your text: email or music or chat
app/src/main/java/.../GmailClient.kt    Reads Gmail with IMAP
app/src/main/java/.../MusicPlayer.kt    Plays songs from the phone
app/src/main/assets/model.gguf          The model. Not in Git; the build adds it
```

## Limits

- **Text only.** No pictures. A vision build needs the extra `mmproj` file.
- **No voice.** You type. There is no microphone and no speech.
- **Gmail needs internet.** The chat does not. The app needs the internet only
  while it reads Gmail.
- **Gmail reads the newest emails only.** 3 to 12 emails, headers and the start
  of each message. It cannot answer about an old email.
- **Music comes from the phone.** No radio, no streaming service.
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

**The app closes at once, right after the install.**
The phone is older than ARMv8.2. Build it again and remove the two
`-march=armv8.2-a+dotprod+fp16` lines from `app/build.gradle.kts`.

**"Gmail refused the login."**
Use an app password. A normal password does not work. 2-Step Verification must
be on. Spaces in the password are fine; the app removes them.

**"I found no music on this phone."**
Allow music access in the phone settings for this app, and put audio files on
the phone storage.

## Credits

- [llama.cpp](https://github.com/ggml-org/llama.cpp), MIT license.
- [Qwen3.5-4B](https://huggingface.co/Qwen/Qwen3.5-4B) by Alibaba Qwen.
- GGUF files from [unsloth](https://huggingface.co/unsloth/Qwen3.5-4B-GGUF).
