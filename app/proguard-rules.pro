# The Xposed entry point is referenced by assets/xposed_init, not Java code.
-keep class com.example.qpblur.QpBlurHook { *; }
-keep class com.example.qpblur.LockScreenShortcutBlurHook { *; }
-keep class com.example.qpblur.BlurSettingsProvider { *; }

# Preserve metadata used by the Xposed API and Kotlin runtime.
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-dontwarn de.robv.android.xposed.**
