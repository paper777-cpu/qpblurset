package com.example.qpblur;
import android.app.Application;
import android.animation.Animator;
import android.animation.AnimatorSet;
import android.animation.ValueAnimator;
import android.view.animation.PathInterpolator;
import android.net.Uri;
import android.os.Bundle;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class QpBlurHook implements IXposedHookLoadPackage {
    private static final String TAG = "QPBlurSet";
    private static final Uri SETTINGS_URI = Uri.parse("content://com.example.qpblur.settings/blur");
    private static volatile boolean settingLoaded = false;
    private static volatile int blurValue = 70;
    private static volatile boolean hideBatteryPercent = false;
    private static volatile boolean pixelPanelAnimation = false;
    private static final PathInterpolator PANEL_INTERPOLATOR = new PathInterpolator(0.20f, 0.0f, 0.0f, 1.0f);

    private static void loadSettings() {
        if (settingLoaded) return;
        synchronized (QpBlurHook.class) {
            if (settingLoaded) return;
            try {
                Class<?> activityThread = XposedHelpers.findClass("android.app.ActivityThread", null);
                Application app = (Application) XposedHelpers.callStaticMethod(activityThread, "currentApplication");
                if (app == null) return;
                Bundle result = app.getContentResolver().call(SETTINGS_URI, "getFeatureSettings", null, null);
                if (result == null) return;
                blurValue = Math.max(0, Math.min(250, result.getInt("blur_percent", 70)));
                hideBatteryPercent = result.getBoolean("hide_battery_percent", false);
                pixelPanelAnimation = result.getBoolean("panel_animation", false);
                settingLoaded = true;
                XposedBridge.log(TAG + ": settings loaded; blur=" + blurValue + ", hideBatteryPercent=" + hideBatteryPercent + ", panelAnimation=" + pixelPanelAnimation);
            } catch (Throwable t) {
                XposedBridge.log(TAG + ": settings read failed " + t);
            }
        }
    }

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!"com.android.systemui".equals(lpparam.packageName)) return;
        try {
            XposedHelpers.findAndHookMethod("com.android.systemui.blur.QSColorCurve", lpparam.classLoader, "setFraction",
                float.class, new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            loadSettings();
                            float fraction = ((Number) param.args[0]).floatValue();
                            XposedHelpers.setFloatField(param.thisObject, "radius", fraction * blurValue);
                        } catch (Throwable t) { XposedBridge.log(TAG + ": blur apply error " + t); }
                    }
                });
            XposedBridge.log(TAG + ": hooked QSColorCurve.setFraction");
        } catch (Throwable t) { XposedBridge.log(TAG + ": failed to hook QSColorCurve " + t); }

        try {
            XposedHelpers.findAndHookMethod("com.android.systemui.battery.SamsungBatteryMeterDrawable",
                lpparam.classLoader, "shouldShowPercentageIcon", new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam param) {
                        loadSettings();
                        if (hideBatteryPercent) param.setResult(false);
                    }
                });
            XposedBridge.log(TAG + ": hooked SamsungBatteryMeterDrawable.shouldShowPercentageIcon");
        } catch (Throwable t) { XposedBridge.log(TAG + ": battery percentage hook unavailable " + t); }
        try {
            XposedHelpers.findAndHookMethod("com.android.systemui.shade.NotificationPanelViewController",
                lpparam.classLoader, "flingToHeight",
                float.class, boolean.class, float.class, float.class, boolean.class,
                new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            loadSettings();
                            if (!pixelPanelAnimation) return;
                            Object flingAnimator = XposedHelpers.getObjectField(param.thisObject, "mFlingAnimator");
                            Object heightAnimator = XposedHelpers.getObjectField(param.thisObject, "mHeightAnimator");
                            applyPanelInterpolator(flingAnimator);
                            applyPanelInterpolator(heightAnimator);
                        } catch (Throwable t) {
                            XposedBridge.log(TAG + ": panel animation apply error " + t);
                        }
                    }
                });
            XposedBridge.log(TAG + ": hooked NotificationPanelViewController.flingToHeight");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": panel animation hook unavailable " + t);
        }
    }

    private static void applyPanelInterpolator(Object animator) {
        if (animator instanceof ValueAnimator) {
            ((ValueAnimator) animator).setInterpolator(PANEL_INTERPOLATOR);
        } else if (animator instanceof AnimatorSet) {
            AnimatorSet set = (AnimatorSet) animator;
            set.setInterpolator(PANEL_INTERPOLATOR);
            for (Animator child : set.getChildAnimations()) applyPanelInterpolator(child);
        }
    }
}