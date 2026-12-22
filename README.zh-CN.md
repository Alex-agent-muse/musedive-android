# MuseDive for Android

[English](README.md) · [日本語](README.ja.md)

和 Muse 说话，让它来操作你的 Android 手机。MuseDive 会把手机作为一个 gadget（「MuseDive Android」）注册到你自己的 Muse，并通过 Android 无障碍服务执行 Muse 的 `phone.*` 命令：读取屏幕文字、点按、滑动、输入（包括日文和 emoji）、打开应用。

**[在 GitHub Releases 获取 MuseDive for Android](https://github.com/notef-neighbor/musedive-android/releases)** · [设计](docs/DESIGN.md) · [工具](docs/API-REFERENCE.md)

这是一个独立的社区项目，需要你有自己的 Muse。不需要 ESP32 开发板。我们实测的同机设置需要用一次 Mac 和 USB。下方还有一则不用 Mac 配对的社区报告。见[与 Muse 配对](#与-muse-配对)。本应用仍在开发中，请 Muse 执行敏感操作前，先确认当前屏幕。

**隐私。** 在需要时，屏幕内容、截图和语音输入可能会发送到 Meta 服务器上你自己的 Muse。最近一次上传的屏幕图片会保留在你的 Muse 中，直到被新图片替换。在「详情」里排除敏感应用。如需停止控制，可在通知中暂停，或在 Android 无障碍设置中关闭 MuseDive。配对文件和 SDK token 请妥善保管，不要外传。

## 从源码构建

如需动画头像，请安装 Android NDK 27.2.12479018，并参阅 [avatar](avatar/README.md)。debug APK 与发布版 APK 的签名密钥不同，两者之间切换需要全新安装并重新配对。

要求：JDK 17 或更高版本（已设置 `JAVA_HOME`，或 `java` 在 `PATH` 中）、带 platform android-36 的 Android SDK（`local.properties` 中写 `sdk.dir=…`，或设置 `ANDROID_HOME`）。

```sh
./gradlew test assembleDebug
```

APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。wrapper 会下载其锁定的 Gradle 版本；依赖版本锁定在 `gradle/libs.versions.toml` 中。

## 安装

签名版请从 Releases 下载 APK，将其 SHA-256 与发布页的校验和比对一致后，在手机上打开该 APK。下面的 debug 说明面向开发者。

Android 8.0（API 26）或更高版本。为 Muse 截图需要 Android 11，不依赖键盘的输入方式需要 Android 13。

- 用 USB 线连接并开启开发者选项：`adb install -r app/build/outputs/apk/debug/app-debug.apk`。
- 或者把 APK 复制到手机上打开（按提示允许文件管理器「安装未知应用」）。

在 Android 13 及更高版本上，非 Google Play 安装的应用在获得允许之前无法开启其无障碍服务：设置 › 应用 › MuseDive › ⋮ › **允许受限设置**。设置界面在那一步也会给出提示。

## 故障排除

在 MIUI／红米等机型上，侧载安装后可能找不到开启无障碍服务的开关（「允许受限设置」入口被隐藏）。解决方法见[故障排除](docs/troubleshooting.zh-CN.md)。

## 设置（在应用内）

1. **欢迎**。
2. **MuseDive 会读取什么、为什么**：阅读后点按**同意**（在此之前不会开启任何东西）。
3. **无障碍**：在设置 › 无障碍中开启 MuseDive。
4. **麦克风**和 5. **通知**：两者都允许。
6. **保持后台运行**：为 MuseDive 选择「不优化」／「无限制」。
7. **与 Muse 配对**（下一节）。
8. **你的 Muse 头像**。点按 Muse 即可说话，长按可隐藏但不中断连接。拖到任意一侧可只露出脸部，点按脸部即可恢复。**MUSE** 快捷设置磁贴和主屏幕开关可在不启动麦克风的情况下显示或隐藏 Muse。你也可以通过通知、可选的无障碍快捷方式或数字助理来说话。
9. **开始**：连接随即启动并保持，通知会显示其状态，以及**说话**、**暂停**和**退出**（Muse 工作时还有**停止**）。

按下说话按钮、开口说话，Muse 就会在手机上执行操作；你当前所在的屏幕保持不变。Muse 完成后，你会看到「Muse」及其最后的回答，或「完成 ✓」。**详情**会显示每个设置项、配对情况、最近的命令（名称、结果和各自耗时；绝不包含屏幕文字），以及 MuseDive 绝不能读取或触碰的应用列表。

新的语音请求在这次安装中共用一个专用的 Muse 侧边聊天。重启应用或重新连接会保持同一个聊天；清除应用数据或重新安装则会开启新聊天。主聊天中已有的消息留在原处。

**PayPay** —— 当 MuseDive 检测到 PayPay 窗口时，它会关闭自身的无障碍服务并停止连接。如果 PayPay 仍显示限制，请重新打开它。付款后，点按通知，或前往设置 → 无障碍 → MuseDive 重新开启。

## 与 Muse 配对

### Muse Pair 二维码（0.1.2+）

1. 在 MuseDive 中选择 Mac 或 Windows。在电脑上开启蓝牙，打开适用于 [Mac](https://museearth.ai/download/muse-pair) 或 [Windows](https://museearth.ai/download/muse-pair-windows) 的 Muse Pair。
2. 在 Muse Pair 中输入你的 [SDK token](https://gadgets.muse.ai/settings/sdk-tokens)。在 Muse → 设置 → 设备中，添加 Muse Pair 显示的设备。
3. 在 MuseDive 中扫描该私密代码（内置 ZXing 扫描器；不需要 Google Play 服务，但需要相机权限）。切勿分享或截取它。Android 真机验证尚待完成。

以下方法请选择 **USB、蓝牙或配对文件**。

**本机上的 Muse。** 首次设置时用 USB 把手机连接到一台可信的 Mac。按照 [Mac 中继说明](mac-relay/README.md)，通过本机上的 Muse 完成注册，无需传输配对文件。

### 没有 Mac？向 Muse 询问你的情况（进阶）

有一位用户报告称，在给 Muse 提供 SSH 和 Android Debug Bridge（ADB）访问权限后，无需 Mac 即完成了配对。我们尚未复现此方法。所用主机、连接方式和命令均未知。这不是内置的配对模式，也不是已确认的纯手机设置方法。

先在**不授予访问权限**的情况下询问 Muse：

> 你能帮我在没有 Mac 的情况下配对 Android 上的 MuseDive 吗？请先说明你需要哪些设备和权限、每条命令的作用，以及如何撤销访问。在我批准之前不要做任何更改。

SSH 和 ADB 能对电脑和手机提供广泛的控制权。只使用你自己掌控的设备。逐步审查每一步，不要把调试暴露在公共互联网上，切勿把私钥、SDK token 或配对文件粘贴到聊天中。在 MuseDive 中核实已连接的 Muse。即使设置失败，也要撤销临时的 SSH 访问、移除 ADB 授权，并关闭你开启的任何调试。

### 配对文件

配对脚本位于 MuseDive for iPhone 的仓库中：[github.com/notef-neighbor/musedive-iphone](https://github.com/notef-neighbor/musedive-iphone)。它需要一台带蓝牙和 `swiftc` 的 Mac（Xcode 或 Xcode Command Line Tools：`xcode-select --install`）。在该仓库的克隆中执行：

```sh
git clone https://github.com/notef-neighbor/musedive-iphone.git && cd musedive-iphone
bash Scripts/muse-pair.sh --token-file /path/to/sdk-token --out ~/muse-pairing-android.json
```

脚本提示时在 Muse 应用中添加该 gadget，然后把文件复制到手机（例如 `adb push ~/muse-pairing-android.json /sdcard/Download/`），并在**与 Muse 配对 › 选择配对文件**中选择它。MuseDive 会向 Muse 核实该文件，用 Android Keystore 加密保存，并询问是否删除副本。请为这台手机使用一个新文件：复用 iPhone 的文件会让两台手机不断把对方从 Muse 上挤下线。切勿提交或分享该文件；其中含有 Muse token。

**蓝牙（已实现，未测试）。** 当 Muse 应用运行在另一台手机或平板上时：粘贴你的 Muse SDK token，点按**开始蓝牙配对**，然后在另一台设备上的 Muse 应用中添加一个 gadget。

## 测试

```sh
./gradlew test                       # protocol, commands, plans and cues on the JVM
ANDROID_SERIAL=emulator-5554 ./gradlew :app:connectedDebugAndroidTest   # on an emulator (android-35 image)
```

插桩测试会自行开启无障碍服务，并驱动一个仅 debug 版有的测试屏幕：读取文字与边界、密码字段、点按、输入日文和 emoji、回车、滑动、按键、截图、计划、打开应用和回到主屏幕。请在模拟器上运行，不要在自己的手机上运行（它们会更改无障碍设置）。

## 目录结构

见 [docs/STRUCTURE.md](docs/STRUCTURE.md)。

## 许可证

Apache License 2.0（[LICENSE](LICENSE)）。部分内容译自 Meta 的 Muse Gadget SDK；见 [NOTICE](NOTICE) 和 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
