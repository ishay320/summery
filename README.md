# Summery

Personal Android app (sideload only) for Hebrew meetings and phone calls. You record or import audio; the phone transcribes it and identifies the speakers; an LLM you configure summarizes the transcript.

See [ARCHITECTURE.md](ARCHITECTURE.md) for how the code is organized.

- Transcription runs on the device: **Zipformer-2 66M Hebrew** (default, fast) or **Whisper large-v3-turbo (ivrit.ai)**, both downloaded from Settings.
- Speaker identification uses sherpa-onnx (wespeaker ResNet34-LM embeddings, clustered on the phone).
- Only transcript text goes to the LLM you configure (Gemini, any OpenAI-compatible server, or Anthropic). Audio never leaves the phone.
- Summary notes: on a recording's Summary tab you can add notes (extra information, corrections such as "you missed that X was said", or instructions on what to emphasise), by typing or by dictating. Every note is kept. The summary is regenerated from the transcript plus all notes. A history keeps the notes and every generated summary version per recording; you can browse it and restore an older version. Notes and history are deleted with the recording.
- Notes are sent to the configured LLM together with the transcript. Dictation uses the app's own on-device speech recognition (the same engine as transcription), started and stopped by tapping the microphone, up to 120 seconds per note. Dictated audio never leaves the phone and is not stored; only the resulting note text is sent to the LLM.
- Day and person summaries: the day headers (By date) and person headers (By person) have a **Summarize** button. It combines the saved summaries of those recordings, not their transcripts, into one overview whose points link back to the recordings, and runs only when you ask: one LLM call, more only for very large selections. The recording summaries, their titles and, when known, your saved voice name are sent to the configured LLM. The overview is saved and marked out of date when its recordings change. Deleting a recording does not remove its content from a saved overview until you update or delete the overview.
- The language, headings and style of day and person summaries are editable under **Settings → Prompt presets → Day & person summaries**; the default is Hebrew.
- Feedback (the **Feedback** button on the main screen) sends only what you write, the type you pick, an optional photo you attach, the app version, your phone's manufacturer and model, the Android version and SDK level, and a timestamp to Google Firebase Firestore, and only when you press Send. No transcripts, recordings or device identifiers are included.
- Updates: at app start the app silently checks GitHub Releases of the public repo `ishay320/summery`. If a newer build exists, an **Update** button appears on the main screen (see [Updates](#updates)).

## Requirements

| Tool | Version | Notes |
|---|---|---|
| JDK | **17** | Do not use a newer JDK (the Android Gradle Plugin used here fails on JDK 27). |
| Android SDK | platform **35**, build-tools 35 | Set the path in `local.properties` (see below). |
| Android NDK | **27.2.12479018** | Needed for the native Whisper libraries. |
| CMake | **3.22.1** | Install from the SDK Manager. |
| Host C++ compiler | `g++` or `clang++` on `PATH` | Only for the optional Vulkan GPU library; if missing, it is skipped and the CPU libraries still build. |
| `adb` | any recent | `platform-tools` from the SDK. |
| Internet | | First build downloads Gradle dependencies and the 52 MB sherpa-onnx library. |

The Gradle wrapper (`./gradlew`) is included, so Gradle itself needs no install.

Install the SDK pieces with the command-line tools if you do not use Android Studio:

```sh
sdkmanager "platforms;android-35" "build-tools;35.0.0" "ndk;27.2.12479018" "cmake;3.22.1" "platform-tools"
```

## Configure

1. Point Gradle at the SDK: create `local.properties` in the project root (it is git-ignored):

   ```properties
   sdk.dir=/home/you/Android/Sdk
   ```

2. Set `JAVA_HOME` to the JDK 17 from [Requirements](#requirements):

   ```sh
   export JAVA_HOME=/path/to/jdk-17
   ```

## Build

```sh
./gradlew :app:assembleDebug
```

Result: `app/build/outputs/apk/debug/app-debug.apk` (about 230 MB; it is a debug build with unstripped native libraries for `arm64-v8a`).

Notes about the first build:

- It takes several minutes. The native libraries (`libwhisper.so`, `libwhisper_v8fp16_va.so`, `libwhisper_vulkan.so`) are compiled from the vendored sources in `third_party/`; the Vulkan one generates hundreds of shaders and is the slowest part. Later builds are incremental.
- The sherpa-onnx library is downloaded automatically by the `fetchSherpaOnnx` task to `app/libs/sherpa-onnx-2.0.3.aar` and checked against a pinned SHA-256. It is not stored in git.
- To skip the Vulkan GPU library, pass `-DWHISPER_VULKAN=OFF` to the CMake arguments of the `:whisper` module (`whisper/build.gradle.kts`).

Run the unit tests:

```sh
./gradlew :app:testDebugUnitTest
```

## Install on a phone

The app targets Android 10+ (minSdk 29) on **arm64** phones only.

1. On the phone, enable **Developer options** (Settings → About phone → tap *Build number* 7 times) and turn on **USB debugging**. On Samsung, also turn off *Auto Blocker* (it blocks USB debugging).
2. Connect it with USB and accept the "Allow USB debugging?" prompt.
3. Check that the phone is listed as `device` (not `unauthorized`):

   ```sh
   adb devices
   ```

4. Install (re-running keeps your data):

   ```sh
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```

   Or build and install in one step: `./gradlew :app:installDebug`.

Without a cable: Developer options → **Wireless debugging** → *Pair device with pairing code*, then `adb pair <ip>:<port>` and `adb connect <ip>:<port>`.

You can also copy the APK to the phone and open it there (allow *Install unknown apps* for your file manager).

## First run on the phone

1. Grant the microphone and notification permissions when asked. Allow background recording (battery optimization exemption) so recording survives when you minimize the app.
2. **Settings → Transcription:** pick the engine and download its model over Wi-Fi (Zipformer ≈ 72 MB, default; Whisper turbo q5_0 ≈ 574 MB).
3. **Settings → Summarization provider:** choose a provider, paste your API key, tap *Fetch models* and pick one. Keys are stored in the Android Keystore.
4. Optional: **Settings → Speaker identification** → turn it on and download the speaker model (26 MB).
5. Optional: to send a suggestion or bug report, use the **Feedback** button at the top of the main screen (see [Feedback backend](#feedback-backend-firebase)). Nothing is sent unless you press Send.
6. Record, or import audio (file picker, "Share" from another app, or a watched folder such as your dialer's call-recording folder).

## Updates

At app start the app silently asks the GitHub API (`api.github.com`, unauthenticated) for the latest release of the public repo `ishay320/summery`. The release tag is `build-<N>`, where `N` is the app's `versionCode`. If `N` is greater than the installed version, an **Update** button appears on the main screen. Tapping it downloads the release's `.apk` from GitHub and opens the Android installer. The first time, allow *Install unknown apps* for Summery when Android asks.

There is no account and no sign-in. The only data involved is what any HTTPS request reveals to GitHub, such as your IP address.

## Releasing an update

1. Bump `versionCode` in `app/build.gradle.kts`.
2. Export a fine-grained GitHub token with *Contents: read and write* on `ishay320/summery`: `export GITHUB_TOKEN=...`
3. Run `scripts/release.sh "notes"`.

## Feedback backend (Firebase)

The in-app feedback writes one anonymous document per message to the Firestore collection `feedback` (fields `type`, `text`, `appVersion`, `createdAt`, and the optional `photo`: a compressed JPEG stored as base64 text).

1. Put your Firebase project's `app/google-services.json` in place (the build needs it; it is the Firebase config for package `com.ishay.summery`).
2. In the Firebase console, create a Firestore database. Publish [`firebase/firestore.rules`](firebase/firestore.rules) either by pasting the file in Firestore Database → Rules and *Publish*, or from the project root with `npx firebase-tools deploy --only firestore:rules`. The rules allow only creating `feedback` documents with exactly those fields; nothing can be read, changed or deleted from the app.
3. Read the feedback in the Firebase console: Firestore Database → Data → `feedback`.

## Troubleshooting

- **`adb devices` shows nothing or `unauthorized`:** USB debugging is off, the cable is charge-only, or the phone's authorization prompt was not accepted. Replug and accept the prompt.
- **Gradle fails with a Java/AGP error:** `JAVA_HOME` points to a JDK other than 17.
- **NDK or CMake not found:** install the exact versions above with the SDK Manager.
- **Native build says `whisper_vulkan skipped`:** a host C++ compiler or the NDK `glslc` is missing. The app still works on the CPU. See `whisper/README-vulkan.md`.
- **Download of sherpa-onnx fails:** check the internet connection; delete `app/libs/*.aar` and rebuild.
- **App closes on speaker identification or GPU use:** both run in separate processes and report a failure message instead; look at `adb logcat` for the tags `WhisperAccel`, `LiveAsr`, `Asr` and `DiarizeWorker`.

## License

Summery is licensed under the terms in [LICENSE](LICENSE). The third-party components listed below keep their own licenses.

## Licenses of what it uses

Whisper.cpp (MIT), sherpa-onnx (Apache-2.0), ivrit.ai Zipformer model (CC-BY-4.0, by Yakov Kolani / ivrit.ai), ivrit.ai Whisper models (Apache-2.0), wespeaker ResNet34-LM.
