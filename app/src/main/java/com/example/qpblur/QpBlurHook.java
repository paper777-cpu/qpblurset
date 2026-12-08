package com.example.qpblur;

import android.app.Application;
import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;

import java.lang.ref.WeakReference;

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
    private static volatile boolean nothingPanelAnimation = false;
    private static volatile long lastSettingsReadMs = 0L;

    private static volatile WeakReference<View> qsComposeRootRef =
            new WeakReference<>(null);
    private static volatile float rootBaseTranslationY = 0f;
    private static volatile float rootBaseScaleX = 1f;
    private static volatile float rootBaseScaleY = 1f;
    private static volatile float rootBaseAlpha = 1f;
    private static volatile boolean loggedComposeConstructor = false;
    private static volatile boolean loggedExpansionCallback = false;
    private static volatile long lastMotionDiagnosticMs = 0L;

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
                nothingPanelAnimation =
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
        hookNothingPanelMotion(lpparam);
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

    private static void hookNothingPanelMotion(
            XC_LoadPackage.LoadPackageParam lpparam) {
        final String composeRoot =
                "com.android.systemui.samsung.quicksetting.view.SecQSPanelComposeRoot";
        final String controller =
                "com.android.systemui.shade.NotificationPanelViewController";

        // Hook every declared constructor: Samsung's runtime constructor signature
        // can differ from the APK/decompiler assumption (for example Context plus
        // additional parameters). Capture only if the instance is actually a View.
        try {
            Class<?> rootClass = XposedHelpers.findClass(composeRoot, lpparam.classLoader);
            java.lang.reflect.Constructor<?>[] constructors =
                    rootClass.getDeclaredConstructors();
            int hookedConstructors = 0;
            for (java.lang.reflect.Constructor<?> constructor : constructors) {
                final String signature = constructor.toGenericString();
                try {
                    XposedBridge.hookMethod(constructor, new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam param) {
                            Object instance = param.thisObject;
                            if (!loggedComposeConstructor) {
                                loggedComposeConstructor = true;
                                Class<?> actual = instance.getClass();
                                XposedBridge.log(TAG + ": Compose root constructor executed; signature="
                                        + signature + ", class=" + actual.getName()
                                        + ", superclass=" + (actual.getSuperclass() != null
                                        ? actual.getSuperclass().getName() : "null")
                                        + ", isView=" + (instance instanceof View));
                            }
                            if (!(instance instanceof View)) {
                                return;
                            }
                            View root = (View) instance;
                            qsComposeRootRef = new WeakReference<>(root);
                            rootBaseTranslationY = root.getTranslationY();
                            rootBaseScaleX = root.getScaleX();
                            rootBaseScaleY = root.getScaleY();
                            rootBaseAlpha = root.getAlpha();
                            XposedBridge.log(TAG + ": captured Samsung QS Compose root");
                        }
                    });
                    hookedConstructors++;
                    XposedBridge.log(TAG + ": hooked Compose root ctor: " + signature);
                } catch (Throwable hookError) {
                    XposedBridge.log(TAG + ": failed Compose root ctor hook "
                            + signature + ": " + hookError);
                }
            }
            XposedBridge.log(TAG + ": SecQSPanelComposeRoot declared constructors="
                    + constructors.length + ", hooked=" + hookedConstructors);
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": QS Compose root hook unavailable: " + t);
        }

        // Samsung Android 16 exposes this exact callback and mExpandedFraction.
        // Animate only the Quick Settings Compose surface; leave notification
        // rows, tile content, colors and One UI layout untouched.
        try {
            XposedHelpers.findAndHookMethod(
                    controller,
                    lpparam.classLoader,
                    "setExpandedHeightInternal",
                    float.class,
                    new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                loadSettings();
                                View root = qsComposeRootRef.get();
                                if (!loggedExpansionCallback) {
                                    loggedExpansionCallback = true;
                                    XposedBridge.log(TAG + ": expansion callback executed; composeRootCaptured="
                                            + (root != null) + ", panelAnimationEnabled="
                                            + nothingPanelAnimation);
                                }
                                if (root == null) return;

                                if (!nothingPanelAnimation) {
                                    resetComposeRoot(root);
                                    return;
                                }

                                float panelFraction = ((Number) param.args[0]).floatValue();
                                float fraction = XposedHelpers.getFloatField(
                                        param.thisObject, "mExpandedFraction");
                                fraction = Math.max(0f, Math.min(1f, fraction));

                                // A soft lift + fade + scale, inspired by Nothing OS.
                                // Smoothstep keeps the gesture continuous in both directions.
                                float progress = fraction * fraction * (3f - 2f * fraction);
                                float density = root.getResources()
                                        .getDisplayMetrics().density;
                                float liftPx = 24f * density * (1f - progress);
                                float scale = 0.965f + (0.035f * progress);
                                float alpha = 0.84f + (0.16f * progress);

                                root.setPivotX(root.getWidth() * 0.5f);
                                root.setPivotY(root.getHeight() * 0.5f);
                                root.setTranslationY(rootBaseTranslationY + liftPx);
                                root.setScaleX(rootBaseScaleX * scale);
                                root.setScaleY(rootBaseScaleY * scale);
                                root.setAlpha(rootBaseAlpha * alpha);

                                long diagnosticNow = SystemClock.uptimeMillis();
                                if (diagnosticNow - lastMotionDiagnosticMs >= 600L) {
                                    lastMotionDiagnosticMs = diagnosticNow;
                                    View parent = root.getParent() instanceof View
                                            ? (View) root.getParent() : null;
                                    XposedBridge.log(TAG + ": motion diagnostic"
                                            + " panelArg=" + panelFraction
                                            + " expandedFraction=" + fraction
                                            + " root=" + root.getClass().getName()
                                            + " size=" + root.getWidth() + "x" + root.getHeight()
                                            + " attached=" + root.isAttachedToWindow()
                                            + " parent=" + (parent != null
                                            ? parent.getClass().getName() : "null")
                                            + " translationY=" + root.getTranslationY()
                                            + " scaleX=" + root.getScaleX()
                                            + " scaleY=" + root.getScaleY()
                                            + " alpha=" + root.getAlpha());
                                }
                            } catch (Throwable t) {
                                XposedBridge.log(TAG + ": Nothing-style motion failed: " + t);
                            }
                        }
                    });
            XposedBridge.log(TAG
                    + ": hooked NotificationPanelViewController.setExpandedHeightInternal");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": shade expansion hook unavailable: " + t);
        }
    }

    private static void resetComposeRoot(View root) {
        root.setTranslationY(rootBaseTranslationY);
        root.setScaleX(rootBaseScaleX);
        root.setScaleY(rootBaseScaleY);
        root.setAlpha(rootBaseAlpha);
    }
}
