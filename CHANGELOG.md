# Changelog

All notable changes to **ALAD+** (`com.alad.plus`) are documented in this file.
The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and uses [Semantic Versioning](https://semver.org/).

## [1.3.4] - 2027-01-01

### Added
- Visible **Auto-check on startup** toggle in Settings (off by default, opt-in) controlling the 24-hour GitHub Releases background check; manual **Check for Updates** remains available anytime
- Obtainium subscription instructions in `README.md` and `README-zh.md`, plus dynamic latest-release download badge
- Fastlane store metadata (`fastlane/metadata/android/en-US` with icon and screenshots, and `zh-CN` text) for F-Droid / IzzyOnDroid compatibility

### Changed
- Startup update checks are now disabled by default until explicitly enabled by the user

## [1.3.3] - 2027-01-01

### Added
- In-app auto-update via GitHub Releases with streaming download progress, SHA-256 verification (`assets[].digest`), `FileProvider` install flow, and 24-hour throttled launch check
- Manual **Check for Updates** card in Settings showing current version and build code
- Rate-limit-free GitHub web `302` redirect fallback when `api.github.com` is throttled on shared VPN IPs
- Clean Markdown formatting for release notes in the update dialog
- Simplified Chinese documentation (`README-zh.md`), language switchers across READMEs, `CHANGELOG.md`, and GitHub Bug Report template

### Changed
- CI release workflow now extracts matching release notes from `CHANGELOG.md` and standardizes release titles as `ALAD+ vX.Y.Z`

## [1.3.2] - 2027-01-01

### Added
- Allow single-app or full-screen `MediaProjection` consent when starting capture
- Add WebSocket backpressure protection to keep streaming responsive
- Add local pre-commit secret/file guard and stricter `.gitignore` rules

### Fixed
- Clamp `MediaProjection` original volume floor to 1% and persist baseline for crash recovery
- Lock subtitle turns to prevent flickering during rapid updates

## [1.3.1] - 2027-01-01

### Added
- Improve dubbing timbre with `CONTENT_TYPE_MOVIE`, cleaner gain headroom, and a 21-tap FIR downsampler
- Add conditional reset action in the subtitle style sheet
- Upgrade notification console and dual-edge floating capsule docking

### Changed
- Default WebSocket `voicePersona` to `VOICE_AUTO` for natural voice replication
- Slim floating controller capsule to a 3-button toggle with 3.5s auto-tuck
- Simplify floating cinema subtitles (no border/divider, direct vertical drag, stabilized preview height)
- Simplify foreground notification action to Stop-only
- Remove redundant scene presets and placeholder badges/labs from UI

### Fixed
- Prevent Shizuku `AudioPolicy` mute deadlock, add zero-alloc passthrough pool, DSP sleep, and faster network recovery
- Harden `MediaProjection` consent, callback lifecycle, and volume policy

## [1.3.0] - 2027-01-01

### Added
- Rebrand to **ALAD+** (`com.alad.plus`) with a true dual-track `USAGE_MEDIA` mixer via Shizuku `LOOP_BACK`
- Decoupled floating controller capsule and bottom-anchored bilingual cinema subtitles (auto-hide, click-through lock, landscape layout)
- 8-language in-app UI switcher with `localeConfig`, adaptive icon, Quick Settings tile, and CI release signing

### Changed
- Liquid Glass UI redesign with spring transitions, haptics, and R8 minification for release builds

### Fixed
- Async teardown, `AudioTrack` recovery, WebSocket fatal stop handling, digital silence gate, and zero-copy capture
- Suspend hidden overlay animations, lock subtitle slot height, and prevent PiP foreground overlay collision
