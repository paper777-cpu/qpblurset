package com.example.qpblur;

import android.app.Application;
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
    private static volatile int blurValue = 0;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!"com.android.systemui".equals(lpparam.packageName)) return;
        try {
            XposedHelpers.findAndHookMethod(
                "com.android.systemui.blur.QSColorCurve", lpparam.classLoader, "setFraction",
                float.class, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            if (!settingLoaded) {
                                synchronized (QpBlurHook.class) {
                                    if (!settingLoaded) {
                                        Class<?> activityThread = XposedHelpers.findClass("android.app.ActivityThread", null);
                                        Application app = (Application) XposedHelpers.callStaticMethod(
                                            activityThread, "currentApplication");
                                        if (app == null) return;
                                        Bundle result = app.getContentResolver().call(
                                            SETTINGS_URI, "getBlurPercent", null, null);
                                        if (result == null || !result.containsKey("blur_percent")) return;
                                        blurValue = Math.max(0, Math.min(250, result.getInt("blur_percent", 0)));
                                        settingLoaded = true;
                                        XposedBridge.log(TAG + ": loaded blur_percent=" + blurValue);
                                    }
                                }
                            }
                            float fraction = ((Number) param.args[0]).floatValue();
                            XposedHelpers.setFloatField(param.thisObject, "radius", fraction * blurValue);
                        } catch (Throwable t) {
                            XposedBridge.log(TAG + ": blur apply error " + t);
                        }
                    }
                }
            );
            XposedBridge.log(TAG + ": hooked QSColorCurve.setFraction");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": failed to hook QSColorCurve " + t);
        }

        try {
            new LockScreenShortcutBlurHook().handleLoadPackage(lpparam);
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": lockscreen shortcut hook failed: " + t);
        }

    }
}