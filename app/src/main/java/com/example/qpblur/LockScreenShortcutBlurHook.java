package com.example.qpblur;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.app.Application;
import android.view.View;
import android.view.ViewGroup;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

import java.lang.reflect.Method;
import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Static lockscreen shortcut surfaces for Samsung One UI.
 *
 * Keeps the wallpaper-reset repair from build #145 while avoiding global
 * View attach/background hooks and repeated full-tree searches.
 */
public final class LockScreenShortcutBlurHook implements IXposedHookLoadPackage {
    private static final String SYSTEM_UI = "com.android.systemui";
    private static final String SEC_AREA =
            "com.android.systemui.statusbar.phone.KeyguardSecBottomAreaView";
    private static final String AFFORDANCE =
            "com.android.systemui.statusbar.KeyguardSecAffordanceView";
    private static final String START_EFFECT = "start_button_effectview";
    private static final String END_EFFECT = "end_button_effectview";
    private static final Uri SETTINGS_URI = Uri.parse("content://com.example.qpblur.settings/blur");
    private static volatile int shortcutOpacity = 60;
    private static volatile boolean opacityLoaded = false;
    private static volatile int shortcutColor = 0, shortcutEffect = 1;
    private static volatile boolean styleLoaded = false;

    private final Map<View, GradientDrawable> staticBackgrounds =
            Collections.synchronizedMap(new WeakHashMap<View, GradientDrawable>());
    private final Map<String, WeakReference<View>> effectViews =
            Collections.synchronizedMap(new HashMap<String, WeakReference<View>>());

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam p) {
        if (!SYSTEM_UI.equals(p.packageName)) return;
        hookShortcutWallpaperReset(p.classLoader);
        hookKeyguardAreaLifecycle(p.classLoader);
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

    private boolean isEffectView(View view) {
        String id = viewId(view);
        return START_EFFECT.equals(id) || END_EFFECT.equals(id);
    }

    private void loadShortcutStyle() {
        if (styleLoaded) return;
        try {
            Class<?> at = XposedHelpers.findClass("android.app.ActivityThread", null);
            Application app = (Application) XposedHelpers.callStaticMethod(at, "currentApplication");
            if (app != null) {
                Bundle data = app.getContentResolver().call(SETTINGS_URI, "getShortcutStyle", null, null);
                if (data != null) {
                    shortcutOpacity = Math.max(0, Math.min(100, data.getInt("shortcut_opacity_percent", 60)));
                    shortcutColor = Math.max(0, Math.min(2, data.getInt("shortcut_color", 0)));
                    shortcutEffect = Math.max(0, Math.min(2, data.getInt("shortcut_effect", 1)));
                    opacityLoaded = true; styleLoaded = true;
                }
            }
        } catch (Throwable ignored) { }
    }

    private int getShortcutBackgroundColor() {
        loadShortcutStyle();
        if (!opacityLoaded) {
            try {
                Class<?> activityThread = XposedHelpers.findClass("android.app.ActivityThread", null);
                Application app = (Application) XposedHelpers.callStaticMethod(
                        activityThread, "currentApplication");
                if (app != null) {
                    Bundle result = app.getContentResolver().call(
                            SETTINGS_URI, "getShortcutOpacity", null, null);
                    if (result != null && result.containsKey("shortcut_opacity_percent")) {
                        shortcutOpacity = Math.max(0, Math.min(100,
                                result.getInt("shortcut_opacity_percent", 60)));
                        opacityLoaded = true;
                    }
                }
            } catch (Throwable ignored) { }
        }
        int alpha = shortcutEffect == 0 ? 255 : Math.round(shortcutOpacity * 255f / 100f);
        int base = shortcutColor == 1 ? Color.WHITE : (shortcutColor == 2 ? Color.GRAY : Color.BLACK);
        return Color.argb(alpha, Color.red(base), Color.green(base), Color.blue(base));
    }

    private GradientDrawable getStaticBackground(View target) {
        synchronized (staticBackgrounds) {
            GradientDrawable drawable = staticBackgrounds.get(target);
            if (drawable == null) {
                drawable = new GradientDrawable();
                drawable.setShape(GradientDrawable.OVAL);
                drawable.setColor(getShortcutBackgroundColor());
                staticBackgrounds.put(target, drawable);
            }
            return drawable;
        }
    }


    private Drawable createNativeBlurDrawable(View target) {
        try {
            Class<?> type = Class.forName("android.graphics.drawable.BackgroundBlurDrawable");
            Object instance = null;
            for (java.lang.reflect.Constructor<?> ctor : type.getDeclaredConstructors()) {
                if (ctor.getParameterTypes().length == 0) { ctor.setAccessible(true); instance = ctor.newInstance(); break; }
            }
            if (!(instance instanceof Drawable)) return null;
            invokeBlurMethod(type, instance, "setBlurRadius", new Class[]{int.class}, new Object[]{72});
            invokeBlurMethod(type, instance, "setCornerRadius", new Class[]{float.class}, new Object[]{target.getWidth() / 2f});
            invokeBlurMethod(type, instance, "setColor", new Class[]{int.class}, new Object[]{getShortcutBackgroundColor()});
            invokeBlurMethod(type, instance, "setVisible", new Class[]{boolean.class, boolean.class}, new Object[]{true, false});
            return (Drawable) instance;
        } catch (Throwable ignored) { return null; }
    }
    private void invokeBlurMethod(Class<?> type, Object instance, String name, Class<?>[] types, Object[] args) {
        try { type.getMethod(name, types).invoke(instance, args); } catch (Throwable ignored) { }
    }

    private void cacheEffectView(String id, View view) {
        if (view == null) return;
        synchronized (effectViews) {
            effectViews.put(id, new WeakReference<View>(view));
        }
    }

    private View getCachedEffectView(String id) {
        synchronized (effectViews) {
            WeakReference<View> reference = effectViews.get(id);
            return reference == null ? null : reference.get();
        }
    }

    private void applyToEffectView(View effectView) {
        if (!isEffectView(effectView) || !(effectView instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) effectView;
        if (group.getChildCount() == 0) return;

        View target = group.getChildAt(0);
        if (target == null || target.getWidth() <= 0 || target.getHeight() <= 0) return;

        Drawable wanted = getStaticBackground(target);
        if (shortcutEffect == 2) {
            Drawable blur = createNativeBlurDrawable(target);
            if (blur != null) wanted = blur;
        }
        if (target.getBackground() != wanted) target.setBackground(wanted);
        if (wanted instanceof GradientDrawable) ((GradientDrawable) wanted).setColor(getShortcutBackgroundColor());
        target.invalidate();
    }

    // One traversal at keyguard inflation/attachment; each effect view is visited once.
    private void applyWithin(View view) {
        if (view == null) return;

        String id = viewId(view);
        if (START_EFFECT.equals(id) || END_EFFECT.equals(id)) {
            cacheEffectView(id, view);
            applyToEffectView(view);
        }

        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                applyWithin(group.getChildAt(i));
            }
        }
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
                        String buttonId = viewId(button);
                        if (!"start_button".equals(buttonId)
                                && !"end_button".equals(buttonId)) return;

                        String wantedId = "start_button".equals(buttonId)
                                ? START_EFFECT : END_EFFECT;
                        View effect = getCachedEffectView(wantedId);

                        // Fallback only when the cache is empty/stale, not on every wallpaper update.
                        if (effect == null || effect.getRootView() != button.getRootView()) {
                            effect = findView(button.getRootView(), wantedId);
                            if (effect != null) cacheEffectView(wantedId, effect);
                        }
                        if (effect != null) applyToEffectView(effect);
                    }
                });
            }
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
