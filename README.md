# Pocket Assistant

An assistant for an 8 GB Android phone. The model runs on the phone. Your
text does not leave the phone. No account, no API key, no subscription.

This is the new app in this repository. It has ten fixed commands, notes and
voice input, and it runs **Gemma 4 E2B**. The older app used Qwen 3.5 4B,
Gmail and music; its APKs are still in Releases.

## The 10 commands

You say one line. The app shows one question, and you press **Do it**.

| You say | The app does |
| --- | --- |
| `call Amma` | Calls the contact, or opens the dialer |
| `message Ali saying I am late` | Opens a text message with those words |
| `alarm 6:30` | Sets an alarm |
| `timer 10 minutes` | Starts a timer |
| `remind me to pay the bill at 5` | Adds a calendar event |
| `note buy milk` | Saves a note |
| `open WhatsApp` | Opens an app by name |
| `turn on the flashlight` | Turns the torch on or off |
| `battery` | Reads the battery level |
| any other question | Gemma answers it |

Known commands never use the model. They are instant and always the same.
A sentence that matches no command goes to Gemma.

## Notes

Notes are plain `.txt` files on the phone. The **Notes** tab adds, imports and
deletes them. A question searches your notes with plain word matching and gives
Gemma the best three passages. Search works with no model loaded.

## Voice

Press **Speak** on the Assistant tab. The phone speech app fills the text, and
the same command runs. The app does not listen in the background.

## The model

The **Model** tab downloads one model, then loads it:

| Model | Size | Note |
| --- | --- | --- |
| Gemma 4 E2B | 2.6 GB | Best answers |
| Qwen3 0.6B | 0.6 GB | Fastest, small answers |

The download needs Wi-Fi. After that the model is on the phone and works with
no internet. The app tries the phone GPU first and falls back to the CPU.

## Install

1. Open **Releases** and download `pocket-assistant-arm64.apk`.
2. Open the file on the phone. Allow "install unknown apps" if Android asks.
3. Start the app and allow the microphone, phone and contacts prompts.
4. Open the **Model** tab, download Gemma 4 E2B, then press **Load**.

## Add a command later

Add one entry to `CommandSpecs.all` in
`app/src/main/java/com/pocket/assistant/core/CommandSpec.kt`, then one case in
`CommandRunner`. Gemma reads the same table, so it learns the new command too.

## Limits

- **ARM64 only.** All 8 GB phones are arm64.
- **The model can be wrong.** Check important answers.
- **Slow first load.** The model takes about 10 seconds to load.
- **No Gmail and no music in this version.** The older app had them.
