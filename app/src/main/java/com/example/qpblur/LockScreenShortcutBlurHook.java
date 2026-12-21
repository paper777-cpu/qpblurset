package com.example.qpblur;

import android.graphics.drawable.GradientDrawable;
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
    private static final int STATIC_BLACK = 0x80000000;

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

        GradientDrawable wanted = getStaticBackground(target);
        if (target.getBackground() != wanted) {
            target.setBackground(wanted);
            target.invalidate();
        }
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
