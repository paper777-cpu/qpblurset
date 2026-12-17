# The framework loads this class by name from assets/xposed_init.
-keep class com.example.qpblur.QpBlurHook {
    public <init>();
    public void handleLoadPackage(de.robv.android.xposed.callbacks.XC_LoadPackage$LoadPackageParam);
}

# Android instantiates this provider from the manifest.
-keep class com.example.qpblur.BlurSettingsProvider { *; }

-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-dontwarn de.robv.android.xposed.**
