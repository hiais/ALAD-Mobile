<div align="center">
  <a href="README.md">Read in English</a> | 🌐 <strong>简体中文</strong> | <a href="README-fa.md">خواندن به زبان فارسی</a>
</div>

<div align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" alt="ALAD Logo" width="120" />

<h1>🎙️ ALAD+ — AI 实时语音同传与配音（Android）</h1>

<p><strong>为任意 Android 应用提供实时 AI 语音配音与双语影院级悬浮字幕，基于 Google Gemini Live 与 Shizuku 双轨混音引擎驱动。</strong></p>

<p>
  <a href="https://github.com/hiais/ALAD-Mobile/stargazers"><img src="https://img.shields.io/github/stars/hiais/ALAD-Mobile?style=for-the-badge&color=FFD700" alt="Stars"></a>
  <a href="https://github.com/hiais/ALAD-Mobile/releases/latest"><img src="https://img.shields.io/github/v/release/hiais/ALAD-Mobile?style=for-the-badge&color=blue" alt="Latest Release"></a>
  <a href="https://developer.android.com/"><img src="https://img.shields.io/badge/Android-10%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Android"></a>
  <a href="https://kotlinlang.org/"><img src="https://img.shields.io/badge/Kotlin-1.9%2B-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white" alt="Kotlin"></a>
  <a href="https://aistudio.google.com/"><img src="https://img.shields.io/badge/Powered%20By-Gemini%20Live-00C896?style=for-the-badge&logo=google&logoColor=white" alt="Gemini"></a>
  <a href="#️-支持-78-种语言"><img src="https://img.shields.io/badge/Languages-78-blueviolet?style=for-the-badge" alt="78 Languages"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-green?style=for-the-badge" alt="MIT License"></a>
</p>

<p>
  <b>看任何外语视频、听任何外语播客，立刻用你的母语「听懂」并「看懂」。</b><br/>
  无订阅费 • 无需第三方账号 • 100% 免费开源
</p>

<p>
  <a href="https://github.com/hiais/ALAD-Mobile/releases/latest"><img src="https://img.shields.io/badge/下载_APK-最新版本-FF5722?style=for-the-badge&logo=android&logoColor=white" alt="下载 APK" /></a>
  &nbsp;
  <a href="https://github.com/hiais/ALAD-Mobile/releases"><img src="https://img.shields.io/github/downloads/hiais/ALAD-Mobile/total?style=for-the-badge&logo=github&logoColor=white&color=2ea44f" alt="总下载量" /></a>
</p>

<br/>

</div>

---

## 🌍 什么是 ALAD+？

**ALAD+（AI Live Audio Dubbing）** 是一款原生 Android 应用，旨在消除移动设备上的语言障碍。在后台运行时，ALAD+ 可直接捕获任意前台应用（YouTube、Netflix、Spotify、播客、Twitch 等）的内部系统音频，通过高速 WebSocket 流式传输至 Google **Gemini 3.5 Live Translate** 模型，实时播放自然流畅的母语配音，并同步显示双语悬浮字幕。

与传统字幕工具或高延迟翻译器不同，ALAD+ 提供**低延迟实时语音同传**——你无需紧盯屏幕，也能像听母语内容一样自然收听。

> **典型使用场景：**
> - 🎬 **电影与剧集**：观看外语影视（英/日/韩/西/阿/波斯语等），实时收听母语配音。
> - 🎙️ **播客与访谈**：收听国际播客和访谈节目，边听边译。
> - 🎓 **在线课程与讲座**：跟进海外公开课与技术演讲，不错过专业术语。
> - 🎮 **直播**：实时听懂 Twitch / YouTube 外语主播内容。

---

## 📸 界面预览

<div align="center">
  <table>
    <tr>
      <td align="center" width="33%">
        <img src="docs/1.jpg" width="100%" alt="主界面 - 液态玻璃仪表盘" /><br/>
        <b>🏠 液态玻璃仪表盘</b><br/>
        <sub>深邃暗黑质感，内置双轨混音器与语言选择器</sub>
      </td>
      <td align="center" width="33%">
        <img src="docs/2.jpg" width="100%" alt="实时配音状态与波形" /><br/>
        <b>🔴 实时配音与动态波形</b><br/>
        <sub>音频波形可视化与实时双语字幕预览</sub>
      </td>
      <td align="center" width="33%">
        <img src="docs/3.jpg" width="100%" alt="方言与口音选择" /><br/>
        <b>🌍 方言与口音支持</b><br/>
        <sub>支持多地区口音与地道表达</sub>
      </td>
    </tr>
    <tr>
      <td align="center" width="33%">
        <img src="docs/4.jpg" width="100%" alt="YouTube 上的悬浮配音与字幕" /><br/>
        <b>🎬 悬浮控制与双语字幕</b><br/>
        <sub>可拖动胶囊控制器与半透明双语影院字幕</sub>
      </td>
      <td align="center" width="33%">
        <img src="docs/5.jpg" width="100%" alt="AI 音色与设置界面" /><br/>
        <b>🎙️ 音色与模式设置</b><br/>
        <sub>支持自动音色克隆、预设音色及三种工作模式</sub>
      </td>
      <td align="center" width="33%">
        <img src="docs/6.jpg" width="100%" alt="交互式使用引导" /><br/>
        <b>💡 交互式快速引导</b><br/>
        <sub>分步配置说明与三星 One UI 安装提示</sub>
      </td>
    </tr>
  </table>
</div>

<br/>

### 🎥 实机演示视频

<div align="center">
  <video src="https://github.com/user-attachments/assets/5c649309-53c8-4f4d-b75f-5ea110d5abfe" controls="controls" width="360" poster="docs/4.jpg">
    <p>可点击上方视频观看演示，或下载 APK 在手机上直接体验实时 AI 同传。</p>
  </video>
  <br/>
  <p><sub>💡 <i>ALAD 实时将英文 YouTube 科技演讲同传配音为波斯语的演示效果。</i></sub></p>
</div>

---

## ✨ 核心特性

### 🎙️ 1. 超低延迟实时 AI 配音
- **双向流式 WebSocket**：直连 Gemini Live `BidiGenerateContent`（支持自定义 WSS 代理），内置会话续连、`goAway` 平滑轮换与打断缓冲清理。
- **双捕获后端（Shizuku + MediaProjection）**：优先使用 Shizuku `AudioPolicy`（`ROUTE_FLAG_LOOP_BACK`）实现免反复弹窗的 48kHz 立体声采集与 `USAGE_MEDIA` 软件混音，并自动回退至 `MediaProjection` + `AudioPlaybackCapture`。
- **独立双轨混音器**：AI 配音与原声音量独立调节、独立静音，支持 UID 回声消除；即使将原声拉到 0%，Gemini 仍接收 100% 无损原声。
- **持久后台运行**：前台服务 + 系统快捷设置磁贴（Quick Settings Tile），支持跨应用、分屏与熄屏收听。

### 🎛️ 2. 解耦悬浮控制器与影院级双语字幕
- **生命周期解耦**：关闭悬浮控制胶囊时，双语字幕仍可独立显示。
- **3 键自动贴边胶囊**：精简的开始/停止、AI 静音、字幕开关按钮，闲置 3.5 秒自动贴边收起。
- **防抖动双槽位字幕**：底部锚定、无边框描边、支持直接垂直拖动、竖屏/横屏位置独立记忆，并可实时调整字号、透明度与宽度。
- **前台与画中画感知**：回到 ALAD+ 主界面或进入 PiP 时自动隐藏悬浮层并暂停动画以节省电量。

### 🗣️ 3. 音色、多语言与设计
- **自动音色克隆（`AUTO`）+ 5 种预设音色**：默认 `AUTO` 开启 Gemini 原生即时音色复刻，也可手动选择 **Puck**、**Charon**、**Aoede**、**Fenrir**、**Kore**。
- **8 种应用内界面语言**：支持 **English、简体中文、繁體中文、日本語、한국어、Español、فارسی、العربية** 即时切换，提供浅色/深色/跟随系统主题。
- **液态玻璃设计语言与触觉反馈**：深色毛玻璃卡片、实时发光波形与细腻的震动反馈。

### 🔄 4. 完整版本记录
详细的版本变更请查看英文版 [CHANGELOG.md](CHANGELOG.md) 或 [GitHub Releases](https://github.com/hiais/ALAD-Mobile/releases)。

---

## 🗺️ 支持 78 种语言

<details>
<summary><b>点击展开完整 78 种支持语言列表</b></summary>

<br/>

| | | | |
|---|---|---|---|
| 南非荷兰语 (Afrikaans) | 阿姆哈拉语 (Amharic) | 阿拉伯语 (Arabic) | 亚美尼亚语 (Armenian) |
| 阿塞拜疆语 (Azerbaijani) | 孟加拉语 (Bengali) | 保加利亚语 (Bulgarian) | 缅甸语 (Burmese) |
| 简体中文 | 繁体中文 | 克罗地亚语 (Croatian) | 捷克语 (Czech) |
| 丹麦语 (Danish) | 荷兰语 (Dutch) | 英语 (English) | 爱沙尼亚语 (Estonian) |
| 菲律宾语 (Filipino) | 芬兰语 (Finnish) | 法语 (French) | 格鲁吉亚语 (Georgian) |
| 德语 (German) | 希腊语 (Greek) | 古吉拉特语 (Gujarati) | 豪萨语 (Hausa) |
| 希伯来语 (Hebrew) | 印地语 (Hindi) | 匈牙利语 (Hungarian) | 冰岛语 (Icelandic) |
| 印度尼西亚语 (Indonesian) | 意大利语 (Italian) | 日语 (Japanese) | 卡纳达语 (Kannada) |
| 哈萨克语 (Kazakh) | 高棉语 (Khmer) | 卢旺达语 (Kinyarwanda) | 韩语 (Korean) |
| 老挝语 (Lao) | 拉脱维亚语 (Latvian) | 立陶宛语 (Lithuanian) | 马其顿语 (Macedonian) |
| 马来语 (Malay) | 马拉雅拉姆语 (Malayalam) | 马拉地语 (Marathi) | 蒙古语 (Mongolian) |
| 尼泊尔语 (Nepali) | 挪威语 (Norwegian) | 波斯语 (Persian) | 波兰语 (Polish) |
| 葡萄牙语（巴西） | 葡萄牙语（葡萄牙） | 旁遮普语 (Punjabi) | 罗马尼亚语 (Romanian) |
| 俄语 (Russian) | 塞尔维亚语 (Serbian) | 信德语 (Sindhi) | 僧伽罗语 (Sinhala) |
| 斯洛伐克语 (Slovak) | 斯洛文尼亚语 (Slovenian) | 西班牙语 (Spanish) | 斯瓦希里语 (Swahili) |
| 瑞典语 (Swedish) | 泰米尔语 (Tamil) | 泰卢固语 (Telugu) | 泰语 (Thai) |
| 土耳其语 (Turkish) | 乌克兰语 (Ukrainian) | 乌尔都语 (Urdu) | 乌兹别克语 (Uzbek) |
| 越南语 (Vietnamese) | 祖鲁语 (Zulu) | | |

</details>

---

## 🚀 快速开始

### 环境要求
1. **Android 设备**：Android 10.0（API 29）及以上（内部音频捕获必需）。
2. **Gemini API Key**：在 [Google AI Studio](https://aistudio.google.com/) 申请（支持在设置中配置自定义 WSS 代理）。
3. **Shizuku（可选，强烈推荐）**：安装并启动 [Shizuku](https://shizuku.rikka.app/)，解锁免弹窗 48kHz 立体声采集与真正的双轨 `USAGE_MEDIA` 混音。未启用 Shizuku 时会自动回退到 `MediaProjection`。

### 安装步骤
1. 前往 [Releases 页面](https://github.com/hiais/ALAD-Mobile/releases/latest)。
2. 下载最新的 **`ALAD-Plus-v*.apk`**。
3. 安装 APK（包名 `com.alad.plus` 可与旧版 `com.alad.app` 共存）。
4. 打开 ALAD+，点击 ⚙️ **设置**，填入 **Gemini API Key**（可选自定义 WSS 代理），点击 **应用并测试** 验证连通性与延迟。
5. 返回主界面选择源语言/目标语言，点击 **开始配音**（或通过系统快捷磁贴）即可使用。

> **Obtainium 自动更新**：支持使用 [Obtainium](https://github.com/ImranR98/Obtainium) 直接订阅 `https://github.com/hiais/ALAD-Mobile`，自动获取并安装最新的 `ALAD-Plus-v*.apk` 更新。

> **隐私说明**：Gemini API Key 仅保存在你的设备本地 DataStore 中，不会上传至任何第三方服务器。

### 从源码构建
```bash
git clone https://github.com/hiais/ALAD-Mobile.git
cd ALAD-Mobile

# 运行单元测试并构建 Debug / Release APK
./gradlew testDebugUnitTest lintDebug assembleDebug
./gradlew assembleRelease
```

---

## 🔧 常见问题排查

| 问题 | 可能原因 | 解决方法 |
|---|---|---|
| **启动后没有声音** | 后台应用未播放音频，或 API 配额用尽 | 确认目标应用正在播放声音，并在 AI Studio 检查 Key 与配额。 |
| **WebSocket 连接失败** | API Key 无效、地区限制或网络超时 | 检查 Key 或在设置中配置自定义 WSS 代理，用 **应用并测试** 查看延迟。 |
| **Shizuku 捕获初始化失败** | 机型 ROM 限制 48kHz `LOOP_BACK` 或未授权 | 确认 Shizuku 正在运行并已授权，或在设置中切换为 **`MediaProjection`**。 |
| **切后台后配音中断** | 系统省电策略杀死了前台服务 | 在 *应用信息 > 电池* 中设为 **无限制**。 |
| **某个应用无法捕获声音** | 该应用禁用了 `allowAudioPlaybackCapture` | 启用 Shizuku（`AUTO` 模式）；部分 DRM 硬件保护音频受系统限制无法捕获。 |
| **三星 One UI 6+ 提示无法安装** | 自动拦截器 / Play Protect 拦截 | 在 *设置 > 安全与隐私* 中临时关闭 *自动拦截器*，或通过 *我的文件* 安装。 |

---

## 📜 开源协议

本项目基于 **MIT License** 开源，详情请见 [`LICENSE`](LICENSE)。

## 🙏 致谢

- **[Navid Seyedain](https://github.com/navidseyedain/ALAD-Mobile)**：ALAD-Mobile 原作者。
- **[Shizuku](https://shizuku.rikka.app/)**：提供免 Root 的 shell 级音频捕获能力。
- **Google DeepMind** & **Google AI Studio**：提供 Gemini Live API。

<div align="center">
  <sub>ALAD+ 维护于 <a href="https://github.com/hiais/ALAD-Mobile">hiais/ALAD-Mobile</a>（基于 <a href="https://github.com/navidseyedain/ALAD-Mobile">navidseyedain/ALAD-Mobile</a>）。如果对你有帮助，欢迎点一颗 ⭐！</sub>
</div>
