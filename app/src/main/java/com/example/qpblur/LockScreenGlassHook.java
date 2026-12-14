package com.example.qpblur;

import android.view.View;
import android.view.ViewGroup;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * One UI 8.5 lock-screen glass integration.
 *
 * Samsung's own bottom-area controller already owns the dim <-> blur
 * transitions. We observe those exact callbacks and map the inflated blur
 * window instead of drawing a fake overlay over the shortcut icons.
 */
final class LockScreenGlassHook implements IXposedHookLoadPackage {
    private static final String TAG = "OneUIGlass-LockScreen";
    private static final String AFFORDANCE =
            "com.android.systemui.statusbar.KeyguardSecAffordanceView";
    private static final String BOTTOM_AREA =
            "com.android.systemui.statusbar.phone.KeyguardSecBottomAreaView";
    private static final String CONTROLLER =
            "com.android.systemui.statusbar.phone.KeyguardSecBottomAreaViewController";

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
        if (!"com.android.systemui".equals(lp.packageName)) return;

        hookViewClass(lp, AFFORDANCE, "affordance");
        hookViewClass(lp, BOTTOM_AREA, "bottom-area");
        hookController(lp);
    }

    private static void hookViewClass(XC_LoadPackage.LoadPackageParam lp,
                                      String className, String label) {
        try {
            Class<?> type = XposedHelpers.findClass(className, lp.classLoader);
            XposedBridge.hookAllConstructors(type, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!(p.thisObject instanceof View)) return;
                    View view = (View) p.thisObject;
                    view.post(() -> {
                        XposedBridge.log(TAG + ": " + label + " hierarchy");
                        dumpTree(view, 0, Collections.newSetFromMap(
                                new IdentityHashMap<>()));
                    });
                }
            });
            XposedBridge.log(TAG + ": constructor observer ready: " + className);
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": class unavailable " + className + ": " + t);
        }
    }

    private static void hookController(XC_LoadPackage.LoadPackageParam lp) {
        try {
            Class<?> type = XposedHelpers.findClass(CONTROLLER, lp.classLoader);
            hookNamed(type, "changeDimToBlur");
            hookNamed(type, "changeBlurToDim");
            hookNamed(type, "setNowBarVisibility");
            XposedBridge.log(TAG + ": Samsung bottom-area controller observed");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": controller unavailable: " + t);
        }
    }

    private static void hookNamed(Class<?> type, String name) {
        int count = 0;
        for (Method method : type.getDeclaredMethods()) {
            if (!method.getName().equals(name)) continue;
            XposedBridge.hookMethod(method, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    XposedBridge.log(TAG + ": " + name + " ENTER args="
                            + describeArgs(p.args));
                }
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    XposedBridge.log(TAG + ": " + name + " EXIT");
                    dumpViewFields(p.thisObject);
                }
            });
            count++;
        }
        XposedBridge.log(TAG + ": " + name + " overloads=" + count);
    }

    private static String describeArgs(Object[] args) {
        if (args == null || args.length == 0) return "[]";
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < args.length; i++) {
            if (i > 0) b.append(", ");
            Object arg = args[i];
            b.append(arg == null ? "null" : arg.getClass().getName());
            if (arg instanceof Boolean || arg instanceof Number
                    || arg instanceof CharSequence) b.append('=').append(arg);
        }
        return b.append(']').toString();
    }

    private static void dumpViewFields(Object owner) {
        if (owner == null) return;
        for (Class<?> c = owner.getClass(); c != null; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                try {
                    if (!View.class.isAssignableFrom(f.getType())) continue;
                    f.setAccessible(true);
                    Object value = f.get(owner);
                    if (value instanceof View) {
                        View v = (View) value;
                        XposedBridge.log(TAG + ": controller field " + f.getName()
                                + " -> " + v.getClass().getName()
                                + " id=" + resourceName(v)
                                + " size=" + v.getWidth() + "x" + v.getHeight());
                        if (v.getWidth() > 0 && v.getHeight() > 0) {
                            dumpTree(v, 0, Collections.newSetFromMap(
                                    new IdentityHashMap<>()));
                        }
                    }
                } catch (Throwable ignored) { }
            }
        }
    }

    private static void dumpTree(View view, int depth, Set<View> seen) {
        if (view == null || depth > 4 || !seen.add(view)) return;
        XposedBridge.log(TAG + ": " + "  ".repeat(depth)
                + view.getClass().getName() + " id=" + resourceName(view)
                + " size=" + view.getWidth() + "x" + view.getHeight()
                + " visibility=" + view.getVisibility());
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                dumpTree(group.getChildAt(i), depth + 1, seen);
            }
        }
    }

    private static String resourceName(View view) {
        int id = view.getId();
        if (id == View.NO_ID) return "no-id";
        try {
            return view.getResources().getResourceEntryName(id);
        } catch (Throwable ignored) {
            return "0x" + Integer.toHexString(id);
        }
    }
}
