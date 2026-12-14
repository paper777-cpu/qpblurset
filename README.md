# One UI Glass

Unified LSPosed project for Samsung One UI 8.5 / Android 16.

## Integration strategy

- Preserve the proven QPBlurSet 2.6.8 Quick Panel hook and settings provider.
- Use one LSPosed entry point: `OneUIGlassHook`.
- Keep Quick Panel and lockscreen hooks in separate classes with isolated error handling.
- Keep the existing application ID `com.example.qpblur` so the integration build can update the installed QPBlurSet app instead of requiring an uninstall.
- Do not modify the original `main` branch. Integration work is developed on `one-ui-glass-integration`.

## Current stage: 3.0.0-alpha01

The Quick Panel blur implementation remains the existing QPBlurSet implementation. The lockscreen code currently observes Samsung's bottom-area/affordance hierarchy and blur transition callbacks for diagnostics only. It does **not** yet apply a visual blur to the left/right shortcuts or Now Bar.

The next implementation step depends on runtime logs from the target Galaxy A24 to identify the exact Samsung blur-window views and lifecycle. Visual blur will be added only after those targets are confirmed.

## Target device

- Samsung Galaxy A24 (SM-A245F)
- Android 16 / One UI 8.5
- LSPosed / Xposed API 82
