# Xposed discovers this entry point by its class name from assets/xposed_init.
-keep class com.example.qpblur.QpBlurHook { *; }

# Android instantiates the provider and launcher activity from the manifest.
-keep class com.example.qpblur.BlurSettingsProvider { *; }
-keep class com.example.qpblur.MainActivity { *; }

-keepattributes *Annotation*
-dontwarn de.robv.android.xposed.**
