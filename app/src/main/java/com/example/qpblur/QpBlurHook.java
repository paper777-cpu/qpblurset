package com.example.qpblur;

import android.app.Application;
import android.net.Uri;
import android.os.Bundle;

import java.lang.reflect.Field;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Lightweight QS blur hook.
 *
 * Settings IPC and reflective field lookup are performed during QSColorCurve
 * construction, never from the per-frame setFraction animation callback.
 */
public class QpBlurHook implements IXposedHookLoadPackage {
    private static final Uri SETTINGS_URI =
            Uri.parse("content://com.example.qpblur.settings/blur");

    private static volatile boolean settingLoaded;
    private static volatile int blurValue;
    private static volatile boolean blurEnabled = true;
    private static volatile Field radiusField;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!"com.android.systemui".equals(lpparam.packageName)) return;

        hookEarlySettingsLoad();
        hookQsBlur(lpparam.classLoader);

        try {
            new LockScreenShortcutBlurHook().handleLoadPackage(lpparam);
        } catch (Throwable ignored) {
            // Keep lockscreen styling failures isolated from the QS hook.
        }
    }

    private void hookEarlySettingsLoad() {
        try {
            XposedHelpers.findAndHookMethod(Application.class, "onCreate",
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            loadSettingsOnce();
                        }
                    });
        } catch (Throwable ignored) {
            // Constructor hook remains a fallback on vendor variants.
        }
    }

    private void hookQsBlur(ClassLoader loader) {
        try {
            final Class<?> curveClass = XposedHelpers.findClass(
                    "com.android.systemui.blur.QSColorCurve", loader);

            cacheRadiusField(curveClass);

            XposedBridge.hookAllConstructors(curveClass, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    loadSettingsOnce();
                    if (radiusField == null) {
                        cacheRadiusField(curveClass);
                    }
                }
            });

            XposedHelpers.findAndHookMethod(
                    curveClass, "setFraction", float.class, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            Field field = radiusField;
                            if (!settingLoaded || !blurEnabled || field == null) return;
                            try {
                                float fraction = ((Number) param.args[0]).floatValue();
                                field.setFloat(param.thisObject, fraction * blurValue);
                            } catch (Throwable ignored) {
                                // Never log or perform provider/reflection discovery per frame.
                            }
                        }
                    });
        } catch (Throwable ignored) {
            // Unsupported One UI implementation: leave stock QS behavior untouched.
        }
    }

    private static void cacheRadiusField(Class<?> type) {
        if (radiusField != null || type == null) return;
        Class<?> current = type;
        while (current != null) {
            try {
                Field field = current.getDeclaredField("radius");
                field.setAccessible(true);
                radiusField = field;
                return;
            } catch (NoSuchFieldException ignored) {
                current = current.getSuperclass();
            } catch (Throwable ignored) {
                return;
            }
        }
    }

    private static void loadSettingsOnce() {
        if (settingLoaded) return;
        synchronized (QpBlurHook.class) {
            if (settingLoaded) return;
            try {
                Class<?> activityThread =
                        XposedHelpers.findClass("android.app.ActivityThread", null);
                Application app = (Application) XposedHelpers.callStaticMethod(
                        activityThread, "currentApplication");
                if (app == null) return;

                Bundle result = app.getContentResolver().call(
                        SETTINGS_URI, "getBlurPercent", null, null);
                if (result == null || !result.containsKey("blur_percent")) return;

                blurEnabled = result.getBoolean("blur_enabled", true);
                blurValue = Math.max(0, Math.min(250,
                        result.getInt("blur_percent", 0)));
                settingLoaded = true;
            } catch (Throwable ignored) {
                // Retry on a later QSColorCurve construction if app/provider is not ready.
            }
        }
    }
}
