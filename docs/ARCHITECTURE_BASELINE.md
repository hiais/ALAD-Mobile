# ALAD-Mobile 架构摸底与真机 Shizuku 权限基线报告

> [!NOTE]
> **历史调研快照（已过时）**：本文档记录的是 Shizuku 落地前的基线调研与真机权限预检结果（2026-12-31，基于 `main` `e6c2249`）。现行 `dev-mod` 架构、Shizuku `LOOP_BACK` 双轨 `USAGE_MEDIA` 混音、双模型配置与开发红线请以根目录 [AGENTS.md](../AGENTS.md) 和当前源码为准。

> 生成时间：2026-12-31  
> 基线分支：`dev-mod`（基于 `main` commit `e6c2249`）  
> 构建栈：AGP `8.5.0` · Kotlin `1.9.24` · Compose Compiler `1.5.14` · Gradle Wrapper `9.3.0` · JDK `17`（Temurin）· `minSdk 29` / `compileSdk 34` / `targetSdk 34` · 无 NDK

---

## 1. 整体数据流与分层架构

```text
[MainActivity / TransparentCaptureActivity]
   │ 申请 RECORD_AUDIO (+ POST_NOTIFICATIONS) 与 MediaProjection 授权
   ▼
[AudioDubbingForegroundService] (前台保活：mediaProjection|mediaPlayback)
   ├─► AudioCaptureManager (MediaProjection + AudioPlaybackCapture + AudioRecord)
   │      16kHz / Mono / PCM16 / 40ms (1280B) ──► AudioUtils (RMS 振幅) ──► DubbingSessionRepository
   │                                          └──► ALADWebSocketManager (Base64 PCM 上行)
   │                                                     │
   │                                                     ▼ WSS (Gemini Live BidiGenerateContent)
   │                                                     │
   │   ◄── AudioPlayerManager (AudioTrack 24kHz PCM16 + 人声 DSP + STREAM_MUSIC Ducking)
   │   ◄── DubbingSessionRepository (双语实时字幕 / 连接状态 / 混音 StateFlow 单一真源)
   ▼
[MainScreen / SettingsScreen]  &  [OverlayWidgetService (悬浮控制胶囊 + 悬浮双语字幕)]
```

---

## 2. 核心模块代码清单（`app/src/main`）

### 2.1 音频捕获核心（MediaProjection / AudioPlaybackCapture / AudioRecord）

| 文件路径 | 关键类 / 方法 | 职责与实现要点 |
|---|---|---|
| `app/src/main/kotlin/com/alad/app/core/audio/AudioCaptureManager.kt` | `AudioCaptureManager.startCapture(mediaProjection, appUid, onAudioData)`、`stopCapture()` | 基于 `AudioPlaybackCaptureConfiguration.Builder(mediaProjection)` 捕获 `USAGE_MEDIA` / `USAGE_GAME` / `USAGE_UNKNOWN`，通过 `excludeUid(appUid)` 防止采集自身配音形成回声环；以 `16kHz / MONO / PCM_16BIT`、`CHUNK_SIZE = 1280B`（40ms）在 `THREAD_PRIORITY_URGENT_AUDIO` 线程循环读取 `AudioRecord`。 |
| `app/src/main/kotlin/com/alad/app/core/audio/AudioUtils.kt` | `calculateRms()`、`normalizeRms()`、`smoothAmplitude()`、`processPcmAmplitude()` | 计算 16-bit PCM 音频 RMS 并做低通平滑，驱动主界面波形与悬浮胶囊 3 柱均衡器动效。 |
| `app/src/main/kotlin/com/alad/app/MainActivity.kt` | `checkPermissionsAndConnect()`、`launchScreenCapture()`、`startDubbingService()` | App 内启动入口：申请 `RECORD_AUDIO` / `POST_NOTIFICATIONS` 后拉起 `MediaProjectionManager.createScreenCaptureIntent()`，回调后以 `ACTION_START` 启动前台服务。 |
| `app/src/main/kotlin/com/alad/app/TransparentCaptureActivity.kt` | `requestScreenCapture()`、`startDubbingService()` | 透明 `singleInstance` 桥接 Activity（`excludeFromRecents="true"`），供悬浮控制胶囊在后台一键拉起 `MediaProjection` 授权弹窗并在 200ms 后无动画销毁。 |

> **改造关注点**：当前采集链路强依赖 `MediaProjection` 与 `AudioPlaybackCapture`，受制于第三方 App 清单中的 `allowAudioPlaybackCapture="false"` 限制以及每次会话需用户点击录屏授权弹窗；后续若接入 Shizuku 采集后端，可在 `AudioCaptureManager` 层抽象 `AudioCaptureSource` 接口做双后端切换。

---

### 2.2 音频播放与混音（AudioTrack / Smart Ducking）

| 文件路径 | 关键类 / 方法 | 职责与实现要点 |
|---|---|---|
| `app/src/main/kotlin/com/alad/app/core/audio/AudioPlayerManager.kt` | `start()`、`playAudioData()`、`setVoicePersona()`、`setDubbingAudio()`、`setOriginalMediaAudio()`、`stop()` | - **播放器**：`AudioTrack`（`24kHz / MONO / PCM_16BIT`、`MODE_STREAM`、`PERFORMANCE_MODE_LOW_LATENCY`），`AudioAttributes` 使用 `USAGE_ASSISTANT` + `CONTENT_TYPE_SPEECH`。<br>- **异步与 DSP**：通过无界 `Channel<ByteArray>` 在 `Dispatchers.IO` 消费，写入前做逐采样软件滤波（按 `Charon`/`Puck`/`Aoede`/`Fenrir`/`Kore` 调整音色）及二次曲线音量增益（`vol * vol * 1.35f` + `[-32767, 32767]` 软限幅）。<br>- **Smart Ducking 机制**：① `start()` 时申请 `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` 并在 `stop()` 释放；② 通过 `setOriginalMediaAudio()` 直接按比例调节系统 `AudioManager.STREAM_MUSIC` 音量（默认压低至初始值的 `0.30f`），结束时恢复 `initialMusicVolume`。 |

> **改造关注点**：当前混音依赖 `USAGE_ASSISTANT`（配音）与 `STREAM_MUSIC`（原声）分流；在部分厂商 ROM 上，系统媒体音量直接置 `0` 可能导致原 App 采集电平同步归零或触发系统音量条干扰，后续做精细化混音或 Shizuku 路由时需重点验证。

---

### 2.3 Gemini Live 通信与配置（WebSocket / 模型 / API Key / System Prompt）

| 文件路径 | 关键类 / 方法 | 职责与实现要点 |
|---|---|---|
| `app/src/main/kotlin/com/alad/app/core/network/ALADWebSocketManager.kt` | `connect()`、`sendGeminiSetup()`、`sendAudioData()`、`sendAudioNow()`、`disconnect()` | - **WebSocket 端点**：`wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=<apiKey>`。<br>- **模型名定义**（`sendGeminiSetup()` 第 161 行硬编码）：`models/gemini-3.5-live-translate-preview`。<br>- **核心 Setup 参数**：`generationConfig.responseModalities = ["AUDIO"]`、`speechConfig.voiceConfig.prebuiltVoiceConfig.voiceName`、`translationConfig`（`targetLanguageCode` + `echoTargetLanguage: true`）、顶层启用 `inputAudioTranscription`、`outputAudioTranscription`、`sessionResumption`。<br>- **System Prompt 拼接**（`sendGeminiSetup()` 第 154–183 行）：按 `targetLangCode` 查 `Languages.kt` 中的 `supportedDialects`，仅当选定方言存在 `promptInstruction`（或非空 `targetDialect`）时，写入 `systemInstruction.parts[0].text`：`"You are an expert real-time AI live audio dubber. $dialectInstruction. Maintain natural pacing and high clarity."`；未选方言时不发 `systemInstruction`。<br>- **音频流协议**：`realtimeInput.audio` 携带 `mimeType = "audio/pcm;rate=16000"` + Base64 PCM；`setupComplete` 前最多缓存在 `pendingAudio`（上限 8 块）。<br>- **下行解析**：兼容 camelCase/snake_case，分发 `outputTranscription`（译文字幕）、`inputTranscription`（原文字幕）、`modelTurn.parts[].inlineData`（24kHz PCM 音频）与 `turnComplete`。 |
| `app/src/main/kotlin/com/alad/app/data/repository/UserPreferencesRepository.kt` | `apiKeyFlow`、`updateApiKey()`、`targetLangFlow`、`voicePersonaFlow`、`dubbingModeFlow` 等 | 基于 Jetpack `Preferences DataStore`（文件名 `alad_settings`）持久化 `api_key`、语言/方言、混音比例、音色、模式（`HYBRID` / `AUDIO_ONLY` / `SUBTITLE_ONLY`）与双语字幕开关。（注：残留一个未使用的旧键 `ws_url`。） |
| `app/src/main/kotlin/com/alad/app/presentation/main/Languages.kt` | `supportedLanguages`、`DialectOption`、`supportedDialects` | 定义 100+ 语种列表及 7 个语种的方言 `promptInstruction` 模板。 |

---

### 2.4 核心 UI、悬浮窗与保活

| 文件路径 | 关键类 / 方法 | 职责与实现要点 |
|---|---|---|
| `app/src/main/kotlin/com/alad/app/core/service/AudioDubbingForegroundService.kt` | `onStartCommand()`、`startDubbing()`、`stopDubbing()`、`createNotification()` | 核心协调与保活前台服务（`START_NOT_STICKY`，通知渠道 `alad_dubbing_channel`，支持通知栏一键 Disconnect）；Android 14+ 规范注册 `MediaProjection.Callback`；动态监听混音/音色/模式变化实现**不断链实时切换**，仅在目标语言或方言变化时重连 WebSocket。 |
| `app/src/main/kotlin/com/alad/app/core/service/OverlayWidgetService.kt` | `OverlayWidgetService`、`FloatingControllerCapsule`、`FloatingCinemaSubtitles` | 继承 `LifecycleService`，配合 `ServiceSavedStateRegistryOwner.kt` 与 `ServiceViewModelStoreOwner.kt` 在 `WindowManager`（`TYPE_APPLICATION_OVERLAY`）中挂载两个可拖拽 Compose 悬浮窗：左上角控制胶囊（启停、3 柱电平、快捷静音、字幕开关）和底部居中双语字幕卡片（随状态动态切换可见性与 `FLAG_NOT_TOUCHABLE`）。 |
| `app/src/main/kotlin/com/alad/app/data/repository/DubbingSessionRepository.kt` | `DubbingSessionRepository` | 进程内单例 `StateFlow` 状态中心，解耦 Service 与 Compose UI；内置字幕流式增量去重拼接、180 字符滚动截断与 `turnComplete` 后 4.5s 自动清屏逻辑。 |
| `app/src/main/kotlin/com/alad/app/presentation/main/MainScreen.kt`、`MainViewModel.kt` | `MainScreen()`、`MainViewModel` | 主控制台：启停连接、语种/方言选择、双轨混音滑块（AI 配音 & 原声压低）、模式/音色快捷切换、悬浮窗权限引导与开关。 |
| `app/src/main/kotlin/com/alad/app/presentation/settings/SettingsScreen.kt`、`SettingsViewModel.kt` | `SettingsScreen()`、`SettingsViewModel` | 设置页：Gemini API Key 录入（支持掩码切换）、音色选择、配音模式（混合 / 仅配音 / 仅字幕）与双语字幕开关。 |
| `app/src/main/kotlin/com/alad/app/ui/theme/` | `Color.kt`、`Theme.kt`、`GlassComponents.kt` | 深色赛博玻璃拟态视觉主题与通用卡片/按钮组件。 |

---

### 2.5 权限与组件清单（`app/src/main/AndroidManifest.xml`）

- **已声明权限（7 项）**：
  - `android.permission.INTERNET`
  - `android.permission.RECORD_AUDIO`
  - `android.permission.FOREGROUND_SERVICE`
  - `android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK`
  - `android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION`
  - `android.permission.SYSTEM_ALERT_WINDOW`
  - `android.permission.POST_NOTIFICATIONS`
- **Service 与 `foregroundServiceType`**：
  - `AudioDubbingForegroundService`：`android:foregroundServiceType="mediaProjection|mediaPlayback"`，`exported="false"`
  - `OverlayWidgetService`：未声明 `foregroundServiceType`（普通 `LifecycleService`，依赖 `SYSTEM_ALERT_WINDOW`），`exported="false"`

---

## 3. 真机 Shizuku 音频权限预检结果

### 3.1 设备信息
- **连接方式**：无线 ADB（测试机）
- **系统环境**：ColorOS / Android `17`（API `37`）

### 3.2 探测命令与原始输出
命令：
```powershell
adb shell dumpsys package com.android.shell | Select-String -Pattern "CAPTURE_AUDIO_OUTPUT|MODIFY_AUDIO_ROUTING|CAPTURE_VOICE_COMMUNICATION_OUTPUT"
```
输出：
```text
android.permission.MODIFY_AUDIO_ROUTING
android.permission.CAPTURE_VOICE_COMMUNICATION_OUTPUT
android.permission.CAPTURE_AUDIO_OUTPUT
android.permission.MODIFY_AUDIO_ROUTING: granted=true
android.permission.CAPTURE_VOICE_COMMUNICATION_OUTPUT: granted=true
android.permission.CAPTURE_AUDIO_OUTPUT: granted=true
android.permission.MODIFY_AUDIO_ROUTING: granted=true
android.permission.CAPTURE_VOICE_COMMUNICATION_OUTPUT: granted=true
android.permission.CAPTURE_AUDIO_OUTPUT: granted=true
```

### 3.3 结论与工程建议
- **明确结论**：**该 ROM（OPPO ColorOS / Android 17）完全具备 Shizuku 音频特权前提条件**。`com.android.shell`（UID 2000）对 `CAPTURE_AUDIO_OUTPUT`、`MODIFY_AUDIO_ROUTING`、`CAPTURE_VOICE_COMMUNICATION_OUTPUT` 三项系统级权限均已授予（`granted=true`）。
- **可行路径**：可通过 Shizuku `UserService` 在 shell 进程内直接构建系统级 `AudioRecord` / `AudioMix`（`REMOTE_SUBMIX` 或基于 `AudioPolicy` 的动态回环路由），实现：
  1. **绕过 `allowAudioPlaybackCapture="false"`**（覆盖 DRM 音视频与禁止录屏捕音的 App）；
  2. **免去每次启动的 `MediaProjection` 系统录屏授权弹窗**；
  3. 具备探索通话/语音下行采集（`CAPTURE_VOICE_COMMUNICATION_OUTPUT`）与独立音频路由控制（`MODIFY_AUDIO_ROUTING`）的权限基础。
- **落地前注意点**：`dumpsys package` 验证的是 PackageManager 权限授予；在 Android 17 / ColorOS 上实际接入 Shizuku `UserService` 时，仍需实测一次 `AudioRecord` 初始化与音频策略注册（排查 SELinux / AppOps 隐性拦截及 `REMOTE_SUBMIX` 并发占用行为）。
