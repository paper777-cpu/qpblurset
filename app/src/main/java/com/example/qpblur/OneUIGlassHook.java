package com.example.qpblur;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Single LSPosed entry point for One UI Glass.
 * Keep Quick Panel and lockscreen hooks isolated so either feature can fail
 * without preventing the other from initializing.
 */
public final class OneUIGlassHook implements IXposedHookLoadPackage {
    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
        if (!"com.android.systemui".equals(lp.packageName)) return;

        try {
            new QpBlurHook().handleLoadPackage(lp);
        } catch (Throwable t) {
            XposedBridge.log("OneUIGlass: Quick Panel hook initialization failed: " + t);
        }

        try {
            new LockScreenGlassHook().handleLoadPackage(lp);
        } catch (Throwable t) {
            XposedBridge.log("OneUIGlass: lockscreen hook initialization failed: " + t);
        }
    }
}
