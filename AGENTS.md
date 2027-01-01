# ALAD+ (ALAD-Mobile) Engineering & AI Collaboration Guide

> Single source of truth for AI-assisted development on this repository. Keep concise; update this file when core architecture or invariants change.

## 1. Project Snapshot

- **App / Build**: Android native (Kotlin `1.9.24`, AGP `8.5.0`, Gradle `9.3.0`, JDK `17`, Compose Compiler `1.5.14` with `strongSkipping=true`, `minSdk 29`, `compileSdk 34`, `targetSdk 34`).
- **Package split**: `namespace = "com.alad.app"`, `applicationId = "com.alad.plus"` (debug: `com.alad.plus.dev`). Never confuse Manifest/code package (`com.alad.app`) with installed application ID (`com.alad.plus[.dev]`).
- **Core pipeline**:
  - **Capture (`AudioCaptureSource`)**:
    1. `ShizukuAudioCaptureSource` (preferred in `AUTO` mode): runs `ShizukuAudioCaptureService` in UID 2000 shell via AIDL (`IShizukuAudioCapture`), captures 48kHz stereo via `AudioPolicy` (`ROUTE_FLAG_LOOP_BACK`), re-renders original media via internal `USAGE_MEDIA` `AudioTrack` (software perceptual gain), and 3:1 downsamples to 16kHz mono for Gemini.
    2. `AudioCaptureManager` (`MediaProjection` + `AudioPlaybackCapture` fallback): captures 16kHz mono directly; original volume uses system `STREAM_MUSIC` ducking.
  - **Network (`ALADWebSocketManager`)**: Gemini Live `BidiGenerateContent` WSS. Supports translate model (`models/gemini-3.5-live-translate-preview` + `translationConfig`), generic live model (`models/gemini-2.5-flash-native-audio-preview-12-2025` + `systemInstruction`), custom WSS proxy, and `VOICE_AUTO` (omits `speechConfig` for voice replication).
  - **Playback (`AudioPlayerManager`)**: 24kHz mono `AudioTrack` (`USAGE_MEDIA` under Shizuku dual-track mixer; `USAGE_ASSISTANT` under MediaProjection fallback).
  - **State & Services**: `UserPreferencesRepository` (DataStore `alad_settings`) + `DubbingSessionRepository` (runtime `StateFlow` single source of truth) + `AudioDubbingForegroundService` + `OverlayWidgetService` (decoupled `FloatingControllerCapsule` & `FloatingCinemaSubtitles`) + `ALADTileService` + `TransparentCaptureActivity`.
  - **Auto-Update (`core/update/`)**: `AppUpdateChecker` (GitHub Releases API with `302` web redirect fallback for rate-limited IPs + Markdown note cleanup), `ApkDownloader` (streaming OkHttp download + `assets[].digest` SHA-256 verification), `ApkInstaller` (`FileProvider` scoped to `cache-path` `updates/`), `AppUpdateManager` + `UpdateDialog.kt`.

## 2. Hard Invariants (Do Not Break)

1. **Shizuku + AIDL + R8 safety**:
   - `release` enables `isMinifyEnabled = true` and `isShrinkResources = true`.
   - Any change to `ShizukuAudioCaptureService` constructors/methods, `IShizukuAudioCapture.aidl`, or `@Keep` reflection targets **must** stay synced with `app/proguard-rules.pro`.
   - Any behavioral or IPC change in `ShizukuAudioCaptureService` **must** bump `SERVICE_VERSION` in `ShizukuAudioCaptureSource.kt` so stale shell UserService processes are replaced.
2. **Audio echo prevention & lifecycle serialization**:
   - Always pass and preserve `excludeUid` in both Shizuku and MediaProjection capture paths to prevent feedback loops.
   - Never bypass `AudioDubbingForegroundService.teardownExecutor` — rapid Stop → Start must serialize old `AudioPolicy`/Shizuku teardown before new capture startup.
   - Never perform blocking Shizuku IPC or `AudioRecord` I/O on the main thread.
3. **Hot-path & Compose performance**:
   - 20ms/40ms PCM audio callbacks must avoid per-chunk allocations and noisy logging; keep the 3s digital-silence gate intact.
   - Respect `DubbingSessionRepository.isAmplitudeObserved` before publishing high-frequency amplitude updates.
   - In `OverlayWidgetService`, hidden overlays must suspend animations; subtitles stay bottom-anchored with fixed slots and direct vertical dragging.
4. **Live-apply vs WebSocket-reconnect boundary**:
   - **No WS reconnect**: dubbing/original volume & mute, `dubbingMode`, `showDualSubtitles`, overlay position/style.
   - **Reconnects WS**: `apiKey`, `sourceLang`, `targetLang`, `targetDialect`, `voicePersona`, `wsUrl`, `modelName`, `customPrompt`.
5. **8-language i18n parity**:
   - `app/src/main/res` maintains 9 synchronized `strings.xml` files (`values` + `en`, `zh`, `zh-rTW`, `ja`, `ko`, `es`, `fa`, `ar`; `values-en` must match `values`), plus `xml/locales_config.xml`. Every string key add/edit/delete must update all 9 files and pass `AppLocaleManagerTest`.
6. **Secrets & signing**:
   - Never commit `*.jks`, `*.keystore`, `local.properties`, `*.apk`, or plaintext API keys.
7. **Release & auto-update contract**:
   - `CHANGELOG.md` is the single source of truth for GitHub Release notes (`.github/workflows/build.yml` extracts `## [X.Y.Z]` on `v*` tags). Keep `CHANGELOG.md` and `.github/ISSUE_TEMPLATE/` pure English; localized overviews live in separate `README-*.md` files.
   - Every release must bump `versionCode` + `versionName` in `app/build.gradle.kts`, add the matching `## [X.Y.Z]` entry in `CHANGELOG.md`, and push tag `vX.Y.Z`.
   - Keep `ALAD-Plus-v*.apk` asset naming, `https://`-only update URLs, SHA-256 verification, and the `302` redirect fallback synced with `.github/workflows/build.yml`. Never commit temporary downgraded test versions.

## 3. Code Evolution Rules

- **Minimal & surgical**: Keep changes scoped to the task; do not add speculative abstractions or reformat unrelated code.
- **Pure-logic unit tests**: Extract non-trivial state policies (audio math, WS config, subtitle merge, overlay lifecycle, locale rules) into pure/internal testable units under `app/src/test/kotlin/com/alad/app/`.
- **Progressive splitting (no big-bang rewrites)**: When editing any 1000+ LOC file (`MainScreen.kt`, `OverlayWidgetService.kt`, `SettingsScreen.kt`, `AudioDubbingForegroundService.kt`), opportunistically extract the touched UI section or cohesive helper into its own file (target ≤ 500 LOC/file).

## 4. Verification & High-Risk Self-Review

### Standard Definition of Done
- **Normal changes**: `./gradlew testDebugUnitTest lintDebug assembleDebug`
- **Touching Shizuku, AIDL, `proguard-rules.pro`, dependencies, or `build.gradle.kts`**: also run `./gradlew assembleRelease`
- **On-device audio / Shizuku / overlay changes**: use workspace skill `adb-smoke-verify` when a device is attached.

### High-Risk Diff Checklist
Whenever a diff touches `core/audio/`, `core/service/`, `core/network/`, `core/update/`, `AndroidManifest.xml`, or `proguard-rules.pro`, explicitly verify before finishing:
- [ ] No main-thread blocking IPC / `AudioRecord` / `AudioTrack` teardown.
- [ ] `teardownExecutor` serialization and `excludeUid` echo exclusion preserved.
- [ ] `SERVICE_VERSION` bumped and R8 keep rules intact if Shizuku/AIDL changed.
- [ ] Coroutine scopes, `AudioTrack`, `ParcelFileDescriptor`, and `WindowManager` views cleaned up on all error/stop paths.
- [ ] Overlay hidden state stops animations and preserves non-touchable hidden / PiP behavior.
- [ ] Auto-update changes preserve `https://`-only URLs, `file_paths.xml` scoped to `cache-path` `updates/`, and release/changelog contract.
- [ ] All 9 `strings.xml` files updated if any UI copy changed.
