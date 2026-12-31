---
name: adb-smoke-verify
description: >-
  Build, install, and run a fast ADB on-device smoke check for ALAD+ (debug or release),
  verifying Shizuku permissions, foreground dubbing service startup, audio capture backend,
  WebSocket lifecycle, and overlay stability via filtered logcat. Use when modifying audio,
  Shizuku, foreground service, overlay, or WebSocket code and an Android device is connected.
---

# ALAD+ ADB On-Device Smoke Verification

Use this runbook after unit tests pass to verify real-device behavior (especially Shizuku `AudioPolicy`, audio routing, and overlay windows, which unit tests cannot exercise).

## 1. Pre-flight Device & Shizuku Check

```powershell
adb devices -l
```

- If no device is in `device` state, stop and report to the user (do not guess runtime behavior).
- For Shizuku capture verification, check shell audio privileges on the target device:

```powershell
adb shell dumpsys package com.android.shell | Select-String -Pattern "CAPTURE_AUDIO_OUTPUT|MODIFY_AUDIO_ROUTING"
```

## 2. Build & Install Debug APK

Debug package ID is `com.alad.plus.dev` (release is `com.alad.plus`).

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug --no-daemon
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

If verifying R8 / ProGuard / Shizuku reflection on release:

```powershell
.\gradlew.bat assembleRelease --no-daemon
adb install -r app\build\outputs\apk\release\app-release.apk
```

## 3. Clear Logcat & Launch App

```powershell
adb logcat -c
adb shell monkey -p com.alad.plus.dev -c android.intent.category.LAUNCHER 1
```

(Replace `com.alad.plus.dev` with `com.alad.plus` if testing release.)

## 4. Capture Filtered Runtime Logs

Ask the user to start/stop a dubbing session (and toggle overlay/mute if relevant), or capture logs right after triggering the scenario:

```powershell
adb logcat -d -v time -s DubbingService:V ShizukuCaptureSource:V ShizukuAudioCaptureSvc:V AudioPlayerManager:V ALADWebSocketManager:V AndroidRuntime:E
```

## 5. Pass Criteria

Verify in the log output:
1. **No crashes**: zero `FATAL EXCEPTION` under `AndroidRuntime`.
2. **Expected capture backend**: `ShizukuCaptureSource` binds cleanly (matching `SERVICE_VERSION`) and starts 48kHz stereo loop-back without repeated rebuilds, or falls back cleanly to MediaProjection if Shizuku is unavailable.
3. **Clean stop / rapid restart**: stopping a session releases `AudioPolicy` / `AudioTrack` / WebSocket cleanly with no `RejectedExecutionException` or lingering audio hijack.
4. **WebSocket health**: connects and receives `setupComplete` without reconnect loops or fatal error storms.
