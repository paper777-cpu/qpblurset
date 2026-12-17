# Keep the single LSPosed entry point loaded from assets/xposed_init.
-keep class com.example.qpblur.QpBlurHook {
    public <init>();
    public void handleLoadPackage(de.robv.android.xposed.callbacks.XC_LoadPackage$LoadPackageParam);
}
# The shortcut hook is instantiated by QpBlurHook at runtime.
-keep class com.example.qpblur.LockScreenShortcutBlurHook { *; }
# Android instantiates this provider from the manifest.
-keep class com.example.qpblur.BlurSettingsProvider { *; }
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-dontwarn de.robv.android.xposed.**
