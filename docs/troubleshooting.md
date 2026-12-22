# Troubleshooting

## MIUI / Redmi: no switch to turn on the accessibility service

Tested on a Redmi K40 Pro running MIUI (2026-12-23).

### Symptoms

After sideloading MuseDive (for example, installing an APK downloaded in the browser):

- Settings › Additional settings › Accessibility › Downloaded apps › MuseDive shows only a **Shortcut** toggle — there is no **Use MuseDive** service switch.
- The app info page's ⋮ menu has no **Allow restricted settings** entry; MIUI hides it.
- In MuseDive, **Accessibility** stays **Off**.

### Cause

Since Android 13, "restricted settings" blocks apps installed outside Google Play from turning on an accessibility service until the user explicitly allows it. On stock Android that allowance is Settings › Apps › MuseDive › ⋮ › **Allow restricted settings**, but MIUI does not expose that entry, so there is no on-device way to lift the block for a sideloaded install.

### What did not work (tested)

- Pairing LADB (wireless debugging) failed.
- Writing the settings directly over ADB was rejected, even with the developer option **USB debugging (Security settings)** turned on:

  ```sh
  adb shell settings put secure enabled_accessibility_services gg.neighbor.musedive/gg.neighbor.musedive.a11y.PilotAccessibilityService
  adb shell settings put secure accessibility_enabled 1
  ```

  Both fail with `SecurityException: Permission denial, must have WRITE_SECURE_SETTINGS`.

### What works: reinstall over USB with ADB

Reinstalling via ADB changes the install source, so the restricted-settings block no longer applies. The `-r` flag keeps the app's data.

1. Install ADB on your computer. On macOS:

   ```sh
   brew install android-platform-tools
   ```

2. Connect the phone to the computer with a USB cable and turn on **USB debugging** in developer options (approve the computer on the phone when prompted).
3. Reinstall MuseDive:

   ```sh
   adb install -r musedive-debug.apk
   ```

   (Use the path to your APK file.)
4. On the phone, go to Settings › Additional settings › Accessibility › Downloaded apps › MuseDive and turn on the **Use MuseDive** switch. It should now be there.

### Keep MuseDive alive on MIUI

MIUI's battery management can kill background apps. To keep the link running:

- Settings › Apps › Manage apps › MuseDive: turn on **Autostart**.
- In the same place, set **Battery saver** to **No restrictions**.
- In Recents, long-press the MuseDive card and lock it.
