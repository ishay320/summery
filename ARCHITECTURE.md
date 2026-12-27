# Summery: architecture and worker contract

Personal Android app (sideload only, no Play Store). Hebrew meetings and phone calls.
Record or import audio -> transcribe on-device (whisper.cpp + ivrit.ai Hebrew model) -> summarize with an
LLM API (text only, cheap) -> library with search, export, cost meter.

Priorities: **privacy** (audio never leaves the phone; only transcript text goes to the user-chosen LLM,
which can be a LAN/local OpenAI-compatible endpoint) and **low cost** (local ASR is free; summaries send text only;
cost meter shows spend).

## Toolchain (already installed on this machine)
- JDK 17: `~/.local/jdks/jdk-17.0.21.1+2` (system JDK 27 is too new for AGP; do NOT use it for Gradle)
- Android SDK: `~/Android/Sdk` (platforms 34 and 35, build-tools 34/35/36, NDK `27.2.12479018`, CMake `3.22.1`)
- Gradle 9.8.2 cached in `~/.gradle/wrapper/dists`. Network works.
- Target phone: recent-but-not-newest, Android 13-15 assumed, arm64-v8a. minSdk 29, compileSdk/targetSdk 35.

## Modules
```
:app      com.ishay.summery   Kotlin, Jetpack Compose (Material 3), Hilt, Room, DataStore, WorkManager, OkHttp, kotlinx.serialization
:whisper  com.ishay.summery.whisper   Android library; whisper.cpp (vendored in /third_party/whisper.cpp) + JNI + Kotlin wrapper
```

## Package layout (:app) and ownership. One slice = one worker. Touch ONLY your own paths.
```
domain/      CONTRACT (manager only): Models.kt, Contracts.kt. Read these first. Do not edit.
data/        Room DB, DAOs, repositories, DataStore settings, prompt presets (+ built-in Hebrew presets), usage/cost
recording/   mic foreground service, RecorderController impl, RecordingImporter impl, share-to intent, watched-folder worker
models/      ModelManager impl, catalog, resumable Wi-Fi-only downloader (WorkManager)
transcribe/  Transcriber impl, audio decode, resample, VAD chunking, TranscribeWorker
summarize/   Summarizer impl, providers (Gemini, OpenAI-compatible, Anthropic), SecretStore, ProviderModelLister, SummarizeWorker
pipeline/    Pipeline impl (WorkManager chain), NotifyWorker, Exporter impl, FileProvider
ui/app/      MainActivity, theme (RTL-first, dark/light), NavHost, permission flow; ui/library: LibraryScreen + record controls
ui/detail/   DetailScreen: audio player, tappable timestamped transcript (editable), summary view, re-summarize with preset, export
ui/settings/ SettingsScreen: models, transcription options, provider/keys/model, prompt presets editor, pipeline toggles, usage/cost
di/          (none: each slice has its own `<slice>/di/<Slice>Module.kt`)
```
Build wiring (Gradle, manifest, Application class, Hilt+WorkManager setup, wrapper) is owned by the **build** worker.
Manifest entries needed by a slice (services, receivers, permissions, intent filters, FileProvider):
the slice worker writes `app/src/main/java/com/ishay/summery/<slice>/MANIFEST_FRAGMENT.xml`
containing the `<uses-permission>`/`<service>`/etc. snippets with a one-line comment each, and the build worker merges them
into `AndroidManifest.xml`. (Do not edit AndroidManifest.xml yourself unless you own build.)

## Rules for everyone
- Package `com.ishay.summery.<slice>`. Kotlin only (except JNI C/C++ in :whisper). Hilt for DI, constructor injection, `@Singleton` impls.
- Bind your contract interfaces in `@Module @InstallIn(SingletonComponent::class)` inside your slice.
- WorkManager workers: `@HiltWorker` + `@AssistedInject`, input key `WorkKeys.RECORDING_ID`.
- Coroutines/Flow everywhere; no blocking on main. UI state via ViewModel + StateFlow, `collectAsStateWithLifecycle`.
- Hebrew/RTL: all UI must lay out correctly RTL and with mixed Hebrew/English text. User-facing strings in `res/values/strings.xml`
  (English) and `res/values-iw/strings.xml` (Hebrew). Use unique string-name prefixes per slice (`rec_`, `model_`, `lib_`, `detail_`, `set_`, `pipe_`)
  and write them to `app/src/main/res/values/strings_<slice>.xml` / `values-iw/strings_<slice>.xml` (one file per slice, no merge conflicts).
- NO build, lint, tests, or formatters while working. A single integration build happens after all workers finish. Write code that compiles by reading the contract carefully.
- No stubs, TODOs, placeholders, or fake fallbacks. If blocked by a missing contract item, handle it inside your slice and note it in your final report.
- Minimal comments: only for non-obvious invariants.
- Final report (<= 25 lines): files created, public entry points, manifest fragments, third-party deps you need added to the version catalog
  (exact `group:artifact:version` + which module), anything the integration step must know.

## Dependency versions: build worker pins them in `gradle/libs.versions.toml`.
Workers list what they need in their report; build worker's initial set already covers: Compose BOM + Material3 + navigation-compose,
Hilt (+ hilt-navigation-compose, hilt-work), Room (+ ksp, fts), DataStore preferences, WorkManager, OkHttp, kotlinx-serialization-json,
kotlinx-coroutines, Media3 (exoplayer), security-crypto/Tink, lifecycle-runtime-compose, activity-compose, documentfile.

## Behaviors by feature
**Recording**: foreground service type `microphone`; started only from a visible activity; MediaRecorder AAC m4a 16 kHz-or-higher mono,
file written continuously (crash keeps audio); notification with Pause/Resume/Stop; handles audio-focus loss and incoming calls (pauses/marks gap);
partial wake lock. After stop: insert `Recording`, call `Pipeline.onNewRecording`.
**Import** (calls come this way: dialer's recorder -> file): file picker (OpenDocument audio/*), `ACTION_SEND`/`SEND_MULTIPLE`/`VIEW` intent filter `audio/*`,
optional watched SAF folder scanned by a periodic worker (dedupe by uri+size+lastModified).
**Models**: default `ivrit-ai large-v3-turbo` GGML q5_0 (~574 MB) and q8_0 (~874 MB); also stock `small-q5_1` (~181 MiB).
The ivrit q5_0/q8_0 files live in a community repo (`tagidu/ivrit-whisper-large-v3-turbo-ggml-quantized`, files `ggml-ivrit-large-v3-turbo-q5_0.bin` / `...-q8_0.bin`);
q8_0 size is 874,188,075 bytes, sha256 starts `123a936e686b06d4...` (worker must fetch full hash/size from the HF API: `https://huggingface.co/api/models/<repo>?blobs=true` and pin them in the catalog).
URL pattern: `https://huggingface.co/<repo>/resolve/main/<file>`. Download: WorkManager, `NetworkType.UNMETERED` when wifiOnly, HTTP Range resume to `.part`, sha256 verify, atomic rename into `filesDir/models/`, free-space precheck, progress notification.
**Transcription**: whisper.cpp via JNI, `language=he`, greedy/beam small, `initial_prompt` = settings.glossary, threads = settings or performance-core count.
Decode with MediaExtractor+MediaCodec -> 16 kHz mono float. Energy-based VAD (no extra model) splits into <=30 s windows on silence; skip long silences;
checkpoint every window to TranscriptRepository; resume from last saved `endMs`. Foreground worker (dataSync/`specialUse` type, notification with progress). Honors cancel.
**Summarization**: text-only. Build prompt from `PromptPreset.prompt` (placeholders), map-reduce if transcript > ~12k tokens (chunk summaries -> final merge using the same preset).
Providers: Gemini (`generativelanguage.googleapis.com` v1beta generateContent, key in header `x-goog-api-key`), OpenAI-compatible (`/v1/chat/completions`, configurable base URL, works with Ollama/LM Studio/OpenRouter), Anthropic (`/v1/messages`).
Read token usage from each response -> `UsageRepository.record`. Model ids come from the provider's list endpoint, never hardcoded defaults beyond an editable text field.
**Presets (editable in settings)**: built-ins seeded in Hebrew: `meeting` (general), `standup`, `one_on_one`, `client_call`, `phone_call`, `interview`, `brainstorm`, `lecture`.
Each prompt asks for Markdown in Hebrew: short summary, key points, decisions, action items (owner/due if stated), open questions; presets differ in emphasis. User can edit/duplicate/delete/reset; chooses default; can pick a preset per recording when re-summarizing.
**Summary notes and history**: the Summary tab accepts user notes, typed or dictated. Dictation (transcribe slice) uses the on-device engine: tap to start/stop, up to 120 s, no stored audio. `SummaryNoteRepository` stores the note text in `summary_notes`. Each regeneration sends transcript + all notes (notes go only to the final call; map steps are unchanged) and `SummaryRepository.save(summary, notesCount)` also inserts a `summary_versions` row. History (`observeVersions`, newest first) can be restored with `restoreVersion` (no new version). `clear()` keeps versions; notes and versions are deleted with the recording (FK CASCADE). Schema: DB v10 (MIGRATION_9_10).
**Cost meter (idea 13)**: per-call tokens + cost (from user-editable price table, since prices churn); totals per recording and overall; unpriced calls flagged.
**Auto pipeline + export (idea 8)**: record/import -> transcribe -> summarize -> notification "Summary ready" (tap opens DetailScreen). Settings toggles: autoTranscribe, autoSummarize, notifyOnDone, onlyWhileCharging, deleteAudioAfterTranscribe.
Export: Markdown to share sheet (summary + optional transcript) and copy-to-clipboard.

## Screen entry points (ui slices must expose exactly these)
```kotlin
// ui/library/LibraryScreen.kt   (also hosts record button/controls + import button + search)
@Composable fun LibraryScreen(onOpenRecording: (Long) -> Unit, onOpenSettings: () -> Unit)
// ui/detail/DetailScreen.kt
@Composable fun DetailScreen(recordingId: Long, onBack: () -> Unit)
// ui/settings/SettingsScreen.kt  (internal sub-navigation allowed)
@Composable fun SettingsScreen(onBack: () -> Unit)
```
Routes in `ui/app/AppNavHost.kt`: `library`, `detail/{id}`, `settings`. Notification tap -> deep link `summery://recording/{id}`.
`ui/app` also handles the first-run flow: RECORD_AUDIO + POST_NOTIFICATIONS permission requests, battery-optimization exemption explainer.

## Speaker identification (diarization), added later
Optional stage after transcription using **sherpa-onnx** (separate native library; `whisper.cpp` stays the only ASR).
Pipeline: Transcribe -> (Diarize if `settings.diarization.enabled && autoRun` and the embedding model is installed) -> Summarize -> Notify; also manual `Pipeline.identifySpeakers(id)`.
Model: one ONNX file, `SPEAKER_EMBEDDING` = wespeaker ResNet34-LM (`dia-emb-wespeaker-resnet34-lm-v2`), downloaded by the Wi-Fi-only downloader. `AppSettings.diarization` holds the user options (see `DiarizationSettings`).
Flow: the isolated `:diarize` process decodes audio at 16 kHz and embeds 2 s windows (hop 500 ms) that are at least half covered by transcript segments, writing them to an embedding cache file. The app process clusters the windows (`SpeakerClustering`: automatic or fixed speaker count, Viterbi smoothing), assigns speakers to segments, and links them to people across recordings via `SpeakerRegistry` (`SpeakerMatcher`, cosine threshold 0.55).
Data: `Segment.speaker: Int?`, speaker display names per recording (`TranscriptRepository.renameSpeaker`), `Recording.speakersStatus`, `Recording.numSpeakers` (0 = auto-detect, >0 = exact count, set per recording before identification).
Slice ownership additions: `diarize/` (new slice: DiarizerImpl, DiarizeWorker, assignment algorithm; strings prefix `dia_`); data/models/pipeline/summarize/ui slices extend their own parts as above.
Contract additions are in domain/Models.kt + Contracts.kt (ModelKind, DiarizationSettings, Segment.speaker, Recording.speakersStatus, Recording.numSpeakers, ModelManager.pathOf, TranscriptRepository.setSpeakers/clearSpeakers/observeSpeakerNames/getSpeakerNames/renameSpeaker, RecordingRepository.setSpeakersStatus/setNumSpeakers, Diarizer, Pipeline.identifySpeakers). Re-read both contract files.

## Tasks by voice + AI (v0.1 feature)
Goal: a Tasks tab with a push-to-talk button. The user speaks a command; it is transcribed on-device, interpreted by the configured LLM, and applied:
create task, merge tasks, delete tasks, mark tasks done. Quick creation without AI: text field in the tab + launcher shortcut.
Later: sync with Google Tasks (`Task.externalId` reserved; nothing else prepared, no dead code).
Contract: `Task`, `TaskCommand`, `TaskCommandOutcome`, `VoiceCommandState` (domain/Models.kt); `TaskRepository`, `LlmCompletion`, `VoiceTranscriber`,
`TaskCommandRunner`, `VoiceCommandController` (domain/Contracts.kt). Re-read both contract files.

Flow: hold button -> `VoiceCommandController` (AudioRecord 16 kHz) -> `VoiceTranscriber` -> `TaskCommandRunner` (prompt = open tasks + command; reply = JSON commands)
-> `TaskRepository` -> Tasks tab (Flow). Outcome sentence + Undo shown in a snackbar/sheet. Only transcript text of the command and open task titles go to the LLM.

Slices (one worker each, touch only your paths):
| Slice | Paths | Work |
|---|---|---|
| data | data/db (TaskEntity, TaskDao, Migration 4->5, AppDatabase v5), data/repo/TaskRepositoryImpl, data/di, tests | table `tasks`, repo impl, merge in one transaction |
| summarize | summarize/LlmCompletionImpl + SummarizeModule binding, strings `sum_` if needed | one-shot completion via current provider, records usage |
| transcribe | transcribe/VoiceTranscriberImpl + TranscribeModule binding | reuse engines (Zipformer / whisper) for a PCM array, no DB |
| tasks (new) | tasks/ (+ tasks/di/TasksModule, MANIFEST_FRAGMENT.xml), strings `task_` | prompt builder, JSON parser (pure, unit-tested), runner with undo, mic capture controller |
| ui/tasks | ui/tasks/ (TasksScreen, TasksViewModel, PushToTalkButton, QuickAddSheet), strings `taskui_` | list (open / done), check/uncheck, swipe delete, hold-to-talk, quick-add, result snackbar with Undo |
| ui/app | ui/app (bottom nav Library/Tasks, route `tasks`, shortcut intents), res/xml/shortcuts.xml, manifest | launcher shortcuts "New task" (text quick-add) and "Voice task" (opens Tasks, starts hold-to-talk prompt) |
| reviewers | read-only | each worker's output is reviewed by a dedicated reviewer before integration build |
Entry point: `@Composable fun TasksScreen(onOpenSettings: () -> Unit, quickAction: TasksQuickAction? = null)`.
Intent actions: `com.ishay.summery.action.QUICK_TASK_TEXT`, `com.ishay.summery.action.QUICK_TASK_VOICE`.

## Task sources and Google Tasks sync (v0.2 feature)
Tasks live in the local Room DB (single store the UI reads). Optional **sources** mirror one remote list into it; `Task.source` says who owns a task
(`local` | `google` | future ids). Adding a backend = implement `TaskSource` and `@Binds @IntoSet` it; no UI/AI change except its settings row.
Contract: Models.kt (TaskSources, TaskSettings, TaskSourceConfig, newTaskSource(), Task.source, Subtask.externalId, TaskSyncState, SyncTask, TaskSourceState, RemoteTaskList, SyncResult, ConnectStep),
Contracts.kt (TaskRepository sync semantics, TaskSyncStore, TaskSource, TaskSyncManager), tasks/google/GoogleRemote.kt (GoogleTasksRemote, GoogleAuth, GoogleTasksException).

- Auth: Google Play Services Authorization API (no client secret; Android OAuth client matched by package + SHA-1). Setup guide: docs/GOOGLE_TASKS_SETUP.md. Tokens are short-lived, fetched per sync.
- Sync: full pull of the chosen list each time (small data), push of DIRTY/DELETED rows first. Conflict: newer timestamp wins (local `updatedAt` vs remote `updated`).
  Remote deleted + local CLEAN => purge locally; remote deleted + local DIRTY => local wins, recreated remotely.
- Google limits: `due` is date-only (local keeps the time while the date is unchanged); subtasks = child tasks (deeper levels flattened); no `source` move google -> local.
- Triggers (tasks/sync): manual, app foreground, debounced after local change, periodic WorkManager while any source is connected.
- Disconnect: choose to delete its tasks or keep them as local.

| Slice | Paths |
|---|---|
| data | migration 6->7, TaskSyncStore impl, repository sync semantics, TaskSettings in settings DTO |
| google api | tasks/google/{GoogleAuthImpl,GoogleTasksRemoteImpl,dto}, gradle dep, docs/GOOGLE_TASKS_SETUP.md |
| google sync | tasks/google/{GoogleTaskMapper,GoogleTaskSync,GoogleTaskSource}, tests |
| sync manager | tasks/sync/**, bootstrap, default source in AI runner + summary->tasks |
| settings ui | ui/settings/TaskAccountsSettings.kt |
| tasks ui | ui/tasks (badge, filter, sync button, source choice/move) |

## Feedback to the developer
Sent only when the user presses Send in the Feedback dialog, opened from the Feedback button in the LibraryScreen top bar. No opt-in setting. Contract: `FeedbackType`, `FeedbackRepository.send(type, text, photo: Uri?)` (domain/Contracts.kt).
The data impl writes one anonymous Firestore document to collection `feedback`: `type` (enum name), `text` (trimmed, 1..2000 chars), `appVersion`, `deviceModel` (manufacturer and model, e.g. "samsung SM-S928B"), `androidVersion`, `sdkInt`, `createdAt` (server timestamp), and optional `photo` (base64 NO_WRAP of a compressed JPEG, at most 900_000 chars).
No transcripts, recordings or device ids are sent. Backend rules (create-only, exactly those keys): `firebase/firestore.rules`; setup in README ("Feedback backend").

| Slice | Paths | Work |
|---|---|---|
| data | data/feedback (FirestoreFeedbackRepository), data/di | Firestore write with validation, photo JPEG compression and base64 encoding |
| ui/feedback | ui/feedback (FeedbackDialog, its ViewModel), strings `fb_`; LibraryScreen top-bar button | message field, type picker, optional single photo, send with result message |

## App updates (GitHub Releases)
Update check: `data/update` (UpdateChecker impl) queries `api.github.com` unauthenticated for the latest release of the public repo `ishay320/summery`, silently at app start.
The release tag is `build-<N>` (N = `versionCode`). If N > installed `versionCode`, the Update button in LibraryScreen is shown; `ui/app/UpdateViewModel` drives it.
Tapping Update downloads the release `.apk` and opens the Android installer (user allows *Install unknown apps* once). No account, no sign-in. Contract: `AppUpdate`, `UpdateChecker` (domain/Contracts.kt).


## Saved voices, speaker-based cutting, live speakers (current design)
- **Saved voices (not auto people).** Detected speakers are NOT turned into people. Each recording keeps one voice (unit centroid + seconds) per speaker in `speaker_links` (`personId` null until matched or saved). A *saved person* (`speaker_people`: name) has a gallery of up to 6 exemplars (`speaker_voices`); score = max cosine over exemplars; saving the same name again merges the voice into the gallery (closest pair merged when over 6). In a recording, a speaker takes a saved person's name when score >= 0.60 and 0.05 above the runner-up; only the best cluster of a recording keeps a person unless another scores >= 0.75 AND has cosine >= 0.5 to the best cluster (same voice in two states), then the diarizer merges them. The similarity condition stops a wrong gallery sample from pulling in a second speaker. When the user sets the number of speakers, a person goes to one cluster only and nothing is merged. Detail screen: see "Naming a speaker" below. Settings > People lists saved people, rename (merge on duplicate name), delete, merge, and registers a voice by reading aloud (`VoiceEnroller`). Lab caveat (lab/exp_Gallery, exp_Models2): on real phone data no global cosine threshold separates people across recordings/channels (call recording vs room: same person 0.2-0.4; two people in one room up to 0.6-0.7); thresholds are conservative and the user stays in control.
- **Voice of a speaker and odd exemplars** (`lab/exp_Outliers`, run on real recordings): the stored voice uses only windows >= 95% inside that speaker's own segments (all of them if none), drops the 10% least similar to their mean, then takes the speech-weighted unit mean (`SpeakerClustering.centroids`, offline and live). On save, `Gallery.save` first removes stored exemplars whose mean cosine to the others (new voice included) is < 0.3, never the new one and never below two. Speakers already stored keep their old voice until speaker identification is re-run on the recording.
- **Voice samples in People** (DB v18): `speaker_voices` keeps the source of each exemplar (recording + time range of the speaker's longest segment, so it survives re-running speaker identification; null when read aloud; folding two exemplars keeps the later one's source). The person sheet numbers the samples, shows each one's mean similarity to the others and whether it is closer to another person, plays the source, and removes one sample (never the last), optionally with the person's name on that recording (`SpeakerRegistry.removeVoice`).
- **Naming a speaker** (Transcript tab: speaker chips and the "Who is this?" sheet): naming saves the voice by default. `SpeakerRegistry.saveSpeaker` replaces the samples previously taken from that speaker, deleting an emptied person of another name. `removeSpeakerVoice` removes them and unlinks the speaker but keeps its name; `linkSpeaker` links without adding a sample. A speaker recognised from the gallery gets a sample only after the user confirms.
- **Cutting at speaker changes.** The embeddings, not the silence, decide the cut: after diarization `SpeakerSplitter` cuts transcript segments where the window labels change (windows fully inside the segment, run >= 1.5 s offline, cut at the midpoint of the window centres, word-precision when `Segment.wordStartsMs` exists, speech-proportional otherwise) and `TranscriptRepository.replaceSegments` stores the pieces. Live uses the same splitter (hop 1 s, min run 1 s). Root cause of the earlier 20 s segments: sherpa-onnx delivers `\u2581` as a plain space, so `TokenSegmenter` never found word boundaries; fixed (space = word start) and word start times are stored (`segments.wordStarts`).
- **Live speakers** (near real time, with live transcription): `LiveSpeakerSession` keeps a 40 s PCM ring, embeds 2 s windows (1 thread) inside every finished ASR segment, `LiveSpeakerTracker` labels/cuts online and names matched saved people; back-pressure degrades (half windows > 12 s lag, skip > 25 s). On stop a final offline-style pass renumbers speakers; the normal diarization may refine them.
- **Device tests**: `app/src/androidTest` runs the real pipeline on a phone (`lab/device/*.sh`); run with `adb shell am instrument`, NEVER `connectedDebugAndroidTest` (it uninstalls the app and wipes its data). Measured on SM-S901E: 108-137 ms/window at 4 threads, 285 ms at 1 (cool), 650-900 ms at 1 thread when thermally throttled; offline RTF 0.33-0.36.

## Tags (DB v15, default tag names localized by migration 15->16)
- Contract: `domain/Tags.kt` (`Tag`, `TagSource` USER/FOLDER/LLM, `TagRepository` with its priority and "suppressed" rules). Tables `tags`, `recording_tags` (PK recordingId+tagId, `source`, `suppressed`); migration 14->15 seeds Call/Meeting/Order. Tag names are appended to the FTS `title` column by `SearchIndexer`, so search finds them.
- Auto tags: no extra LLM call. `SummarizerImpl.makeSubtitle` sends the user's tags (name + description) together with the subtitle request and parses `{"subtitle","tags"}` (`RecordingMetaText`); unknown names are dropped, a reply that is not JSON falls back to the plain subtitle and leaves LLM tags untouched. No tags defined = the old subtitle-only call. Gated by `autoSubtitle`.
- Folder tags: `AppSettings.watchedFolderTags` (folder uri -> tag id) -> `WatchedFolderWorker` -> `RecordingImporter.import(..., folderTagId)` -> `TagRepository.addFolderTag`. Removing an auto tag keeps a suppressed row so it is not re-added.
- UI: `ui/common/TagChip`; library badges (max 3 + N) and a filter chip bar (AND of selected tags, done in `LibraryViewModel`); tag picker sheet in the detail screen; `ui/settings/TagsSettings` (manage tags) and a tag picker per watched folder in Import settings.
- AI tags in the detail tag sheet: `Summarizer.generateTags` (tags-only call, applies `setLlmTags`) and `Summarizer.suggestTags` (up to 6 NEW names from the summary + existing tag names, stored only when the user selects them). Library selection menu: "Summarize again" and "Re-tag" (`generateSubtitle` per recording, sequential).
- Templates: `AppSettings.watchedFolderPresets` (folder uri -> preset id) sets `Recording.presetId` at import (a new folder defaults to the Call tag + `phone_call`). The library record bar picks the template of the NEXT recording: `RecorderController.start(presetId)` -> `RecordingService` -> `Recording.presetId`; the choice resets after each start.

## Merged recordings (DB v17)
- A group is a `recordings` row with source `GROUP` and empty `audioPath`; `group_parts` (groupId, recordingId, position; a recording is in at most one group) links the parts. Contract: `GroupRepository`, `RecordingRepository.observeLibrary`, `Pipeline.mergeSummarize`.
- The group's transcript and speaker names are a stored copy built by `GroupTranscript.combine` (speakers unified by name, else stored voice), rebuilt by `refresh` when the group is opened. It is read-only in the UI; edit the part.
- "Separate" deletes only the group row. Deleting a part removes it from its group; a group with fewer than 2 parts is dissolved.

## Day and person summaries ("digests", DB v19)
- Contract: `domain/Digest.kt`.
- The language/sections part of the prompt is user-editable (Settings → Prompt presets; `AppSettings.digestDayTemplate` / `digestPersonTemplate`, blank = `defaultDigestTemplate`, Hebrew). Citation and task-line rules are always appended by `DigestPrompt`. These are not `PromptPreset`s, so they stay out of the preset pickers.
- One row per day or person in `digests` (PK `kind`, `groupKey`): the last finished result and the pending request are stored separately as JSON, so a running or failed update keeps the old result. A person's key is the library's person group key, so it changes when the caller/voice alias changes.
- Input is the saved per-recording summaries, never transcripts. `summarize/DigestWorker` -> `DigestGenerator` -> `LlmCompletion`; one call, map-reduce with `TranscriptChunker` when too long. The reply cites recordings as `[n]` = `DigestRequest.cited[n - 1]` and writes tasks as `- [ ]` lines.
- "Out of date" is computed on screen (`digestChanges`) from the recordings stored with the result versus the group's current summaries; nothing regenerates by itself.
- UI: `ui/digest` (confirm sheet, screen); entry buttons on the library's day and person headers. Group membership comes from `LibraryOrganizer` over the unfiltered library.
