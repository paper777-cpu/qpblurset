package com.example.qpblur;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Lock-screen shortcut surfaces follow the actual tint used by One UI status-bar icons.
 * No blur, wallpaper sampling, compositor access, or diagnostic logging.
 */
public final class LockScreenShortcutBlurHook implements IXposedHookLoadPackage {
    private static final String SYSTEM_UI = "com.android.systemui";
    private static final String SEC_AREA =
            "com.android.systemui.statusbar.phone.KeyguardSecBottomAreaView";
    private static final String START_EFFECT = "start_button_effectview";
    private static final String END_EFFECT = "end_button_effectview";
    private static final int SURFACE_ALPHA = 0x66;

    private final Map<View, GradientDrawable> staticBackgrounds =
            Collections.synchronizedMap(new WeakHashMap<View, GradientDrawable>());
    private volatile int statusBarIconColor = Color.BLACK;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam p) {
        if (!SYSTEM_UI.equals(p.packageName)) return;

        hookStatusBarTint(p.classLoader);
        hookEffectViewAttach();
        hookEffectBackgroundReplacement();
        hookKeyguardAreaLifecycle(p.classLoader);
    }

    private boolean isEffectView(View view) {
        String id = viewId(view);
        return START_EFFECT.equals(id) || END_EFFECT.equals(id);
    }

    private String viewId(View view) {
        if (view == null) return "";
        try {
            int id = view.getId();
            if (id == View.NO_ID) return "";
            String name = view.getResources().getResourceEntryName(id);
            return name == null ? "" : name;
        } catch (Throwable ignored) {
            return "";
        }
    }

    private int surfaceColor(int iconColor) {
        return Color.argb(SURFACE_ALPHA, Color.red(iconColor),
                Color.green(iconColor), Color.blue(iconColor));
    }

    private GradientDrawable getStaticBackground(View target) {
        synchronized (staticBackgrounds) {
            GradientDrawable drawable = staticBackgrounds.get(target);
            if (drawable == null) {
                drawable = new GradientDrawable();
                drawable.setShape(GradientDrawable.OVAL);
                drawable.setColor(surfaceColor(statusBarIconColor));
                staticBackgrounds.put(target, drawable);
            }
            return drawable;
        }
    }

    private void updateShortcutColors(int tint) {
        statusBarIconColor = tint;
        synchronized (staticBackgrounds) {
            for (Map.Entry<View, GradientDrawable> entry : staticBackgrounds.entrySet()) {
                View target = entry.getKey();
                GradientDrawable drawable = entry.getValue();
                if (target == null || drawable == null) continue;
                drawable.setColor(surfaceColor(tint));
                target.invalidate();
            }
        }
    }

    private boolean isStatusBarReceiver(Object receiver) {
        if (receiver == null) return false;
        String name = receiver.getClass().getName();
        return name.contains("statusbar")
                || name.contains("StatusBar")
                || name.contains("BatteryMeterView");
    }

    private void hookStatusBarTint(ClassLoader loader) {
        String[] dispatcherClasses = new String[] {
                "com.android.systemui.statusbar.phone.DarkIconDispatcher",
                "com.android.systemui.statusbar.phone.DarkIconDispatcherImpl"
        };
        for (String name : dispatcherClasses) {
            try {
                Class<?> type = XposedHelpers.findClassIfExists(name, loader);
                if (type == null) continue;
                XposedBridge.hookAllMethods(type, "getTint", new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam q) {
                        try {
                            if (!(q.getResult() instanceof Integer)) return;
                            boolean hasStatusBarView = false;
                            for (Object arg : q.args) {
                                if (arg instanceof View && isStatusBarReceiver(arg)) {
                                    hasStatusBarView = true;
                                    break;
                                }
                            }
                            if (hasStatusBarView) updateShortcutColors((Integer) q.getResult());
                        } catch (Throwable ignored) { }
                    }
                });
                XposedBridge.hookAllMethods(type, "onDarkChanged", new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam q) {
                        try {
                            Object receiver = q.thisObject;
                            if (!isStatusBarReceiver(receiver)) return;
                            for (int i = q.args.length - 1; i >= 0; i--) {
                                if (q.args[i] instanceof Integer) {
                                    updateShortcutColors((Integer) q.args[i]);
                                    return;
                                }
                            }
                        } catch (Throwable ignored) { }
                    }
                });
            } catch (Throwable ignored) { }
        }

        String[] receiverClasses = new String[] {
                "com.android.systemui.statusbar.StatusBarIconView",
                "com.android.systemui.statusbar.phone.StatusBarIconView",
                "com.android.systemui.statusbar.phone.PhoneStatusBarView",
                "com.android.systemui.statusbar.phone.StatusBarMobileView",
                "com.android.systemui.statusbar.phone.StatusBarWifiView",
                "com.android.systemui.battery.BatteryMeterView",
                "com.android.systemui.statusbar.phone.KeyguardStatusBarView"
        };
        for (String name : receiverClasses) {
            try {
                Class<?> type = XposedHelpers.findClassIfExists(name, loader);
                if (type == null) continue;
                XposedBridge.hookAllMethods(type, "onDarkChanged", new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam q) {
                        try {
                            for (int i = q.args.length - 1; i >= 0; i--) {
                                if (q.args[i] instanceof Integer) {
                                    updateShortcutColors((Integer) q.args[i]);
                                    return;
                                }
                            }
                        } catch (Throwable ignored) { }
                    }
                });
            } catch (Throwable ignored) { }
        }
    }

    private void applyToEffectView(View effectView) {
        if (!isEffectView(effectView) || !(effectView instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) effectView;
        if (group.getChildCount() == 0) return;

        View target = group.getChildAt(0);
        if (target == null || target.getWidth() <= 0 || target.getHeight() <= 0) return;

        GradientDrawable wanted = getStaticBackground(target);
        wanted.setColor(surfaceColor(statusBarIconColor));
        if (target.getBackground() != wanted) target.setBackground(wanted);
        target.invalidate();
    }

    private void applyWithin(View root) {
        if (root == null) return;
        if (isEffectView(root)) applyToEffectView(root);
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (isEffectView(child)) applyToEffectView(child);
                if (child instanceof ViewGroup) applyWithin(child);
            }
        }
    }

    private void hookEffectViewAttach() {
        try {
            Method attach = View.class.getDeclaredMethod("onAttachedToWindow");
            XposedBridge.hookMethod(attach, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam q) {
                    View view = (View) q.thisObject;
                    if (isEffectView(view)) view.post(() -> applyToEffectView(view));
                }
            });
        } catch (Throwable ignored) { }
    }

    private void hookEffectBackgroundReplacement() {
        try {
            Method setter = View.class.getDeclaredMethod(
                    "setBackground", android.graphics.drawable.Drawable.class);
            XposedBridge.hookMethod(setter, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam q) {
                    View target = (View) q.thisObject;
                    if (!(target.getParent() instanceof View)) return;
                    View parent = (View) target.getParent();
                    if (!isEffectView(parent) || !(parent instanceof ViewGroup)) return;
                    if (((ViewGroup) parent).getChildAt(0) != target) return;
                    GradientDrawable wanted = getStaticBackground(target);
                    wanted.setColor(surfaceColor(statusBarIconColor));
                    if (target.getBackground() != wanted) target.setBackground(wanted);
                }
            });
        } catch (Throwable ignored) { }
    }

    private void hookKeyguardAreaLifecycle(ClassLoader loader) {
        try {
            Class<?> area = XposedHelpers.findClass(SEC_AREA, loader);
            for (String methodName : new String[]{"onAttachedToWindow", "onFinishInflate"}) {
                try {
                    XposedBridge.hookAllMethods(area, methodName, new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam q) {
                            View root = (View) q.thisObject;
                            root.post(() -> applyWithin(root));
                        }
                    });
                } catch (Throwable ignored) { }
            }
        } catch (Throwable ignored) { }
    }
}
