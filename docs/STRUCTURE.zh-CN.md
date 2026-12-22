[English](STRUCTURE.md)

# 结构

创建日期：2026-12-16

| 路径 | 内容 |
|---|---|
| `core/` | 纯 Kotlin/JVM 模块：Muse 协议移植、gadget 链接会话、命令逻辑、计划语言、提示。用 `./gradlew :core:test` 做单元测试；不导入 Android |
| `app/` | Android 应用模块：无障碍服务、前台链接服务、对话、配对、通知、Compose UI |
| `docs/` | 设计与参考文档（`DESIGN.md`、`API-REFERENCE.md`，及简体中文版 `DESIGN.zh-CN.md`、`API-REFERENCE.zh-CN.md`、`STRUCTURE.zh-CN.md`、`README.zh-CN.md`） |
| `gradle/` | 版本目录（`libs.versions.toml`）与 Gradle wrapper |
| `README.md` / `README.ja.md` | 概览与构建步骤（英文 / 日文） |
| `LICENSE` / `NOTICE` | Apache-2.0 文本 / 版权与 Muse Gadget SDK 署名 |
| `THIRD_PARTY_NOTICES.md` | 每个从 Muse Gadget SDK 移植的文件及其来源；测试向量来源；构建时库 |
| `core/src/testFixtures/` | 假 Muse REST 与 WebSocket 服务器（fake）、Link Control（link）、Noise 响应端（muse）、模拟器说明 |
| `app/src/debug/res/xml/` | 仅调试用的回环网络策略，供链接测试使用 |
| `mac-relay/` | 一次性 Mac 蓝牙中继，经 USB 供同一部 Android 手机上的 Muse 与 MuseDive 使用 |
| `avatar/` | 像素渲染器、原生构建与姿势测试 |
| `app/src/main/kotlin/gg/neighbor/musedive/ui/theme/` | 仪表调色板与共享 Compose 组件 |
| `app/src/test/kotlin/gg/neighbor/musedive/ui/` | Roborazzi 截图与交互测试 |
| `app/src/test/kotlin/gg/neighbor/musedive/ui/home/` | 主页状态与主按键测试 |
