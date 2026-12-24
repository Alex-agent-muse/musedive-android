[English](API-REFERENCE.md)

# API 参考：MuseDive Android 向 Muse 提供的工具

创建日期：2026-12-16

MuseDive 没有自己的服务器。它以 gadget「MuseDive Android」的身份向外连接到机主的 Muse VM，并注册下述工具（`link.register`、`commands_v2`，定义于
`core/src/main/kotlin/gg/neighbor/musedive/core/link/GadgetTools.kt`）。Muse 用 `link.invoke` 调用它们；手机以 `link.result` 应答。

- **身份验证**：gadget 链接本身（使用配对记录的节点密钥与访问令牌做 Noise XX 握手）。没有其他入口：没有任何导出的 activity、service 或 broadcast 接受命令。
- **兼容性**：名称、参数名、默认值与超时均与 MuseDive for iPhone 相同，因此为 iPhone 编写的 Muse 指令仍可继续工作。Android 专属的新增项均为可选的结果键。迄今无破坏性变更。
- **坐标**为 dp，(0, 0) 位于整个显示屏的左上角（包括状态栏）。
- **结果形态**：`{"ok": true, "payload": {…}}` 或 `{"ok": false, "error": "…", "payload": {…}}`。结果保持在 Muse 的 256 KiB 控制预算内（`LinkResult`）。

## 所有手机工具共有的错误

| 错误 | 何时发生 |
|---|---|
| `Android not ready: turn on MuseDive in Settings > Accessibility` | 无障碍服务已关闭 |
| `paused by the owner` | 暂停已开启（主页或通知），或机主尚未同意披露说明 |
| `blocked by the owner's settings` | 屏幕上的某个应用（任意窗口，例如分屏的任一半）位于机主的屏蔽名单上。发布构建还将 MuseDive 自身的界面视为屏蔽。`phone.home`、`phone.back` 与 `phone.open` 仍可用于离开 |
| `another phone action is still running (queue timeout)` | 更早的动作未及时完成 |
| `stopped by the owner` | 命令运行或等待期间机主按下了 Stop |

## 动作结果（共享）

`phone.tap`、`phone.type`、`phone.key`、`phone.swipe`、`phone.back`、`phone.home`、`phone.open` 与 `phone.run`
会等到屏幕稳定下来，然后附加：

| 键 | 含义 |
|---|---|
| `texts` | 屏幕文本，见 `phone.screen` |
| `settled` | 屏幕静止时为 `true`，2.5 s 上限结束等待时为 `false` |
| `screen_changed` | 可见文本或其边界是否发生变化（已知时） |
| `keyboard_visible` | 屏幕键盘显示期间为 `true` |

## 工具

### `phone.screen` (30 s)

参数：`include_image`（boolean，默认 true）、`upload`（boolean，默认 true）。

载荷：`width`、`height`（dp）；`texts`：`{text, x, y, w, h}` 的列表（x、y = 点按中心，w、h = 尺寸），自上而下、再从左到右，最多 300 条、每条最多 200 个字符。可选键仅在为 true 时出现：
`editable`、`focused`、`checked`、`selected`、`hint`、`password`。密码字段始终为
`{"text": "[password field]", "password": true, …}`。带图像时（Android 11+）：`format: "jpeg-base64"`、
`data_base64`（最长边 768 px），除非 `include_image` 为 false；上传时还有 `vm_image_path:
"gadget-data/android-screen.jpg"`（与 iPhone 一样，`upload` 可在没有 `include_image` 的情况下工作，从而保持结果小巧）；无法生成图像时，`image_unavailable` 给出原因，文本仍会返回。
上传的截图会保留在 VM 中，直到下一张将其替换。

```json
{"ok": true, "payload": {"width": 411, "height": 914, "texts": [
  {"text": "Search", "x": 205, "y": 120, "w": 300, "h": 48, "editable": true, "hint": true}]}}
```

### `phone.observe`（30 s，仅 Android）

本地预处理后的屏幕状态，永不带图像。参数：`since`（string，上一次 `phone.observe`/`phone.screen` 报告的
fingerprint）、`full`（boolean，默认 false）。载荷：`width`、`height`（dp）、`fingerprint`、`changed`、
`package`、键盘显示时的 `keyboard_visible`，以及三者之一：`elements`（完整列表
`{i, text?, role?, x, y, w, h, clickable?, scrollable?, editable?, focused?, checked?, selected?, enabled?,
hint?, password?}`，含无文字的可点/可滚动控件）、无列表（`since` 与当前 fingerprint 相同，`changed: false`）、
或带 `diff: true` 的 diff：`added`/`changed_elements` 条目的 `i` 是在新完整列表中的索引，`removed` 是旧列表
索引数组，`scrolled: {dy}` 表示列表整体滚动（存活元素 y 偏移 dy）。diff 超过半屏时改回完整列表。载荷还带
`settled`。把 fingerprint 以 `since` 传回，未变化的屏幕几乎零成本，变化的只付 diff。`phone.tap` 接受
`element_index`（上一次 observe 报告的 `i`）并必须同时带 `fingerprint`（该报告的 fingerprint）：过期索引直接
报错、不会点错元素，且元素须仍在报告位置附近。`phone.screen` 载荷也带 `fingerprint` 并会被记为一份报告；
其 `texts` 保持 iPhone 形状（只有带文字条目——无文字控件只出现在 observe 的 `elements` 里，后代文字聚合到
可点祖先上）。动作结果（tap/swipe/key/open）带 `fingerprint`；传 `since` 可只拿 diff、不拿完整 `texts`。

### `camera.capture` (30 s)

参数：`quality`（number 0.3–0.85，默认 0.65）。载荷：`format`、`data_base64`、`width`、`height`（像素，
最长边 768，与 iPhone 一样）。当 JPEG 超出 256 KiB 预算时，先降质量、再降尺寸，直到能放下为止（最多约 190 KB）。需要 Android 11 或更高版本。

### `phone.tap` (45 s)

参数：`x`、`y`（dp）或 `label`（+ `index`，默认 0）；`double`；`long_press_ms`（100–2000）；`wait_s`（0.1–5，
固定等待，代替等待稳定）。载荷：`tapped_x`、`tapped_y`、`confirmed_pointer: true`、`width`、`height`、
`via`（`click_action` 或 `gesture`）+ 动作结果。错误：`phone.tap requires x and y, or label`、
`label not found on screen: <label>`。

### `phone.type` (60 s)

参数：`text`（必填，任意 Unicode）；`x`、`y` 或 `label`（+ `index`）以先点按字段；`enter`；`clear`；
`refocus`（接受，但忽略）；`method`：`auto`（默认：`set_text`，然后 `paste`，然后 `ime`，直到验证通过）、
`set_text`、`paste`、`ime`（Android 13+）。iPhone 名称映射：`keyboard_ext` → `set_text`，`clipboard_hop` →
`paste`，`hid` 与 `romaji` → `ime`。

载荷：`requested_method`、`method`、`length`、`committed`（字段回读到该文本）、`enter_sent`（在被要求时）、
`tapped_x`/`tapped_y`（在点按时）+ 动作结果。失败时附加 `stage`：`focus`、`insert`、`verify` 或
`enter`。密码字段会写入但从不回读（此时 `committed` 来自字段的长度）。
已含有文本的密码字段从不整体设置（它显示为圆点）：文本通过 `paste` 或 `ime` 在光标处插入，
若两者都不行，错误会要求用 `clear: true` 重新输入整个密码。

### `phone.key` (15 s)

参数：`key`。名称：`enter`/`return`、`backspace`/`delete`、`tab`、`space`、`up`/`down`/`left`/`right`、
`ctrl+a`/`ctrl+c`/`ctrl+x`/`ctrl+v`（`cmd+` 亦可）、`esc`/`back`、`home`、`recents`、`notifications`、
`quick_settings`、`power`、`lock`、`screenshot`。载荷：`key`、`via` + 动作结果。其他键以
`unsupported key on Android: <key>` 及名称列表失败。

### `phone.swipe` (30 s)

参数：`direction`（`down`、`up`、`left`、`right`）或 `from_x`、`from_y`、`to_x`、`to_y`；`speed`（1–40，默认
12）。载荷：动作结果。错误：`unknown direction: <direction> (use down, up, left, right)`。

### `phone.back` (20 s)、`phone.home` (30 s)

无参数。`phone.home` 附加 `outcome`（`verified` 或 `not_verified`）与 `reason`（`ok` 或 `homeNotReached`）。

### `phone.open` (45 s)

参数：`name`（本手机上显示的启动器标签，或包名）。载荷：`opened`、`package`、`outcome`、
`reason` + 动作结果。错误：`could not open <name>: appNotFound`，附最多 5 个相似的应用名称；
应用在 8 s 内未到前台时为 `could not open <name>: appNotOpened`。

### `phone.run` (120 s)

参数：`plan`，iPhone 的 `ADVPILOT 1` … `END` 计划语言（最多 16 步：`HOME`、`OPEN`、`TAP`、`SEE`、
`BACK`、`SCROLL UP|DOWN`、`WAIT`、`TYPE`、`ENTER`，用 `|` 表示备选项）。载荷：`outcome`、`reason`、
`failed_step` + 动作结果；失败使用 iPhone 的 `RunReport` 文本。在每一步之前以及每次查看屏幕之前，
计划都会检查机主的设置：暂停，或屏幕上有被屏蔽的应用（包括 `OPEN` 将要启动的那个），都会以原因 `policy` 停止它。

### `device.health` (15 s)

载荷：`ready`、`platform: "android"`、`sdk_int`、`accessibility_enabled`、`screen_sharing`（与
`accessibility_enabled` 相同，供为 iPhone 训练的提示使用）、`screenshot_supported`、`ime_access`、`muse_connected`、
`paused`、`screen_width`、`screen_height`。

### `device.guide` (15 s)

载荷：`format: "markdown"`、`guide`：如何在这部手机上查看和操作应用（`core/link/DeviceGuide.kt`）。
