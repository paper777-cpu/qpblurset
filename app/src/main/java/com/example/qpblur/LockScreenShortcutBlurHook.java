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
 * Static lockscreen shortcut surfaces for Samsung One UI.
 *
 * No compositor blur, BackgroundBlurDrawable, SurfaceControl, wallpaper
 * sampling, alpha forcing, visibility forcing, or diagnostic logging.
 * Samsung retains ownership of shortcut layout, alpha, visibility and touch
 * animations. This hook only supplies a fixed translucent black oval.
 */
public final class LockScreenShortcutBlurHook implements IXposedHookLoadPackage {
    private static final String SYSTEM_UI = "com.android.systemui";
    private static final String SEC_AREA =
            "com.android.systemui.statusbar.phone.KeyguardSecBottomAreaView";
    private static final String AFFORDANCE =
            "com.android.systemui.statusbar.KeyguardSecAffordanceView";
    private static final String START_EFFECT = "start_button_effectview";
    private static final String END_EFFECT = "end_button_effectview";
    private static final int STATIC_BLACK = 0x66000000;

    private final Map<View, GradientDrawable> staticBackgrounds =
            Collections.synchronizedMap(new WeakHashMap<View, GradientDrawable>());

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam p) {
        if (!SYSTEM_UI.equals(p.packageName)) return;

        hookEffectViewAttach();
        hookEffectBackgroundReplacement();
        hookShortcutWallpaperReset(p.classLoader);
        hookKeyguardAreaLifecycle(p.classLoader);
    }

    private boolean isEffectView(View view) {
        String id = viewId(view);
        return START_EFFECT.equals(id) || END_EFFECT.equals(id);
    }

    private boolean isShortcutButton(View view) {
        String id = viewId(view);
        return "start_button".equals(id) || "end_button".equals(id);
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

    private GradientDrawable getStaticBackground(View target) {
        synchronized (staticBackgrounds) {
            GradientDrawable drawable = staticBackgrounds.get(target);
            if (drawable == null) {
                drawable = new GradientDrawable();
                drawable.setShape(GradientDrawable.OVAL);
                drawable.setColor(STATIC_BLACK);
                staticBackgrounds.put(target, drawable);
            }
            return drawable;
        }
    }

    private void applyToEffectView(View effectView) {
        if (!isEffectView(effectView) || !(effectView instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) effectView;
        if (group.getChildCount() == 0) return;

        View target = group.getChildAt(0);
        if (target == null || target.getWidth() <= 0 || target.getHeight() <= 0) return;

        GradientDrawable wanted = getStaticBackground(target);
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
                    if (isEffectView(view)) {
                        view.post(() -> applyToEffectView(view));
                    }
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
                    ViewParentCheck:
                    {
                        if (!(target.getParent() instanceof View)) break ViewParentCheck;
                        View parent = (View) target.getParent();
                        if (!isEffectView(parent) || !(parent instanceof ViewGroup)) break ViewParentCheck;
                        if (((ViewGroup) parent).getChildAt(0) != target) break ViewParentCheck;
                        GradientDrawable wanted = getStaticBackground(target);
                        if (target.getBackground() != wanted) target.setBackground(wanted);
                    }
                }
            });
        } catch (Throwable ignored) { }
    }

    private void hookShortcutWallpaperReset(ClassLoader loader) {
        try {
            Class<?> affordance = XposedHelpers.findClass(AFFORDANCE, loader);
            for (Method method : affordance.getDeclaredMethods()) {
                String name = method.getName();
                if (!"resetBlurRectangleView".equals(name)
                        && !"updateBgBlur".equals(name)) continue;
                XposedBridge.hookMethod(method, new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam q) {
                        if (!(q.thisObject instanceof View)) return;
                        View button = (View) q.thisObject;
                        if (!isShortcutButton(button)) return;
                        View root = button.getRootView();
                        String wanted = "start_button".equals(viewId(button))
                                ? START_EFFECT : END_EFFECT;
                        View effect = findView(root, wanted);
                        if (effect != null) applyToEffectView(effect);
                    }
                });
            }
        } catch (Throwable ignored) { }
    }

    private View findView(View root, String wantedId) {
        if (root == null) return null;
        if (wantedId.equals(viewId(root))) return root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findView(group.getChildAt(i), wantedId);
                if (found != null) return found;
            }
        }
        return null;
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
