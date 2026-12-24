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

本地预处理后的屏幕状态，永不带图像。参数：`since`（string，上一次报告的 fingerprint）、`full`（boolean，
默认 false）。载荷：`width`、`height`（dp）、`fingerprint`、`changed`、`settled`、`package`（主人屏蔽的应用不
返回）、键盘显示时的 `keyboard_visible`，以及下面三者之一：

- `elements`：完整列表 `{id, text?, role?, res?, x, y, w, h, clickable?, scrollable?, editable?, focused?,
  checked?, selected?, enabled?, hint?, password?}`，含无文字的可点/可滚动控件。`res` 是控件的资源 id，只在
  无文字且应用提供时给出。
- 无列表，`changed: false`：`since` 是上一次报告，且没有任何变化或位移。
- diff，带 `diff: true`：`added` 和 `changed_elements` 是完整条目，`removed` 是 id 数组，
  `scrolled: {dy, ids}` 列出跟着滚动的元素（把它们的 `y` 加上 `dy`），`moved` 给出位置变了但仍是同一个的
  元素 `{id, x, y, w, h}`。diff 超过半屏时改回完整列表。

**元素 id。** 手机给每个元素发一个 `id`，只要还能跟踪到这个元素（文字、角色、资源 id、状态相同；滚动、位移、
状态或文字变化都算），下一次报告就沿用。id 不会重复使用：旧 id 要么仍指同一个元素，要么已不存在。

**fingerprint。** 覆盖包名、键盘和按顺序排列的各元素的文字/角色/资源 id/状态，不含坐标。状态栏（56 dp 以上的
System UI）和只是时钟或计时的文字（`12:34`、`0:15 / 3:20`）不计入，所以时钟跳动不算变化。只发生位移的元素
fingerprint 不变；位移超过约 8 dp 仍会报告为 `scrolled` 或 `moved`，并且 `changed: true`。

**哪些报告带 id。** `phone.observe`，以及带 `since` 的动作结果。`phone.screen` 和不带 `since` 的动作结果返回
`texts`（iPhone 形状：只有带文字条目，没有 id）和 `fingerprint`；把这个 fingerprint 作为 `since` 传回，得到
`changed: false` 或完整 `elements`，不会是 diff。

**按 id 点击。** `phone.tap` 接受 `element_id`，并必须同时带 `fingerprint`：上一次报告的 fingerprint，且那次
报告必须带 id。手机把它与本地保存的报告比较，再与此刻的屏幕比较；任一不同则返回 `stale element_id: …`，
不点击。否则点击该元素现在所在的位置，即使它在报告之后移动过。

**动作结果。** tap/swipe/key/open 的结果带 `fingerprint`；带 `since` 时按 observe 的方式描述屏幕
（`changed: false`、diff 或 `elements`），不返回完整 `texts`。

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
