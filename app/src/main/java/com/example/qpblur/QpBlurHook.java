package com.example.qpblur;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class QpBlurHook implements IXposedHookLoadPackage {
    private static final String TAG = "QPBlurSet";

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!"com.android.systemui".equals(lpparam.packageName)) return;
        try {
            XposedHelpers.findAndHookMethod(
                "com.android.systemui.blur.QSColorCurve",
                lpparam.classLoader,
                "setFraction",
                float.class,
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            XSharedPreferences prefs =
                                new XSharedPreferences("com.example.qpblur", "settings");
                            prefs.reload();

                            int blurValue = prefs.getInt("blur_percent", 70);
                            blurValue = Math.max(10, Math.min(150, blurValue));

                            float fraction = ((Float) param.args[0]).floatValue();
                            float radius = fraction * blurValue;
                            XposedHelpers.setFloatField(param.thisObject, "radius", radius);
                        } catch (Throwable t) {
                            XposedBridge.log(TAG + ": preference/hook error " + t);
                        }
                    }
                }
            );
            XposedBridge.log(TAG + ": hooked QSColorCurve.setFraction");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": failed to hook QSColorCurve " + t);
        }
    }
}
