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
    private static volatile boolean shortcutEnabled = true;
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
                    shortcutEnabled = data.getBoolean("shortcut_enabled", true);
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
        int base = shortcutColor == 1 ? Color.WHITE : (shortcutColor == 2 ? Color.GRAY : 0xFF000000);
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


    private final Map<View, Drawable> nativeBlurDrawables =
            Collections.synchronizedMap(new WeakHashMap<View, Drawable>());

    /**
     * Create the Samsung/AOSP background blur through the ViewRootImpl aggregator.
     * A BackgroundBlurDrawable must not be instantiated with a guessed constructor:
     * the ViewRootImpl factory attaches it to the window's blur-region aggregator.
     */
    private Drawable createNativeBlurDrawable(View target) {
        if (target == null || !target.isAttachedToWindow()) return null;
        synchronized (nativeBlurDrawables) {
            Drawable cached = nativeBlurDrawables.get(target);
            if (cached != null) {
                configureNativeBlur(cached, target);
                return cached;
            }
        }

        try {
            Object viewRoot = invokeNoArgInHierarchy(target, "getViewRootImpl");
            if (viewRoot == null) return null;

            Object created = invokeNoArgInHierarchy(viewRoot, "createBackgroundBlurDrawable");
            if (!(created instanceof Drawable)) return null;

            Drawable drawable = (Drawable) created;
            configureNativeBlur(drawable, target);
            synchronized (nativeBlurDrawables) {
                nativeBlurDrawables.put(target, drawable);
            }
            return drawable;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private Object invokeNoArgInHierarchy(Object receiver, String methodName) {
        if (receiver == null) return null;
        Class<?> type = receiver.getClass();
        while (type != null) {
            try {
                Method method = type.getDeclaredMethod(methodName);
                method.setAccessible(true);
                return method.invoke(receiver);
            } catch (NoSuchMethodException ignored) {
                type = type.getSuperclass();
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }

    private void configureNativeBlur(Drawable drawable, View target) {
        if (drawable == null || target == null) return;
        Class<?> type = drawable.getClass();
        invokeBlurMethod(type, drawable, "setBlurRadius", new Class[]{int.class}, new Object[]{72});
        invokeBlurMethod(type, drawable, "setCornerRadius", new Class[]{float.class},
                new Object[]{Math.min(target.getWidth(), target.getHeight()) / 2f});
        invokeBlurMethod(type, drawable, "setColor", new Class[]{int.class},
                new Object[]{getShortcutBackgroundColor()});
        invokeBlurMethod(type, drawable, "setVisible", new Class[]{boolean.class, boolean.class},
                new Object[]{true, false});
    }

    private void invokeBlurMethod(Class<?> type, Object instance, String name, Class<?>[] types, Object[] args) {
        try {
            Method method = type.getMethod(name, types);
            method.setAccessible(true);
            method.invoke(instance, args);
        } catch (Throwable ignored) { }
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
        loadShortcutStyle();
        if (!shortcutEnabled) return;
        try {
            if (!isEffectView(effectView) || !(effectView instanceof ViewGroup)) return;
            ViewGroup group = (ViewGroup) effectView;
            if (group.getChildCount() == 0) return;

            View target = group.getChildAt(0);
            if (target == null || target.getWidth() <= 0 || target.getHeight() <= 0) return;

            Drawable wanted = getStaticBackground(target);
            if (shortcutEffect == 2) {
                Drawable blur = createNativeBlurDrawable(target);
                // If the native Samsung/AOSP blur factory is unavailable, retain a
                // lightweight color surface instead of risking an overlay/window fallback.
                if (blur != null) wanted = blur;
            }

            if (wanted instanceof GradientDrawable) {
                // Samsung may retain a view-level tint from its stock blur surface.
                // Clear it so an opaque black drawable remains true #000000.
                target.setBackgroundTintList(null);
            }
            if (target.getBackground() != wanted) target.setBackground(wanted);
            if (wanted instanceof GradientDrawable) {
                ((GradientDrawable) wanted).setColor(getShortcutBackgroundColor());
            } else if (shortcutEffect == 2) {
                configureNativeBlur(wanted, target);
            }
            target.invalidate();
        } catch (Throwable ignored) {
            // A shortcut styling failure must never escape into SystemUI lifecycle hooks.
        }
    }

    // One traversal at keyguard inflation/attachment; each effect view is visited once.
    private void applyWithin(View view) {
        if (view == null || !shortcutEnabled) return;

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
                        if (!shortcutEnabled || !(q.thisObject instanceof View)) return;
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
