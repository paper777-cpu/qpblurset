package com.example.qpblur;

import android.animation.ValueAnimator;
import android.app.Application;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.animation.PathInterpolator;


import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class QpBlurHook implements IXposedHookLoadPackage {
    private static final String TAG = "QPBlurSet";
    private static final Uri SETTINGS_URI =
            Uri.parse("content://com.example.qpblur.settings/blur");

    private static volatile int blurValue = 70;
    private static volatile boolean pixelPanelAnimation = false;
    private static volatile long lastSettingsReadMs = 0L;

    private static final PathInterpolator PANEL_INTERPOLATOR =
            new PathInterpolator(0.20f, 0.0f, 0.0f, 1.0f);

    private static void loadSettings() {
        long now = SystemClock.uptimeMillis();
        if (now - lastSettingsReadMs < 750L) return;

        synchronized (QpBlurHook.class) {
            now = SystemClock.uptimeMillis();
            if (now - lastSettingsReadMs < 750L) return;
            try {
                Class<?> activityThread =
                        XposedHelpers.findClass("android.app.ActivityThread", null);
                Application app = (Application) XposedHelpers.callStaticMethod(
                        activityThread, "currentApplication");
                if (app == null) return;

                Bundle result = app.getContentResolver().call(
                        SETTINGS_URI, "getFeatureSettings", null, null);
                if (result == null) {
                    XposedBridge.log(TAG + ": settings provider returned null");
                    return;
                }

                blurValue = Math.max(0, Math.min(250,
                        result.getInt("blur_percent", 70)));
                pixelPanelAnimation =
                        result.getBoolean("panel_animation", false);
                lastSettingsReadMs = now;
            } catch (Throwable t) {
                XposedBridge.log(TAG + ": settings read failed: " + t);
            }
        }
    }

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!"com.android.systemui".equals(lpparam.packageName)) return;

        hookBlur(lpparam);
        hookPanelAnimation(lpparam);
    }

    private static void hookBlur(XC_LoadPackage.LoadPackageParam lpparam) {
        try {
            XposedHelpers.findAndHookMethod(
                    "com.android.systemui.blur.QSColorCurve",
                    lpparam.classLoader,
                    "setFraction",
                    float.class,
                    new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                loadSettings();
                                float fraction =
                                        ((Number) param.args[0]).floatValue();
                                XposedHelpers.setFloatField(
                                        param.thisObject, "radius",
                                        fraction * blurValue);
                            } catch (Throwable t) {
                                XposedBridge.log(TAG + ": blur apply error: " + t);
                            }
                        }
                    });
            XposedBridge.log(TAG + ": hooked QSColorCurve.setFraction");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": QSColorCurve hook unavailable: " + t);
        }
    }

    private static void hookPanelAnimation(
            XC_LoadPackage.LoadPackageParam lpparam) {
        final String controller =
                "com.android.systemui.shade.NotificationPanelViewController";

        // Together mode follows the main shade-height animator. Hook the factory
        // so the interpolator is applied to the exact animator before start().
        try {
            XposedHelpers.findAndHookMethod(
                    controller,
                    lpparam.classLoader,
                    "createHeightAnimator",
                    float.class, float.class,
                    new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                loadSettings();
                                if (!pixelPanelAnimation) return;

                                Object result = param.getResult();
                                if (result instanceof ValueAnimator) {
                                    ((ValueAnimator) result)
                                            .setInterpolator(PANEL_INTERPOLATOR);
                                    XposedBridge.log(TAG
                                            + ": Pixel easing applied to shade height animator");
                                } else {
                                    XposedBridge.log(TAG
                                            + ": createHeightAnimator returned unexpected type");
                                }
                            } catch (Throwable t) {
                                XposedBridge.log(TAG
                                        + ": shade animator customization failed: " + t);
                            }
                        }
                    });
            XposedBridge.log(TAG
                    + ": hooked NotificationPanelViewController.createHeightAnimator");
        } catch (Throwable t) {
            XposedBridge.log(TAG
                    + ": createHeightAnimator hook unavailable: " + t);
        }

        // Diagnostic hook for the Together shade fling. It does not alter
        // unrelated ValueAnimator instances.
        try {
            XposedHelpers.findAndHookMethod(
                    controller,
                    lpparam.classLoader,
                    "flingToHeight",
                    float.class, boolean.class, float.class, float.class, boolean.class,
                    new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam param) {
                            loadSettings();
                            if (pixelPanelAnimation) {
                                XposedBridge.log(TAG
                                        + ": Together shade fling detected, expanding="
                                        + param.args[1]);
                            }
                        }
                    });
            XposedBridge.log(TAG
                    + ": hooked NotificationPanelViewController.flingToHeight");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": panel fling hook unavailable: " + t);
        }
    }
}
