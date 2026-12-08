package com.example.qpblur;

import android.animation.Animator;
import android.animation.AnimatorSet;
import android.animation.ValueAnimator;
import android.app.Application;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Set;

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
    private static volatile boolean hideBatteryPercent = false;
    private static volatile boolean pixelPanelAnimation = false;
    private static volatile long lastSettingsReadMs = 0L;

    private static final ThreadLocal<Boolean> panelFlingInProgress =
            new ThreadLocal<Boolean>() {
                @Override protected Boolean initialValue() { return false; }
            };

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
                hideBatteryPercent =
                        result.getBoolean("hide_battery_percent", false);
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
        hookBatteryPercentage(lpparam);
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

    private static void hookBatteryPercentage(
            XC_LoadPackage.LoadPackageParam lpparam) {
        try {
            Class<?> drawableClass = XposedHelpers.findClass(
                    "com.android.systemui.battery.SamsungBatteryMeterDrawable",
                    lpparam.classLoader);
            XposedHelpers.findAndHookMethod(
                    drawableClass,
                    "shouldShowPercentageIcon",
                    new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam param) {
                            loadSettings();
                            if (hideBatteryPercent) param.setResult(false);
                        }
                    });
            XposedBridge.log(TAG + ": hooked Samsung drawable percentage flag");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": Samsung drawable percentage hook unavailable: " + t);
        }

        try {
            final Class<?> meterClass = XposedHelpers.findClass(
                    "com.android.systemui.battery.BatteryMeterView",
                    lpparam.classLoader);

            XC_MethodHook hideAfterUpdate = new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    hideBatteryPercentView(param.thisObject);
                }
            };

            XposedHelpers.hookAllConstructors(meterClass, hideAfterUpdate);
            hookIfPresent(meterClass, "onAttachedToWindow", hideAfterUpdate);
            hookIfPresent(meterClass, "onFinishInflate", hideAfterUpdate);
            hookIfPresent(meterClass, "updatePercentText", hideAfterUpdate);
            hookIfPresent(meterClass, "updateBatteryIcon", hideAfterUpdate);

            XposedBridge.log(TAG + ": hooked BatteryMeterView lifecycle/update paths");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": BatteryMeterView hook unavailable: " + t);
        }
    }

    private static void hookIfPresent(
            Class<?> target, String methodName, XC_MethodHook callback) {
        try {
            Set<?> hooks = XposedHelpers.hookAllMethods(target, methodName, callback);
            if (hooks != null && !hooks.isEmpty()) {
                XposedBridge.log(TAG + ": hooked BatteryMeterView." + methodName);
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": could not hook " + methodName + ": " + t);
        }
    }

    private static void hideBatteryPercentView(Object meter) {
        try {
            loadSettings();
            if (!hideBatteryPercent || meter == null) return;

            Object candidate = XposedHelpers.getObjectField(
                    meter, "mBatteryPercentView");
            if (candidate instanceof View) {
                ((View) candidate).setVisibility(View.GONE);
            }
        } catch (Throwable ignored) {
            // Samsung builds without this legacy TextView use the drawable hook above.
        }
    }

    private static void hookPanelAnimation(
            XC_LoadPackage.LoadPackageParam lpparam) {
        try {
            XposedHelpers.findAndHookMethod(
                    "com.android.systemui.shade.NotificationPanelViewController",
                    lpparam.classLoader,
                    "flingToHeight",
                    float.class, boolean.class, float.class, float.class, boolean.class,
                    new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam param) {
                            loadSettings();
                            panelFlingInProgress.set(pixelPanelAnimation);
                        }

                        @Override protected void afterHookedMethod(MethodHookParam param) {
                            panelFlingInProgress.set(false);
                        }
                    });
            XposedBridge.log(TAG + ": hooked NotificationPanelViewController.flingToHeight");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": panel fling hook unavailable: " + t);
        }

        hookAnimatorStart(ValueAnimator.class);
        hookAnimatorStart(AnimatorSet.class);
    }

    private static void hookAnimatorStart(Class<?> animatorClass) {
        try {
            XposedHelpers.findAndHookMethod(
                    animatorClass,
                    "start",
                    new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam param) {
                            if (Boolean.TRUE.equals(panelFlingInProgress.get())
                                    && pixelPanelAnimation) {
                                try {
                                    ((Animator) param.thisObject)
                                            .setInterpolator(PANEL_INTERPOLATOR);
                                } catch (Throwable t) {
                                    XposedBridge.log(TAG + ": animator interpolator error: " + t);
                                }
                            }
                        }
                    });
            XposedBridge.log(TAG + ": hooked " + animatorClass.getSimpleName() + ".start");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": animator hook unavailable for "
                    + animatorClass.getSimpleName() + ": " + t);
        }
    }
}
