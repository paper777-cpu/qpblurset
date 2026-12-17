# QPBlurSet

A single LSPosed module for Samsung One UI that combines Quick Panel customization with lockscreen shortcut blur.

## Features

- Quick Panel blur intensity control (0–250%).
- Optional Nothing OS-inspired Quick Panel motion.
- Native compositor blur on the lockscreen camera and flashlight shortcut effect containers.
- Keeps Samsung shortcut icons and click behavior intact.
- Keeps the shortcut circle paint transparent during draw and state changes.
- Diagnostic logging is limited to errors; normal per-frame and state tracing is disabled.

## Compatibility

- Tested target: Samsung Galaxy A24 (SM-A245F)
- Android 16 / One UI 8.5
- Requires root, LSPosed, and the module enabled for **SystemUI**.

Other Samsung models and One UI versions are not yet verified.

## Install

1. Install the APK.
2. Enable QPBlurSet in LSPosed.
3. Set its scope to **SystemUI**.
4. Reboot or restart SystemUI.
5. Adjust Quick Panel blur and use the header restart action to apply changes.

The lockscreen shortcut blur is applied automatically by the same SystemUI hook.

## Notes

Restarting SystemUI briefly refreshes the status bar and Quick Panel. Save any ongoing work first.
