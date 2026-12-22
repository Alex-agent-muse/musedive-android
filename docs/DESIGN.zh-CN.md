[English](DESIGN.md)

# MuseDive for Android：设计

2026-12-16 的设计笔记。当前配对选项与控件见[设置指南](../README.md)。

MuseDive for Android 让机主与 Muse（Meta 的 AI）对话，并让 Muse 操作手机。手机以 **Muse gadget** 的身份向机主的 Muse VM 注册（Muse Gadget SDK 协议，Noise XX over WebSocket），暴露与 MuseDive for iPhone 相同的
`phone.*` 工具，并**直接通过 AccessibilityService 执行**（无需 ESP32
HID 板，无需 OCR）。参考实现：MuseDive for iPhone
（[github.com/notef-neighbor/musedive-iphone](https://github.com/notef-neighbor/musedive-iphone)）。

目录：1 目标 · 2 架构 · 3 模块 · 4 协议移植 · 5 Gadget 链接 · 6 命令 · 7 无障碍
服务 · 8 对话 · 9 提示 · 10 配对 · 11 首次引导 · 12 服务与重连 · 13 SDK 级别 ·
14 依赖 · 15 测试 · 16 风险 · 17 里程碑

## 1. 目标与非目标

目标
- Muse 将本手机视为 **「MuseDive Android」**，并能调用与 iPhone 上相同名称、相同参数的工具，因此为 MuseDive for iPhone 编写的指令仍可继续工作。
- 读取屏幕与在屏幕上操作都是精确的（无障碍树给出文本与边界；手势与节点动作无需指针校准），因此日语、emoji 与多行文本可一步输入。
- 机主从任何地方发起语音轮次而不离开当前屏幕，听取 Muse 的回复，并在 Muse 完成时收到简短通知：「Done ✓」/「できたよ ✓」，或 Muse 自己的最后一句话（从不使用「完了」）。
- 除机主自己的 Muse VM 外，任何内容都不离开手机，且仅在 Muse 要求时才发送。

非目标（v1）
- 无 ESP32 板、键盘扩展、AssistiveTouch 校准或屏幕共享启动：这些在 iOS 上存在，只是因为 iOS 不提供直接控制。
- 无设备端 OCR。没有无障碍树的应用（游戏、纯 canvas 视图）只能通过截图与坐标到达（见风险）。
- 不操作锁屏界面：手机必须解锁，Muse 才能行动。

## 2. 架构

```
 Owner ──voice──▶ Talk trigger (a11y button / QS tile / notification / Assist)
                     │
                     ▼
            ┌────────────────── app (Android) ───────────────────┐
            │ MuseLinkService (foreground service)                │
            │   OkHttp WebSocket ◀──Noise frames──▶ core.link     │
            │   TalkController: AudioRecord → voice note, TTS     │
            │   WorkNotifier: working / finished notifications    │
            │ PilotAccessibilityService                           │
            │   ScreenTreeReader, GestureDriver, TextEntry,       │
            │   GlobalKeys, AppLauncher, Screenshotter            │
            │ UI: onboarding, home, pairing (Compose)             │
            └───────────────┬────────────────────────────────────┘
                            │ interfaces (PhoneActions, Clock, LinkSocket, MuseHttp)
            ┌───────────────▼────────────── core (pure Kotlin/JVM) ──┐
            │ muse/: protobuf, Noise XX, transport, control framing,  │
            │        pairing v5, BLE framing, VM selection, voice     │
            │ link/: session state machine, tools, guide, backoff     │
            │ command/: gate, payload shapes, settle, key map, swipe  │
            │ plan/: ADVPILOT 1 parser + executor                     │
            │ cue/: WorkCue, FinishNotice                             │
            └─────────────────────────────────────────────────────────┘
                            │ wss://<noise host>/v1/noise  (hosts from the protocol's own allow-list)
                            ▼
                      Owner's Muse VM
```

所有无需 Android 即可做出的决策都位于 `core`，并在 JVM 上做单元测试。app 模块只负责将 Android API 适配到 core 的接口。

## 3. 模块布局

| 模块 | 插件 | 依赖 | 内容 |
|---|---|---|---|
| `:core` | `org.jetbrains.kotlin.jvm` + serialization | coroutines、kotlinx-serialization-json、Bouncy Castle | Muse 协议、链接会话、命令逻辑、计划语言、提示。无 `android.*` 导入（有测试强制这一点，如 iOS 上的 `Scripts/check-project.py`）。 |
| `:app` | `com.android.application`（AGP 内置 Kotlin）+ Compose 编译器 | `:core`、OkHttp、Compose | 服务、无障碍、音频、蓝牙、通知、UI。 |

包计划（文件保持在约 300 行； iOS 的 1,066 行 `MuseNoise.swift` 拆成数个文件）。逐文件的清单（保持最新）见 [core/README.md](../core/README.md) 与 [app/README.md](../app/README.md)。

`core` — `gg.neighbor.musedive.core`
- `muse/` `MuseProto.kt`（varint 与字段辅助函数）、`MuseEnvelopes.kt`（Header、ApplicationRequest/Response、
  BodyChunk、Reset、ServiceFrame、ServiceRequest/Response）、`MuseNoiseFrame.kt`（分块拆分与重组）、
  `MuseCipherState.kt`（CipherState、SymmetricState）、`MuseNoiseHandshake.kt`（XX 发起端与测试响应端）、
  `MuseNoiseException.kt`、`MuseTransport.kt`、`MuseControl.kt`（u32-LE JSON 帧封装）、`MuseCrypto.kt`（X25519、
  P-256 ECDH、AES-GCM、HMAC/HKDF 位于一个 object 之后）、`MuseHosts.kt`（常量、允许名单、`apiRoot`、
  `noiseHost`）、`MuseJson.kt`、`MusePairingRecord.kt`（还含 `MuseVm` 与 `MuseVmSelector`）、`MuseBleFraming.kt`、
  `MusePairingSession.kt`、`MuseVoice.kt`（note body、ack、row、turn 与 `VoiceEndDetector`）。
- `link/` `GadgetSession.kt`（握手 → 控制流 → `link.register` → invoke 循环）、`GadgetConnection.kt`
  （退避、401 刷新、结果）、`GadgetTools.kt`（`commands_v2` 定义）、`DeviceGuide.kt`、`MuseApi.kt`
  （REST 请求与回复）、`LinkResult.kt`（结果形态与 256 KiB 预算）、`SideStreams.kt`、
  `VoiceTurn.kt`、`UploadForm.kt`（`/fs/upload` 的 multipart body）、`LinkInterfaces.kt`（`LinkSocket`、`MuseHttp`）。
- `pairing/` `PairingResponder.kt`（`Scripts/muse-pair.swift` 的 BLE 消息状态机，不含
  CoreBluetooth）、`PairingFile.kt`（解析并校验导入的文件）、`PairingCheck.kt`（保存配对前先与 Muse 核对）。
- `command/`（按已建成版本）`PhoneActions.kt`（app 实现的内容）、`PhoneDispatcher.kt`（工具名 → 命令、
  守卫、闸门）、`CommandGate.kt`（队列与计划限制）、`ScreenText.kt`（折叠）、`ScreenItems.kt`（`texts`
  条目、排序、上限、`TreeSignature`）、`Settle.kt`、`KeyMap.kt`、`Geometry.kt`（`SwipeGeometry`、
  `AppMatcher`）、`TextInsert.kt`、`TextTyper.kt`、`ActionResults.kt`（共享的动作结果）、
  `ActionCommands.kt`（tap、key、swipe、back、home、open）、`TypeCommand.kt`、`ScreenCommands.kt`（screen、capture、
  health）、`Params.kt`、`CommandTrace.kt`。
- `plan/` `PilotPlan.kt`、`PlanText.kt`、`PlanExecutor.kt`、`RunReport.kt`。
- `cue/` `WorkCue.kt`（含 `TalkPhase` 与 `TalkPress`）、`FinishNotice.kt`。

`app` — `gg.neighbor.musedive`
- `a11y/` `PilotAccessibilityService.kt`、`ScreenTreeReader.kt`、`GestureDriver.kt`、`TextEntry.kt`、
  `GlobalKeys.kt`、`AppLauncher.kt`、`Screenshotter.kt`、`AccessibilityPhone.kt`（实现 core 的
  `PhoneActions`）。
- `link/` `MuseLinkService.kt`（前台服务）、`OkHttpLink.kt`（基于 OkHttp 的 socket 与 HTTP）、
  `PairingStore.kt`（Keystore 加密的记录）。
- `talk/` `TalkController.kt`、`TalkTrigger.kt`、`VoiceRecorder.kt`、`ReplySpeaker.kt`、`TalkTileService.kt`、
  `TalkActivity.kt`（半透明跳板，未导出；manifest 中导出的 `AssistEntry` 别名是
  `ACTION_ASSIST` 入口）。
- `pairing/` `PairingImport.kt`（Storage Access Framework）、`BlePairingPeripheral.kt`。
- `cue/` `Notifications.kt`（渠道）、`WorkNotifier.kt`、`Tones.kt`。
- `ui/` `MainActivity.kt`、`Onboarding.kt`、`HomeScreen.kt`、`DetailsScreen.kt`、`PairingScreen.kt`、
  `SetupState.kt`、`Widgets.kt`（Compose）。
- `AppPrefs.kt`（暂停、屏蔽应用、披露、「should run」）、`MuseDiveApp.kt`（共享状态）。

## 4. Muse 协议移植

事实来源：iOS Swift 移植版，它本身是 Meta 的 Apache-2.0 Muse Gadget SDK 的翻译
（`linux/src/musegadget/`，提交 `6a1630e`）。逐类将 Swift → Kotlin 移植，保持名称与常量。

| iOS (Swift) | Kotlin (`core`) | 备注 |
|---|---|---|
| `MuseBLEConstants`、`MuseServerHosts` | `muse/MuseHosts.kt` | Service/RX/TX UUID；默认 API 基础地址与 Noise 主机；允许名单 `https://api.muse.ai`、`https://hatch-api.meta.ai`、`hatch.metaaivm.com`。这些是协议自身的服务器列表，不是配置。 |
| `MusePairingRecord` | `muse/MusePairingRecord.kt` | `@Serializable`，snake_case 键与 iOS 文件完全一致：`node_id`、`access_token`、`refresh_token`（必填），`username`、`api_url`、`api_url_v2`、`noise_host`、`preferred_vm_id`、`sdk_token`（可选，默认值相同）。 |
| `MuseVM`、`MuseVMSelector` | `muse/MusePairingRecord.kt` | `sessionId`、`select`、`sanitizePreferredVM`。 |
| `MuseBLEFraming`、`MuseBLEChunkAssembler` | `muse/MuseBleFraming.kt` | `0xFE` 魔数、3 字节头、160 字节包、255 个分块、8 KiB 消息。 |
| `MuseBase64URL`、`MusePairingSession`、`MusePairingError` | `muse/MusePairingSession.kt` | v5 社区配对（`confirm_app`）、transcript、HKDF 密钥、record nonce/AAD、`encryptStatus` 在 `pairing_confirmed` 时添加 `sdk_token`。 |
| `MuseProto` | `muse/MuseProto.kt` | 基于 `ByteArray`，使用显式的读取游标类，代替 `inout Int`。 |
| `MuseServiceType`、`MuseResetCode`、`MuseHeader`、`MuseApplicationRequest/Response`、`MuseBodyChunk`、`MuseReset`、`MuseServiceFrame`、`MuseServiceRequest/Response` | `muse/MuseEnvelopes.kt` | 字段号与 wire 类型不变；帧载荷使用 sealed class。 |
| `MuseNoiseFrame`、`MuseNoiseFrameDecoder` | `muse/MuseNoiseFrame.kt` | 65,489 字节分块、256 个分块、16 MiB 组装、16 个待处理、60 s 过期；解码器在任何错误时中毒。时钟为测试而注入。 |
| `MuseCipherState`、`MuseNoiseCrypto`、`MuseSymmetricState`、`MuseNoiseXXInitiator`、`MuseNoiseXXResponder` | `muse/MuseCipherState.kt`、`muse/MuseNoiseHandshake.kt`、`muse/MuseCrypto.kt` | `Noise_XX_25519_AESGCM_SHA256`；拒绝低阶点；nonce 上限 2^53−1。密钥生成通过可注入的 `KeySource`，以便运行固定密钥的测试向量。响应端仅保留用于测试。 |
| `MuseNoiseTransport` | `muse/MuseTransport.kt` | 流 id 从 1 开始；失败时中毒；拒绝来自服务器的请求帧。 |
| `MuseControlFraming`、`MuseControlDecoder` | `muse/MuseControl.kt` | 出站 256 KiB、入站 4 MiB。JSON 通过 `kotlinx.serialization.json.JsonObject`；出站键如 `JSONSerialization.sortedKeys` 一样排序。 |
| `MuseVoiceNote`、`MuseChatAck`、`MuseChatRow`、`MuseChatTurn`、`VoiceEndDetector` | `muse/MuseVoice.kt` | base64 中的 16 kHz 单声道 WAV，`device: mcu-wearable`，`output_modality: text`。 |
| `ActiveNoiseSession`、`MuseBridge`（非 UI 部分） | `link/GadgetSession.kt`、`link/GadgetConnection.kt`、`link/GadgetTools.kt`、`link/DeviceGuide.kt` | Swift 会话绑定于 `URLSessionWebSocketTask`；Kotlin 会话运行在 `LinkSocket` 接口上，因此整个会话可用测试响应端测试。 |
| `muse-pair.swift` 的 `handleMessage`/`handleProvision` | `pairing/PairingResponder.kt` | 纯状态机：返回要发送的帧与要核对的记录。 |

加密映射：CryptoKit → JCA，用于 SHA-256、HMAC-SHA256、AES-256-GCM 与 P-256 ECDH（`EC`/`ECDH`，未压缩的
65 字节点手动解码）；X25519 使用 Bouncy Castle 的 `org.bouncycastle.math.ec.rfc7748.X25519`，因为
较旧 Android 版本缺少 JCA X25519，且单一代码路径可保持 JVM 测试与设备一致。HKDF 是 HMAC 之上的四行代码，如 Swift 代码中一样。

要复用的测试向量（连同其署名头一起复制，如 `Tests/MuseProtocolTests.swift` 所做）：
- `link_pairing_v5.json` `community_app_v5`：设备私钥 `…0002`、`mobile_pub`、nonces，预期的
  `device_pub`、`transcript_hash`、`session_id`、`mobile_tx_key`、`mobile_rx_key`、`client_finished`
  密文/标签，以及 `pairing_confirmed` 往返（其 `sdk_token` 是 SDK 的假值 `mgst_testtoken`）。
- `vm-select-v1.json`：URL 标签匹配、名称不是 id、回退到默认。
- MTU 23 下的 BLE 分块往返；对响应端的 Noise XX 握手；gadget 服务上的传输请求；80 KB body 拆成两个 Noise 分块；携带 `link.invoke` 的响应。
- `Tests/MuseVoiceTests.swift`：WAV 头、请求 body、ack 与 row 解析、轮次规则、结束检测。
- 新增、iOS 上没有的：RFC 7748 X25519 向量，以及 `Noise_XX_25519_AESGCM_SHA256` 的公开 Noise 测试向量
  （通过 `KeySource` 的固定密钥），以便握手不只用我们自己的响应端来核对。

许可：每个移植文件都以与其 Swift 源文件相同的头开头，经适配：
`Portions translated from the Muse Gadget SDK (<paths>, commit 6a1630e), Copyright (c) Meta Platforms, Inc. and
affiliates. Licensed under the Apache License, Version 2.0. Modified for MuseDive for Android. See NOTICE and
THIRD_PARTY_NOTICES.md.` 我们自己的文件带有 `Copyright 2026 notef` 与 `SPDX-License-Identifier: Apache-2.0`。
`NOTICE` 指明该 SDK；`THIRD_PARTY_NOTICES.md`（随第一个移植文件添加）列出每个 Kotlin 文件及其
Swift/SDK 来源。Android 上不需要 ESP32 iPhone Agent（MIT）的任何内容。

## 5. Gadget 链接

与 `MuseBridge.connectionLoop` 和 `ActiveNoiseSession.run` 相同的顺序：

1. `GET <apiRoot>/fetch_vms`，带 `Authorization: Bearer <access_token>`、`X-API-Version: 1.0.0`。遇到 401 时，
   `POST <apiRoot>/device_token/refresh`，带 `Bearer hatch_refresh:<refresh>` 与 `{device_id, sdk_token?}`；立即保存
   轮换后的令牌（Keystore 存储）；若刷新失败，显示「pair again」。
2. 选择 VM（`MuseVmSelector.select`，优先 preferred id）。
3. `wss://<noiseHost>/v1/noise?vm_id=<sessionId>`，带 `Authorization: Bearer <vm_auth_token>`；4 MiB 消息；
   OkHttp 的 `pingInterval(20 s)` 取代 Swift 的 ping 任务。
4. Noise XX（发起端），然后在 `gadget` 服务上以开放流 `POST /api/gadget/control`。
5. `link.register`，带 `node_id`、`display_name: "MuseDive Android"`、`platform: "linux"`（iPhone
   移植版使用的值，Muse 接受；见风险）、`version`、`device_family: "gadget"`、`model_id: "musedive-android"`、
   `metadata.model_name: "MuseDive Android"`、`is_wakeup_supported: false`、`commands_v2`（第 6 节）。
6. 循环：`link.invoke` → 分发器 → `link.result`（`ok`、`payload` 或 `error`）。`device.guide` 在
   会话中应答。超过 256 KiB 的结果会丢弃 `data_base64` 并设置 `image_omitted: "exceeded_256kb_budget"`。
   Invoke 按到达顺序预留，然后才读取下一帧（iOS 使用 `Task.immediate`；Kotlin 使用
   `CoroutineStart.UNDISPATCHED` 进入命令闸门）。
7. `link.unpaired`/`node.unpaired` → 忘记配对；403 → 退避；其他关闭 → 退避 2 s 并翻倍至
   20 s，成功时或新网络出现时（`ConnectivityManager.NetworkCallback`）重置为 2 s。

同一会话上的侧流：`POST /fs/upload`（multipart，等待 8 s）用于屏幕 JPEG，以及语音轮次的
`/chat/subscribe` + `/chat/stream`（第 8 节）。`User-Agent: musedive-android/<versionName>`。

## 6. 命令

工具名、参数名、默认值与 `timeout_ms` 均复制自 `MuseBridge.registeredCommands()`。
在 iOS 文本提及 iOS 机制之处（HID、keyboard_ext、Spotlight），描述为 Android 重写。

### 6.1 共享约定

- **坐标为 dp**（密度无关像素），(0, 0) 位于包括系统栏在内的完整显示屏左上角，这是 iOS 逻辑点的 Android 对应物；典型手机约为 411 × 914。用显示密度转换为像素以执行手势。
- **`texts` 条目**保持 iOS 形态 `{text, x, y, w, h}`（x、y = 点按中心；w、h = 尺寸；整数），
  自上而下排序（行在高度的 1.5 % 内）再从左到右。可选的 Android 专属键仅在为 true 时出现：`editable`、`focused`、`checked`、`selected`、`hint`（该条目是字段的提示文本）、
  `password`（第 7.3 节）。现有的 Muse 指令会忽略未知键。
- **动作结果**（`phone.tap`、`phone.key`、`phone.swipe`、`phone.back`、`phone.open`、`phone.home`、
  `phone.type`、`phone.run`）如 iOS 的 `actionResult` 一样结束：等到屏幕稳定，然后返回 `texts`、
  `settled` 以及（已知时）`screen_changed`。稳定判定：250 ms 内无 window-content/state/scroll 无障碍事件，
  最长 2.5 s，且完全没有事件的屏幕在 600 ms 后视为已稳定（iOS
  `ActionSettle` 的值，待在真机上重新测量）。`screen_changed` 比较操作前后可见文本与边界的
  签名（`TreeSignature`）。
- **错误**在存在对应情形时保持 iOS 字符串（`label not found on screen: X`、`phone.tap requires x and
  y, or label`、`unknown direction: …`、`could not open X: appNotFound`、来自 `RunReport` 的计划失败文本）。
- **排队**：`CommandGate` 一次运行一个手机动作；调用最多等待
  `PhoneCommand.queueLimit(timeout, command)`（含一张 Android 最长运行时间表），若 Muse 在等待期间断开则被丢弃
  （`another phone action is still running (queue timeout)`）。
- **未就绪**：无障碍服务关闭时，每个 `phone.*` 与 `camera.capture` 调用都以
  `Android not ready: turn on MuseDive in Settings > Accessibility` 失败，`device.health` 说明原因。

### 6.2 工具表

| 工具（超时） | 参数（与 iOS 相同） | Android 实现 | 结果载荷 |
|---|---|---|---|
| `phone.screen` (30 s) | `include_image` (true)、`upload` (true) | `ScreenTreeReader` 遍历所有可交互窗口；JPEG 来自 `takeScreenshot`（API 30+），最长边 768 px，质量 0.62；上传至 `gadget-data/android-screen.jpg` | `width`、`height` (dp)、`texts`；带图像时：`format: "jpeg-base64"`、`data_base64`；上传时 `vm_image_path`；无法生成图像时 `image_unavailable: <reason>`（API < 30、安全窗口、速率限制）——文本仍返回，`ok: true` |
| `camera.capture` (30 s) | `quality` 0.3–0.85 (0.65) | `takeScreenshot`，不读树 | `format`、`data_base64`；API < 30 或安全窗口时失败 |
| `phone.tap` (45 s) | `x`、`y` 或 `label` + `index`；`double`；`long_press_ms` 100–2000；`wait_s` 0.1–5 | 标签：在 `texts` 上做折叠匹配（先精确、再包含，iOS 规则）；在节点或其最近的可点击祖先（当该祖先包含该点时）上执行 `ACTION_CLICK` / `ACTION_LONG_CLICK`，否则执行 `dispatchGesture` 点按（50 ms 笔画；double = 两笔相隔 100 ms；长按 = 一笔 `long_press_ms`）。坐标：手势，钳制在屏幕内 2 dp | `tapped_x`、`tapped_y`、`confirmed_pointer: true`（为兼容而保留：触摸已送达）、`width`、`height`、`via: "click_action" \| "gesture"`、+ 动作结果 |
| `phone.type` (60 s) | `text`（必填）；`x`、`y` 或 `label` + `index` 以先点按；`enter`；`clear`；`refocus`；`method` | 第 6.3 节 | `method`、`requested_method`、`length`、`committed`、`enter_sent`（在被要求时）、`tapped_x`/`tapped_y`（在点按时）、+ 动作结果；失败时附加 `payload.stage`（`focus`、`insert`、`verify`、`enter`） |
| `phone.key` (15 s) | `key`（名称或以 `+` 连接的组合） | `KeyMap`（第 6.4 节） | `key`、`via`、+ 动作结果 |
| `phone.swipe` (30 s) | `direction` 或 `from_x`、`from_y`、`to_x`、`to_y`；`speed` 1–40 (12) | `SwipeGeometry` 保持 iOS 几何（`down` = 手指在屏幕宽度中点从高度的 68 % 到 32 %，`left` = 80 % → 20 %，…），一笔 `dispatchGesture`；时长 = 3600 / speed ms，钳制为 90–1500（12 → 300 ms） | 动作结果 |
| `phone.back` (20 s) | — | `GLOBAL_ACTION_BACK` | 动作结果 |
| `phone.home` (30 s) | — | `GLOBAL_ACTION_HOME`；当活动窗口属于默认启动器时验证（`ACTION_MAIN`/`CATEGORY_HOME` 解析） | `outcome`（`verified`/`not_verified`）、`reason`（`ok`/`homeNotReached`）、+ 动作结果 |
| `phone.open` (45 s) | `name` | `AppMatcher` 遍历启动器 activity（为 `MAIN`/`LAUNCHER` 设 `<queries>`，不用 `QUERY_ALL_PACKAGES`）：折叠精确标签，然后包名，然后唯一的包含匹配；从无障碍服务以 `startActivity` 启动（豁免后台启动限制）；当该包的窗口变为活动时验证（8 s） | `opened`、`package`、`outcome`、`reason`、+ 动作结果；失败为 `could not open X: appNotFound` + 最多 5 个最接近的标签，或 `appNotOpened` |
| `phone.run` (120 s) | `plan`（`ADVPILOT 1` … `END`） | `PlanText.parse` 原样移植；`PlanExecutor` 以 Android 步骤移植（6.5） | `outcome`、`reason`、`failed_step`、+ 动作结果；失败文本来自 `RunReport.failureText` |
| `device.health` (15 s) | — | 本地状态 | `ready`、`platform: "android"`、`sdk_int`、`accessibility_enabled`、`screen_sharing`（= 能读屏幕，供为 iOS 训练的提示使用）、`screenshot_supported`、`ime_access`（API 33 输入法可用）、`muse_connected`、`screen_width`、`screen_height` |
| `device.guide` (15 s) | — | 由会话应答 | `format: "markdown"`、`guide`：`deviceGuide` 的 Android 版（Observe → Act → Verify、dp 坐标、输入、无锁屏） |

### 6.3 `phone.type`

1. 聚焦：有 `label` 或 `x`、`y` 时，先点按（如 `phone.tap`，`focus: true`，稳定等待不超过 2.5 s）。然后
   取输入聚焦的节点（`findFocus(FOCUS_INPUT)`）；若没有可编辑节点，以 stage `focus` 失败。
2. 按方法插入。`auto`（默认）依次尝试 `set_text` → `paste` → `ime`，直到一个验证通过：
   - `set_text`：`TextInsert` 计算 iOS 输入后会留下的新值：在当前文本中替换选区（或在光标处插入），
     将提示文本视为空（`isShowingHintText`）；`clear: true` 替换全部。`ACTION_SET_TEXT`，然后 `ACTION_SET_SELECTION` 将光标放到插入之后。
   - `paste`：将文本放入剪贴板并标记为敏感（`ClipDescription.EXTRA_IS_SENSITIVE`，API 33）并
     `ACTION_PASTE`；带 `clear` 时先全选。之前的剪贴内容无法恢复（后台应用不能
     读取剪贴板），首次引导文本会说明这一点。
   - `ime`（API 33+）：`AccessibilityService.getInputMethod().currentInputConnection.commitText`，适用于任何
     键盘、Compose 与大多数 WebView。
   - iOS 方法名映射，使旧指令仍可工作：`keyboard_ext` → `set_text`，`clipboard_hop` → `paste`，
     `hid`/`romaji` → `ime`（API 33 以下为 `set_text`）。`refocus` 被接受并忽略（Android 上无应用跳转）。
3. 验证：重新读取节点；当其文本现在等于（`set_text`）或包含（`paste`、`ime`）预期值时，`committed: true`。
   与 iOS 不同，没有模糊 OCR 匹配；不匹配即 stage `verify`。
4. Enter，仅在插入验证通过之后：字段自身的 `ACTION_IME_ENTER`（API 30+，运行其 Send/Search/Next
   动作，`via: "ime_enter_action"`，当字段提供时），否则输入法的 `KEYCODE_ENTER` 按键事件
   （API 33+，`via: "ime_key"`）；否则 `enter_sent: false` 并附提示 `tap the send button`。（按已建成版本：
   字段的动作优先，因为它在屏幕上没有键盘时也能工作。）

### 6.4 `phone.key`

| 按键名 | Android |
|---|---|
| `enter`、`return` | 如 `phone.type` 第 4 步 |
| `backspace`、`delete` | API 33：输入法 `KEYCODE_DEL`；否则用 `set_text` 去掉光标前的字符 |
| `tab`、`space` | API 33：输入法按键事件；否则聚焦下一个 / `set_text` |
| `up`、`down`、`left`、`right` | API 33：输入法 D-pad 键；否则左/右移动光标（`ACTION_NEXT/PREVIOUS_AT_MOVEMENT_GRANULARITY`），上/下不支持 |
| `cmd+a`/`ctrl+a`、`cmd+c`、`cmd+x`、`cmd+v`（及 `ctrl+`） | `ACTION_SET_SELECTION`（全部）、`ACTION_COPY`、`ACTION_CUT`、`ACTION_PASTE` |
| `esc`、`escape`、`back` | `GLOBAL_ACTION_BACK` |
| `home`、`cmd+h` | `GLOBAL_ACTION_HOME` |
| `recents`、`app_switcher` | `GLOBAL_ACTION_RECENTS` |
| `notifications`、`quick_settings` | `GLOBAL_ACTION_NOTIFICATIONS`、`GLOBAL_ACTION_QUICK_SETTINGS` |
| `power`、`lock`、`screenshot` | `GLOBAL_ACTION_POWER_DIALOG`、`GLOBAL_ACTION_LOCK_SCREEN` (28)、`GLOBAL_ACTION_TAKE_SCREENSHOT` (28) |
| 其他任何键（`cmd+space`、音量、…） | 错误 `unsupported key on Android: <key>` 并列出支持的名称 |

### 6.5 `phone.run`

计划文本、限制（16 步、4 个备选项、40 字符标签、WAIT 0.2–5 s）与 `RunReport` 原因
完全相同，因此为 iPhone 编写的计划解析方式相同。Android 上的步骤：`HOME` 与 `OPEN` 如相应工具；
`TAP` = 精确折叠标签（允许备选项），最多等待 3 s，多个匹配时为 `labelAmbiguous`，
然后如 `phone.tap` 一样点击；`SEE` = 等待标签（`notSeen`）；`BACK`；`SCROLL UP|DOWN` =
在最大的可见可滚动节点上 `ACTION_SCROLL_BACKWARD/FORWARD`，否则滑动手势；`WAIT`；`TYPE` =
`phone.type` `auto`（Android 上允许 Unicode；解析器仍拒绝控制字符）；`ENTER`。每一步都
等待屏幕稳定并在下一步之前检查其效果，如 iOS 执行器一样；在 Android 上不可能发生的原因
（`pointerNotConfirmed`、`captureLost`）从不产生。执行器运行在 core 的 `PhoneActions` 接口上，因此可用假对象测试。

## 7. 无障碍服务

### 7.1 配置（`res/xml/accessibility_service_config.xml`）

- 事件：`typeWindowStateChanged|typeWindowContentChanged|typeWindowsChanged|typeViewScrolled|typeViewFocused`，
  `notificationTimeout` 100 ms。事件为稳定等待计时。PayPay 窗口状态事件会触发 disableSelf() 并停止链接。从不读取事件文本。
- 标志：`flagRetrieveInteractiveWindows`、`flagIncludeNotImportantViews`、`flagRequestAccessibilityButton`、
  `flagInputMethodEditor`（API 33）。能力：`canRetrieveWindowContent`、`canPerformGestures`、
  `canTakeScreenshot`（API 30）。`isAccessibilityTool="false"`（MuseDive 不是针对残障的辅助工具，
  且必须在 Play 上如此声明）。
- `android:description` 与 `android:summary` 重述第 11 节的披露。

### 7.2 读取什么

仅在 Muse 命令需要时：`getWindows()` 返回的窗口（应用、通知栏等系统 UI、对话框），包括 MuseDive 自身的窗口（按已建成版本：以便 Muse 能看到并使用它们，且同一包中的调试测试目标保持可读），跳过无障碍覆盖层与键盘窗口（仅报告为
`keyboard_visible`）。每个节点：`text`，否则 `contentDescription`；空的可编辑字段取提示文本
（`hint: true`）；`getBoundsInScreen` 裁剪到其窗口与显示屏；第 6.1 节的状态标志。零尺寸、
不可见（`isVisibleToUser == false`）与重复节点（父节点在同一区域重复其子节点的文本）会被丢弃。最多 300 条、每条 200 个字符，因此结果远在 Muse 的 256 KiB
控制预算之内。仅当 `phone.screen` 要求图像或调用 `camera.capture` 时才截图。

### 7.3 隐私与安全规则

- 密码字段（`isPassword`）从不读取：条目变为 `{"text": "[password field]", "password": true,
  …bounds}`，因此 Muse 能点按该字段但永远看不到其内容；当 Muse 要求时，`phone.type` 仍可向其中输入（机主的请求）。
- 从屏幕读取的任何内容都不存储、不记录、不发送到任何地方，除了在 `link.result` 中发给机主的 Muse
  VM 以应答提出要求的命令。日志遵循 iOS 的 `CommandTrace`：命令名、结果代码、计时；从不记录屏幕
  文本、输入文本、应用名或坐标。发布构建不记录其他内容。
- 带 `FLAG_SECURE` 的窗口：系统已经阻止截图（我们返回 `image_unavailable:
  secure_window`）。安全窗口的无障碍树仍可读，且 Android 不提供标志来检测
  它，因此机主可列出 MuseDive 绝不能读取或在其中操作的应用（`Settings → Blocked apps`）；在此类
  屏幕上的命令以 `blocked by the owner's settings` 失败。首次引导期间建议的默认项：设备的密码
  管理器与机主挑选的银行应用。
- 「Pause」开关（主页与通知动作）使每个命令都以
  `paused by the owner` 失败，而不断开连接。
- Muse 操作期间，常驻通知会说明这一点并提供 **Stop**，它会清空命令闸门。
- 无分析、崩溃报告或第三方 SDK。`allowBackup="false"` 且 `dataExtractionRules` 排除所有
  应用数据，因此配对令牌永远不会进入云备份或设备转移。

## 8. 与 Muse 对话

### 8.1 触发方式（已选定）

| 触发方式 | 原因 | 方式 |
|---|---|---|
| **悬浮 Muse**（主要） | 不离开当前应用即可对话 | 点按对话，长按隐藏，拖到边缘收起。点按收起的脸恢复它。 |
| **无障碍按钮 / 快捷方式**（可选） | AssistiveTouch 圆形按钮的 Android 对应物：始终在屏幕上，在任何应用之上工作，无需额外权限 | `PilotAccessibilityService` 中的 `AccessibilityButtonController` 回调（API 26；手势导航时为悬浮按钮，否则为导航栏按钮；机主可改选音量键快捷方式） |
| **MUSE 快捷设置磁贴** | 显示或隐藏头像，而不发起语音轮次或停止链接 | `TalkTileService`；`StatusBarManager.requestAddTileService` 在首次引导中提供它（API 33） |
| **通知动作「Talk」** | 就绪期间始终存在 | 前台服务通知上的动作 |
| **Assist 应用**（可选） | 长按电源/主页，熟悉 | `TalkActivity` 导出的 `AssistEntry` 别名处理 `android.intent.action.ASSIST`（仅当 MuseDive 持有助手角色且链接未退出时才行动）；机主在 Settings → Default apps → Digital assistant 中选择 MuseDive（助手角色不能通过对话框请求）。仅有 `ACTION_ASSIST` activity 是否足够，先在模拟器上检查；若需要完整的 `VoiceInteractionService`，此触发方式移至后续里程碑。 |

按压规则遵循 iPhone 的圆形按钮（它停留在当前屏幕，一次按压）：空闲 → 开始
聆听；聆听中 → 立即发送；Muse 工作中 → 开始另一轮次（「再说一点」），而不停止 Muse 的工作；
说话中 → 停止说话并聆听。

### 8.2 后台麦克风

Android 仅当前台服务在应用可见时启动，才允许它使用麦克风。因此：
- 机主在应用中按下 **Start**；`MuseLinkService` 以 `specialUse|microphone` 类型启动。此后
  每个触发方式都直接在服务内录音：屏幕保持原样。
- 重启或进程死亡后，链接从 `PilotAccessibilityService.onServiceConnected` 重启（豁免
  后台启动限制），仅带 `specialUse`。下一次触发便经过 `TalkActivity`，一个
  半透明 activity（无障碍服务、磁贴、通知与 Assist 都可启动 activity），它
  将服务重新提升为包含 `microphone`，开始录音并立即结束，因此下方的应用再次显示。

### 8.3 一个轮次

1. 开始提示（短音，常驻通知「Listening…」），音频焦点 `GAIN_TRANSIENT_EXCLUSIVE`。
2. `AudioRecord`，`VOICE_RECOGNITION` 源，16 kHz 单声道 PCM16；丢弃前 300 ms，以免开始音
   被发送（iOS 丢弃 0.4 s）。`VoiceEndDetector` 在语音后 1.2 s 安静时结束 note，或在 20 s 时结束；
   其语音电平（700）在模拟器上重新调校，并列为可调项。
3. 第一个语音轮次在应用偏好中保存一个随机 UUID v4。所有触发方式都将其复用为
   `/chat/subscribe` 与 `/chat/stream` 两者的 `session_id`，跨重连与重启。
   遇到 404 时，第一个 note 创建 side chat，然后仅重试订阅。
   确认必须证实同一线程。只有该线程的事件才能被朗读。
   没有无范围重试。清除应用数据或重新安装会丢失该标识符。
4. 每个完成的回复用 `TextToSpeech` 朗读（文本含假名/汉字时用日语语音，否则
   设备语言环境；markdown 以 `FinishNotice.message` 规则去除），带 `GAIN_TRANSIENT_MAY_DUCK`。
5. 轮次在最后一个回复后 4 s 结束，或 60 s 无回复时结束（`replyTimeout`、`settleAfterReply`）。Muse 在轮次期间的
   `phone.*` 调用正常运行；录音从不与它们重叠。

## 9. 工作中与完成提示

移植 `WorkCue`（任务之间 6 s 安静、2.5 s 回复宽限、30 s 最长等待）与 `FinishNotice`（140 字符
单行消息）：
- 一项任务的第一个 `phone.*` → 常驻静默通知「Muse is working…」/「Muse が操作中…」，带 Stop。
- 任务完成 → 常驻通知被声音渠道上的结果通知替换：标题「Muse」带
  Muse 在其最后一项任务之后说过话时的最后回复，否则「Done ✓」/「できたよ ✓」或「Stopped ✕」/
  「とまったよ ✕」，正文「Muse finished on your phone」/「Muse の操作がおわりました」。从不使用「完了」。
- MuseDive 在前台 → 应用内横幅与声音，代替通知。聆听期间 → 无提示。
- 渠道：`talk`（低、静默、常驻）、`result`（默认重要性、短声音）、`link`（最小，前台服务通知）。字符串位于 `values/` 与 `values-ja/`。

## 10. 配对

配对产生一个 `MusePairingRecord`。它以 JSON 形式用 Android
Keystore 中的 AES-256-GCM 密钥加密存储（`PairingStore`），从不存于明文文件、日志或备份。每部手机一个记录：**iPhone 的配对文件
不得复用**（相同的 `node_id` 与轮换的刷新令牌会把另一部手机踢下线）；首次引导与
导入界面会说明这一点。

### 10.1 文件导入（先实现）

- 来源：Mac 上的 `Scripts/muse-pair.sh`（Mac 广播，机主的 Muse 应用配对，脚本写入
  `muse-pairing.json`），与 iPhone 相同的格式与流程，为 Android 使用单独的输出文件运行。
- `ACTION_OPEN_DOCUMENT`（`application/json`、`*/*`），读取一次，`PairingFile.parse`：必填键非空，
  主机在允许名单内（否则拒绝，不静默替换），`preferred_vm_id` 已净化，大小 ≤ 16 KiB。
- 保存前用 `GET /fetch_vms` 核对（401 时刷新）；仅显示 VM 名称。
- 然后提议删除源文档（当提供方支持时用 `DocumentsContract.deleteDocument`），并
  提醒机主删除其他地方的副本。

### 10.2 BLE 外设配对（当 Muse 应用在另一台设备上运行时）

设计移植自 `Scripts/muse-pair.swift`；所有消息处理位于 `core/pairing/PairingResponder`，并用 v5 向量测试。
- 机主粘贴其 SDK 令牌（`mgst_…`，在应用中输入，与记录一同存储，之后不再显示）。
- 每次配对的身份：`node_id = gadget-<6 hex>`，`mac = 02:ad:70:xx:xx:xx`（本地管理、随机），
  `device_id = hatch-link:<mac>`，固件 `version` = 应用版本。
- `BluetoothGattServer`：服务 `7fdd3d1c-…240c`，RX `4d593029-…9b01`（write、write without response、prepared
  writes 按偏移追加），TX `d75dc4ca-…5b6c`（read、notify、CCCD）。通知在
  `onNotificationSent` 上一次发送一个，由 `MuseBleFraming` 按协商的 MTU 分块（`onMtuChanged`，上限 185）。
- `BluetoothLeAdvertiser`：可连接，广播中含 128 位服务 UUID，扫描响应中含设备名。Android 不能像 macOS 的 `MG-mac` 那样广播自定义本地名，除非重命名整部手机
  （见风险）。
- 消息：`pairing_client_hello` → `pairing_ready`；`pairing_encrypted` → 解密 → `pairing_client_finished` →
  `pairing_confirmed`（带 `sdk_token`）；`get_device_info`；加密的 `wifi_scan` → 一个假网络；
  `provision_v2` → 校验令牌与主机 → 核对 `/fetch_vms` → 保存 → `auth_ok`。明文敏感动作
  恰如 Mac 脚本那样被拒绝。
- 权限：`BLUETOOTH_ADVERTISE` + `BLUETOOTH_CONNECT`（API 31+），`BLUETOOTH`/`BLUETOOTH_ADMIN`
  （`maxSdkVersion="30"`）。广播在成功、取消或 10 分钟后停止。
- 手机不能通过 BLE 与运行在自身上的 Muse 应用配对（它不能连接自己的广播），这正是 10.1 存在的原因。

## 11. 首次引导

每步一屏，每步之后都可从 Settings 跳过/补做；进度由实时状态计算（如 iOS
`SetupProgress`），而非存储的标志。

1. **欢迎**：MuseDive 做什么，两句话。
2. **披露（Google Play 显著披露）**，在任何设置界面之前显示：收集什么（屏幕上内容的文本
   与位置、Muse 要求时的截图、你要求它输入的文本），为什么（以便 Muse 能在你的手机上做
   你要求的事），它去哪里（仅你的 Muse，仅用于需要它的命令；不存储
   或共享任何内容；密码字段从不读取），以及如何停止（Pause、Stop、关闭服务）。
   按钮 **Agree** / **Not now**；没有 Agree 就没有无障碍步骤。
3. **无障碍**：在可用时打开服务的详情界面，否则 Settings → Accessibility；通过 `AccessibilityManager` 检测启用。对于 Android 13+ 上的侧载安装，先说明「Allow restricted
   settings」（App info → ⋮），因为在此之前开关是灰色的。
4. **麦克风**（`RECORD_AUDIO`）。
5. **通知**（`POST_NOTIFICATIONS`，API 33+）。
6. **电池**：说明，然后打开 `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`（无特殊权限）；链接到
   针对带额外杀进程机制的厂商的帮助。
7. **配对**：导入文件（10.1）或与另一台设备上的 Muse 配对（10.2）。
8. **对话按钮**：显示无障碍按钮设置，提供 QS 磁贴，可选地提供 Assist 应用。
9. **开始**：从前台启动 `MuseLinkService`（8.2）并显示「Ready — Muse can use this phone」。

## 12. 前台服务与重连

- `MuseLinkService` 在机主按下 Start 期间运行：它持有 gadget 会话、对话控制器与
  命令闸门。类型 `specialUse`（子类型属性：「keeps the owner's Muse gadget link open so Muse can
  operate the phone on request」）加 `microphone`（8.2）。避免 `dataSync`，因为 Android 15 将其限制为每天 6 h；`connectedDevice` 不适合云链接。
- 其通知显示状态（connecting / ready / Muse working / paused），带 **Talk**、**Pause** 与
  **Stop** 动作。
- 按第 5 节重连，外加：网络恢复 → 立即重连；Muse 说已解除配对 → 停止并要求配对；
  令牌刷新失败 → 停止并要求配对。若链接之前在运行，无障碍服务在重启后重启它（存储的「should run」标志），在下一次可见启动之前不带麦克风类型。
- 无障碍服务与链接服务共享一个进程；分发器通过一个进程级 holder 到达服务，该 holder 在 `onUnbind`/`onDestroy` 中清除。

## 13. SDK 级别

- **targetSdk 36**（机主的选择）。已处理的影响：始终 edge-to-edge（Compose insets）、预测性返回、
  前台服务类型规则（34+）、侧载的受限设置（33+）。
- **minSdk 26**（Android 8.0）。这是核心功能无需变通办法的最低级别：通知
  渠道与 `startForegroundService`（26）、连续手势笔画与无障碍按钮（26）、
  `dispatchGesture`（24）、提示文本检测（26）、JCA P-256 ECDH，以及 BLE 广播（21）。再低会失去
  无障碍按钮与渠道；为截图升到 30 会抛弃许多仍在使用的手机，而该功能是可选的。受门控的功能：`takeScreenshot`（30）、`ACTION_IME_ENTER`（30）、无障碍输入法
  与 D-pad 全局动作（33）、`POST_NOTIFICATIONS` 与磁贴提示（33）、`BLUETOOTH_ADVERTISE`（31）。
- 目前 **compileSdk 36**，以便项目可用 android-35/36 平台构建；当前 AndroidX/OkHttp 版本
  需要 compileSdk 37，因此目录固定为能针对 36 编译的最新版本（见目录注释）。
  之后迁移到 compileSdk 37 不改变 targetSdk。

## 14. 依赖（保持少）

| 库 | 位置 | 原因 |
|---|---|---|
| kotlinx-coroutines | core、app | 会话、闸门、超时 |
| kotlinx-serialization-json | core | 配对记录与动态 JSON 载荷 |
| Bouncy Castle `bcprov-jdk18on` | core | X25519 与用于点检查的 P-256 曲线参数（R8 在发布版中剥离其余部分） |
| OkHttp | app | WebSocket + HTTPS（`fetch_vms`、刷新） |
| Compose BOM、material3、activity-compose | app | UI |
| kotlin-test、JUnit Jupiter、coroutines-test | tests | 单元测试 |

特意不使用：AppCompat、Hilt/Dagger、Retrofit、Room、Firebase 或任何分析/崩溃 SDK、
`androidx.security:security-crypto`（已弃用；直接使用 Keystore）、ML Kit。版本固定在
`gradle/libs.versions.toml`；wrapper 固定 Gradle 9.6.1 及其 SHA-256（AGP 9.5 需要 Gradle 9.6+）。

## 15. 测试

- `./gradlew test`：core 单元测试，在其覆盖的代码之前编写——协议向量（第 4 节）、对
  内存中 Noise 响应端的会话（register、invoke、result、大小预算、unpaired、reset）、配对响应端、
  `PlanText`（`PlanTextTests` 的移植）、用假手机/屏幕的执行器、`TextInsert`、`KeyMap`、`SwipeGeometry`、
  `ScreenItems` 排序/上限/密码脱敏、`AppMatcher`、`CommandGate`、`WorkCue`、`FinishNotice`，以及
  `core` 无 `android.*` 导入的守卫。
- 仅模拟器（android-35 镜像；从不从自动化操作真机）：instrumented 测试通过真实的无障碍服务驱动一个仅调试用的
  测试目标 activity（字段、按钮、列表、密码字段），该服务用
  `adb shell settings put secure enabled_accessibility_services` 启用。按已建成版本，测试直接在测试进程中调用
  `PhoneDispatcher`（没有导出的入口接受命令）：
  `ANDROID_SERIAL=<emulator> ./gradlew :app:connectedDebugAndroidTest`。
- Muse 本身：之后可添加 JVM 冒烟客户端（如 `Scripts/MuseSmoke.swift`），用 Android 配对文件从 Mac 对真实 VM 运行会话；这需要机主的同意。

## 16. 未决风险

1. **Google Play 政策**：无障碍 API 政策要求显著披露（已计划），且在最近
   版本中禁止使用该 API 自主发起、计划并执行动作。MuseDive 按机主的
   语音请求行动，但审核仍可能拒绝。先计划 GitHub 发布/侧载；在任何 Play 提交之前检查政策
   文本。
2. **受限设置**在侧载安装（Android 13+）上增加了一个令人困惑的步骤；首次引导中已涵盖。
3. **`link.register` 值**：`platform: "linux"` 与新的 `model_id` 未在 Android 的 Muse 上测试；若 Muse
   拒绝它们，回退到 iPhone 已接受的值，名称除外。
4. **BLE 配对**：Muse 应用的扫描器可能按本地名过滤（`MuseGadget…`/`MG-…`），Android 不重命名手机就无法设置
   该名称；OEM GATT 服务器怪癖；不能在模拟器上测试。需要在机主批准下做真机测试。文件导入不依赖它。
5. **文本输入覆盖**：`ACTION_SET_TEXT` 在 Compose、WebView、Flutter 与 React Native
   字段中的行为不同；粘贴与输入法回退覆盖大多数，游戏与 canvas 视图则无一覆盖。
6. **没有无障碍树的应用**给出空的 `texts`；Muse 必须回退到图像与坐标。
   设备端 OCR（如 ML Kit）会增加大型依赖；已推迟。
7. **安全界面**：其文本可通过无障碍读取；仅由机主的屏蔽名单缓解。
8. **后台限制**：厂商电池管理器仍可能杀死服务；麦克风需要 8.2 所述的可见
   启动。
9. **截图**：仅 API 30+ 且受系统速率限制；`phone.screen` 降级为文本。
10. **共享配对**：复用 iPhone 的配对文件会使两部手机争夺一个节点；应用
    只能警告。
11. **调校值**复制自 iOS（稳定 250 ms/2.5 s、语音电平 700、安静 1.2 s、WorkCue 计时）需要在 Android 上重新测量。
12. **Assist 触发方式**：数字助手设置可能仅列出带 `VoiceInteractionService` 的应用
    （8.1）；其他三种触发方式不依赖它。
13. **工具链**：`./gradlew` 需要 JDK 17 或更高版本（`JAVA_HOME`，或 `PATH` 上的 `java`；README）。

## 17. 里程碑

1. `core/muse`：协议移植，所有向量为绿。
2. `core/link` + app 链接：配对文件导入、Keystore 存储、前台服务、`device.health`、
   `device.guide`、重连。
3. 无障碍服务：`phone.screen`、`camera.capture`、`phone.tap`、`phone.swipe`、`phone.back`、
   `phone.home`、`phone.open`、`phone.key`、`phone.type`；模拟器测试。
4. `phone.run` 执行器。
5. 对话：触发方式、录音、语音轮次、TTS、提示。
6. BLE 外设配对。
7. 首次引导打磨、日语字符串、工具的 `docs/API-REFERENCE.md`、`THIRD_PARTY_NOTICES.md`。
