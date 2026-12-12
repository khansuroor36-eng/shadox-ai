# SHADOX AI — native Android app

A real Android app (Kotlin, Jetpack Compose, Gradle). One glowing orb on pure black.
Tap the orb, speak, SHADOX answers aloud with a deep voice. Tap while it speaks to interrupt.

- Speech in: Android `SpeechRecognizer`
- Speech out: **ElevenLabs** (deep male voice, low-latency model), with the phone's own `TextToSpeech` as automatic fallback
- Brain: Google Gemini (REST, `gemini-3.8-flash` with automatic fallbacks)
- No website, no WebView, no server, no Flask.

## Honest status

The APK was **not compiled or tested in the environment that wrote this code** (no Android SDK,
no network). The project is built by the included GitHub Actions workflow. If the first build
reports a compile error, paste the log lines to Claude and it will be fixed.

## 1. Build the APK (Termux, one command)

```bash
pkg update -y && pkg install -y unzip
termux-setup-storage            # once, allow storage
cd ~
unzip -o ~/storage/downloads/SHADOX_ANDROID_SOURCE.zip
cd SHADOX_ANDROID
bash build.sh
```

`build.sh` signs you in to GitHub (free account, one time), pushes the project to a **private**
repo `shadox-ai`, builds on GitHub, downloads `SHADOX_AI.apk` to your Downloads folder and opens
the installer. Takes about 5–8 minutes.

Manual alternative: create a private GitHub repo, upload these files, open the **Actions** tab,
run **Build SHADOX AI APK**, then download the `SHADOX_AI` artifact (a zip containing the APK).

## 2. Install the APK

1. Open `SHADOX_AI.apk` (Files > Download, or the installer `build.sh` opens).
2. Android asks to allow installs from this source (Termux / Files): allow it.
3. Tap **Install**. If Play Protect warns about an unknown developer, choose **Install anyway**
   (the app is signed with your own personal key, not a Play Store key).

## 3. Add your API keys (in Termux)

1. Gemini key (free): https://aistudio.google.com/apikey
   ElevenLabs key: https://elevenlabs.io/app/settings/api-keys (optional; Enter skips it)
2. In Termux:

```bash
cd ~/SHADOX_ANDROID
bash setup.sh
```

3. Prompts: `Enter your Google Gemini API Key:` then `Enter your ElevenLabs API Key:` — type or paste; nothing is shown.
4. The key is checked with Google, saved privately in Termux (`~/.shadox`, mode 600) and sent to
   the app. A dialog opens: tap **Save**. The app stores it encrypted (Android Keystore).

Change keys later: `bash change_api.sh` (both), `bash change_api.sh gemini`, or `bash change_api.sh eleven`.

## 4. Use it

Open **SHADOX AI**, tap the orb, allow the microphone, speak. Colours: calm purple/blue (idle),
bright cyan (listening, reacts to your voice), spinning arc (thinking), pulsing (speaking),
red/orange (error, also spoken). Tap while it speaks to cut in.

## Security design

- The key is not in the APK, source, or logs, and the app never displays it.
- Termux validates it over HTTPS (key passed to curl via stdin, not command line).
- Handover uses an Android intent; nothing is stored until you tap Save on a dialog that shows
  only a masked key.
- In the app it is AES-256-GCM encrypted with a non-exportable Keystore key; requests send it in
  the `x-goog-api-key` header over HTTPS only.
- Limit: any app that holds a key must be able to use it, so on a rooted phone it can be
  extracted. A truly keyless app needs your own server, which you ruled out. Use a free-tier key
  you can revoke.

## Voice notes

The deep voice depends on the phone's TTS engine. For best results install
**Speech Services by Google** and download an English (UK or US) male voice in
Settings > System > Languages > Text-to-speech. The app picks a male voice and lowers the pitch.

## Troubleshooting

- *"I need a Gemini key"* — run `bash setup.sh`.
- *Speech recognition not available* — install/enable Google app or Speech Services by Google.
- *`bash setup.sh` says it cannot open SHADOX AI* — install the APK first.
- *Build failed* — `bash build.sh` prints the failing log lines; send them to Claude.
- Updates install over the old app (fixed signing key); your saved key is kept.

## Voice (ElevenLabs) — chosen from ElevenLabs' own voice list

- Default voice: **Brian - Deep, Resonant and Comforting**, voice ID `nPczCjzI2devNBz1zQrb` (a premade voice, so it works on free plans).
- Hindi/Hinglish-in-Devanagari replies use **Ravnoor - Deep, Calm and Engaging**, voice ID `1Bb2eR8H6Jao7nDcKFPc`. This is a library voice and needs a paid ElevenLabs plan for API use; on a free plan the app falls back to Brian automatically.
- Model: `eleven_flash_v2_5` (low latency, multilingual including Hindi).
- I could read each voice's metadata but could not listen to previews, so listen yourself and tell me if you want a different one. IDs live in `VoiceConfig.kt` (and in app preferences, which the Phase 6 Settings screen will edit without rebuilding).
- Speech language for recognition defaults to `en-IN`; a Settings switch for Hindi (`hi-IN`) comes in Phase 6.

## Phase status

Phase 1 (Gemini + ElevenLabs voice + orb states + Termux two-key setup): written, **not compiled or run by me**.
Phases 2-6 (wake word, phone control, search/memory, reminders/screen, settings) are not started.

## Diagnostics (no PC needed)

Long-press the **SHADOX** title to open the diagnostics panel. Tap **RUN TEST** to check, in order:
microphone permission, speech-recognition services, Gemini, ElevenLabs, audio playback. Then tap the
orb and speak; the panel lists each stage (recognition started, text received, Gemini request and
response, ElevenLabs request, playback). It never shows keys or what you said. Same lines go to
Logcat with the tag `SHADOX`.
