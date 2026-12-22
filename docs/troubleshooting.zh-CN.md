# 故障排除

## MIUI／红米：找不到开启无障碍服务的开关

实测机型：红米 K40 Pro，MIUI（2026-12-23）。

### 症状

侧载安装 MuseDive（例如安装浏览器下载的 APK）后：

- 设置 › 更多设置 › 无障碍 › 已下载的应用 › MuseDive 只有「快捷方式」开关，没有「使用 MuseDive」服务开关。
- 应用信息页右上角的 ⋮ 菜单里没有「允许受限设置」入口，MIUI 把它藏起来了。
- MuseDive 里 **Accessibility**（无障碍）一直显示 **Off**。

### 原因

自 Android 13 起，「受限设置」会拦截非 Google Play 商店安装的应用开启无障碍服务，直到用户明确允许为止。在原生 Android 上，这个允许入口是设置 › 应用 › MuseDive › ⋮ › **允许受限设置**，但 MIUI 没有暴露这个入口，因此侧载安装后在手机上没有办法解除拦截。

### 失败路线（实测）

- LADB 无线调试配对失败。
- 通过 ADB 直接写设置被拒绝，即使已开启开发者选项中的「USB 调试（安全设置）」：

  ```sh
  adb shell settings put secure enabled_accessibility_services gg.neighbor.musedive/gg.neighbor.musedive.a11y.PilotAccessibilityService
  adb shell settings put secure accessibility_enabled 1
  ```

  两条命令都报 `SecurityException: Permission denial, must have WRITE_SECURE_SETTINGS`。

### 成功路线：用电脑 USB + ADB 重装

通过 ADB 重装会改变安装来源，从而不再受受限设置拦截；`-r` 会保留应用数据。

1. 在电脑上安装 ADB。macOS：

   ```sh
   brew install android-platform-tools
   ```

2. 用 USB 线把手机连到电脑，在开发者选项中开启 **USB 调试**（手机弹出提示时允许该电脑）。
3. 重装 MuseDive：

   ```sh
   adb install -r musedive-debug.apk
   ```

   （换成你的 APK 文件路径。）
4. 在手机上进入设置 › 更多设置 › 无障碍 › 已下载的应用 › MuseDive，打开「使用 MuseDive」开关。此时该开关应该已经出现。

### MIUI 保活

MIUI 的省电管理可能会杀掉后台应用。为保持连接常驻：

- 设置 › 应用管理 › MuseDive：开启**自启动**。
- 同一页面将**省电策略**设为**无限制**。
- 在最近任务中长按 MuseDive 卡片并锁定。
