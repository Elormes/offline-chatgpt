# Offline ChatGPT

An assistant for an Android phone. **Qwen3.5 4B** runs on the phone, inside
the app. The chat needs no internet, no account and no API key. The model file
is built into the APK, so the phone downloads nothing.

The assistant reads and changes your Gmail, and it plays music through your
music app. You type, it answers. No voice.

## What you can type

| You type | The app does |
| --- | --- |
| `show me my emails` | Reads the newest emails and sums them up |
| `any unread mail?` | Reads only the emails that are not read yet |
| `mark the second email as read` | Marks that email as read in Gmail |
| `mark all emails as unread` | Marks every email it read as not read |
| `delete email 3` | Asks first, then moves it to the Gmail Trash |
| `send an email to anna@example.com about lunch on Friday` | Qwen writes it, you confirm, it is sent |
| `reply to the first email saying yes` | Qwen writes the reply, you confirm, it is sent |
| `play Shape of You` | Opens your music app on that song |
| `play some music` | Opens your music app |
| `pause` / `resume` | Pauses or continues the music |
| `next song` / `previous` | Moves through the music |
| `stop the music` | Stops the music |

Any other text goes to the model, as usual.

## The screens

- **Chat screen.** Bubbles, time stamps, a welcome screen with three shortcuts,
  and a round send button. Press **⋮** for a new chat or the settings.
- **Settings screen.** Two cards at the top show the apps you can connect, with
their icons: **Gmail** and **Music app**. Each card tells you if it is ready.
Below them are the system prompt, the temperature, the answer length and the
memory size.

## Gmail

The app talks to Gmail with IMAP and SMTP. It needs an **app password**, not
your normal password:

1. Google Account -> **Security**.
2. Turn on **2-Step Verification** if it is off.
3. Open **App passwords**. Make one for "Mail" on "Other".
4. In the app: **⋮ -> Settings and apps -> Gmail**. Type the address and the
  16 letters. Press **Test**, then **Save**.

What the app can do with the mailbox:

- Read the newest 3 to 12 emails (you choose the number).
- Mark one email, all of them, or the mail from one person, as read or unread.
- Move email to the Gmail Trash. The app asks first, and it shows the subject
  and the sender.
- Write and send a new email, or a reply in the same thread. Qwen writes the
  text, a window shows the address, the subject and the text, and nothing goes
  out until you press **Send**.

The password is saved on the phone only, in the app storage. The app never
sends you a copy of anything, and it marks nothing as read unless you ask.

## Music

Music plays in **your** music app, not inside the assistant. Open
**⋮ -> Settings and apps -> Music app** and pick one:

- **Spotify**
- **YouTube Music**
- **Phone music app** (the player that comes with the phone)
- **This app** (the small built-in player, for phones with no music app)

`play ...` opens the chosen app with a search for the song. `pause`,
`resume`, `next song`, `previous` and `stop the music` press the phone media
buttons, so they work with the music app that is playing.

Spotify does not give free access to start one exact song from another app.
So Spotify opens on the song search, and you tap the song. `pause` and the
other buttons work at once.

## The APK

1. Open **Actions**, pick **Build APK**, then **Run workflow**.
2. Wait about 20 minutes.
3. Open **Releases** and download the APK of that run.
4. Copy it to the phone and open it. Allow "install unknown apps" if Android
   asks. Keep about 5 GB free on the phone.

The APK is signed with the debug key. It installs from the phone, but it is
not ready for the Play Store.

| Model file inside the APK | APK size | RAM while answering |
| --- | --- | --- |
| `Qwen3.5-4B-UD-IQ3_XXS` (default) | about 2.0 GB | about 2.8 GB |
| `Qwen3.5-4B-UD-IQ2_XXS` | about 1.6 GB | about 2.4 GB |

## Is the model really Qwen?

Yes. The GGUF header of the model file says:

```
general.architecture    = qwen35
general.name            = Qwen3.5-4B
general.quantized_by    = Unsloth
qwen35.block_count      = 32
qwen35.embedding_length = 2560
```

The file comes from
[unsloth/Qwen3.5-4B-GGUF](https://huggingface.co/unsloth/Qwen3.5-4B-GGUF),
which is the Qwen3.5-4B model from Alibaba Qwen, packed for llama.cpp. It is
1,949,047,968 bytes, and its first four bytes are `GGUF`.

## Speed

- **Fast cores only.** The app uses the CPU cores that run at the top speed,
  usually 4. The slow little cores make it slower.
- **New CPU instructions.** The native code is built for ARMv8.2 with dot
  product and half precision, which the small IQ model uses.
- **Small memory.** 2048 tokens by default.

For more speed, set **Longest answer** to 256 in the settings, or build the
APK with `Qwen3.5-4B-UD-IQ2_XXS`.

## Project layout

```
.github/workflows/build-apk.yml   Build cloud: model, NDK, APK, release
app/build.gradle.kts              App settings, native build, model packing
app/src/main/cpp/                 llama.cpp and the C++ bridge
app/src/main/java/.../MainActivity.kt    Chat screen and the actions
app/src/main/java/.../SettingsActivity.kt Settings screen and app cards
app/src/main/java/.../Assistant.kt       Reads your text: mail, music or chat
app/src/main/java/.../GmailClient.kt     Gmail with IMAP: read, mark, trash
app/src/main/java/.../SmtpClient.kt      Gmail with SMTP: send
app/src/main/java/.../MusicLauncher.kt   Opens the music app, presses play
app/src/main/java/.../MusicPlayer.kt     Small built-in player
app/src/main/assets/model.gguf           The model. Not in Git; the build adds it
```

## Limits

- **Text only.** No pictures, no voice.
- **Gmail needs internet.** The chat does not. Nothing else goes online.
- **Gmail reads the newest emails only.** 3 to 12 emails, headers and the first
  1500 bytes of each message.
- **One password for mail.** The app uses the app password for read and for
  send. It cannot use your Google login.
- **Spotify chooses the song with one tap.** See the music section.
- **One phone, one user.** No server, no account, no other device.
- **CPU only.** Phone GPU drivers often give wrong text or crash.
- **ARM64 only.** All 8 GB phones are arm64.
- **A 4B model makes mistakes.** Check important answers, and check an email
  before you press Send.
- **Speed.** Expect 3 to 8 tokens per second.

## Troubleshooting

**"The APK has no model."**
The build did not put the model in the APK. Run the workflow again.

**The app closes when the answer starts.**
The phone is out of memory. Set **Longest answer** to 256, keep the memory at
2048 tokens, then restart the app.

**The app closes at once, right after the install.**
The phone is older than ARMv8.2. Build it again and remove the two
`-march=armv8.2-a+dotprod+fp16` lines from `app/build.gradle.kts`.

**"Gmail refused the login."**
Use an app password. 2-Step Verification must be on. Spaces in the password
are fine; the app removes them.

**"Gmail did not find that email. Read the list again."**
The email moved to another folder, or someone deleted it. Say
`show me my emails` again.

**"Spotify is not on this phone."**
Install Spotify, or choose another music app in the settings.

## Credits

- [llama.cpp](https://github.com/ggml-org/llama.cpp), MIT license.
- [Qwen3.5-4B](https://huggingface.co/Qwen/Qwen3.5-4B) by Alibaba Qwen.
- GGUF files from [unsloth](https://huggingface.co/unsloth/Qwen3.5-4B-GGUF).
