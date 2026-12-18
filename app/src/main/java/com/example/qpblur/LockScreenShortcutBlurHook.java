package com.example.qpblur;

import android.view.View;
import android.view.ViewGroup;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import java.lang.reflect.*;
import java.util.*;

public final class LockScreenShortcutBlurHook implements IXposedHookLoadPackage {
    private static final String TAG = "QPBlurSet-Lockscreen";
    private static final String AREA = "com.android.systemui.statusbar.phone.KeyguardBottomAreaView";
    private static final String SEC_AREA = "com.android.systemui.statusbar.phone.KeyguardSecBottomAreaView";
    private static final String BINDER = "com.android.systemui.blur.ui.viewbinder.SecCapturedBlurContainerBinder";
    private static final String CAPTURED = "com.android.systemui.statusbar.phone.CapturedBlurContainer";
    private static final String FACE = "com.android.systemui.facewidget.plugin.FaceWidgetContainerWrapper";
    private static final String[] BLUR_CLASSES = {
        AREA, SEC_AREA, CAPTURED, FACE,
        "com.android.systemui.blur.domain.interactor.SecCapturedBlurInfoInteractor",
        "com.android.systemui.blur.ui.viewbinder.SecCapturedBlurContainerBinder"
    };
    private final Set<String> inspected = Collections.synchronizedSet(new HashSet<String>());
    private final Set<View> dumpedViews = Collections.newSetFromMap(new WeakHashMap<View, Boolean>());
    private final Map<View, String> lastDrawState = Collections.synchronizedMap(new WeakHashMap<View, String>());
    private final Set<View> blurApplied = Collections.newSetFromMap(new WeakHashMap<View, Boolean>());
    private final Set<View> layoutWatched = Collections.newSetFromMap(new WeakHashMap<View, Boolean>());
    private final Set<View> layoutLogged = Collections.newSetFromMap(new WeakHashMap<View, Boolean>());
    private final Set<String> blurErrors = Collections.synchronizedSet(new HashSet<String>());
    // Native compositor blur is owned only by index-0 children of *_effectview.
    // The small index-0 child inside each Samsung shortcut effect container.
    private final Map<View, android.graphics.drawable.Drawable> effectChildBlurDrawables =
            Collections.synchronizedMap(new WeakHashMap<View, android.graphics.drawable.Drawable>());
    private final Set<android.graphics.drawable.Drawable> trackedShortcutBlurDrawables =
            Collections.synchronizedSet(Collections.newSetFromMap(
                    new IdentityHashMap<android.graphics.drawable.Drawable, Boolean>()));
    private final Set<View> effectChildLayoutListeners =
            Collections.newSetFromMap(new WeakHashMap<View, Boolean>());
    // Emit a compact diagnostic only when the native blur surface state changes.
    private final Map<View, String> lastEffectSurfaceState =
            Collections.synchronizedMap(new WeakHashMap<View, String>());
    // BackgroundBlurDrawable exposes no readable tint field on this One UI build.
    // Remember the last successful native setColor() call per drawable instance.
    private final Map<android.graphics.drawable.Drawable, Integer> observedShortcutBlurColors =
            Collections.synchronizedMap(new IdentityHashMap<android.graphics.drawable.Drawable, Integer>());
    // Prevent duplicate one-frame recovery callbacks during a visibility transition.
    private final Set<View> pendingEffectBlurResync =
            Collections.newSetFromMap(new WeakHashMap<View, Boolean>());
    private volatile Field shortcutCirclePaintField;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam p) {
        if (!"com.android.systemui".equals(p.packageName)) return;

        // Experimental branch: observe native blur registration and dispatch.
        // These hooks are diagnostic-only; they do not mutate blur state.
        hookBlurAggregator();
        hookBlurRegionDispatch();
        hookBackgroundBlurDrawableLifecycle();

        // Keep Samsung lockscreen view hooks narrowly scoped.
        hookKeyguardTargets(p.classLoader);
    }



    /*
     * Experimental no-background mode.
     * Remove only the background drawable from Samsung's two lockscreen
     * shortcut surfaces and their effect containers. Keep image content,
     * foreground/ripple, layout, visibility and click behavior untouched.
     */
    private boolean isShortcutSurface(View v) {
        String id = viewId(v);
        return "start_button".equals(id) || "end_button".equals(id)
                || "start_button_effectview".equals(id)
                || "end_button_effectview".equals(id);
    }

    private void clearShortcutBackground(View v, String source) {
        if (v == null || !isShortcutSurface(v)) return;
        try {
            android.graphics.drawable.Drawable bg = v.getBackground();
            if (bg != null) {
                String old = bg.getClass().getName();
                v.setBackground(null);
                v.invalidate();
                log("NO_BG_CLEARED id=" + viewId(v) + " class="
                        + v.getClass().getName() + " oldBackground=" + old
                        + " source=" + source);
            }
        } catch (Throwable t) {
            log("NO_BG_CLEAR_FAILED id=" + viewId(v) + " source=" + source
                    + " error=" + t.getClass().getSimpleName() + ":" + t.getMessage());
        }
    }

    private void hookRemoveShortcutBackground() {
        try {
            XposedBridge.hookAllMethods(View.class, "setBackground", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam q) {
                    if (q.thisObject instanceof View)
                        clearShortcutBackground((View) q.thisObject, "setBackground");
                }
            });
            XposedBridge.hookAllMethods(View.class, "setBackgroundResource", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam q) {
                    if (q.thisObject instanceof View)
                        clearShortcutBackground((View) q.thisObject, "setBackgroundResource");
                }
            });
            XposedBridge.hookAllMethods(View.class, "onAttachedToWindow", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam q) {
                    if (q.thisObject instanceof View)
                        clearShortcutBackground((View) q.thisObject, "attached");
                }
            });
            XposedBridge.hookAllMethods(View.class, "onDetachedFromWindow", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam q) {
                    // No drawable is installed by this module, so nothing to restore.
                }
            });
            log("No-background hooks installed for shortcut surfaces");
        } catch (Throwable t) {
            log("NO_BG_HOOK_FAILED " + t);
        }
    }

    /*
     * Narrow Samsung Keyguard-only discovery. No global View hooks, drawing
     * hooks, SurfaceControl hooks, or Quick Settings instrumentation.
     */
    /*
     * Diagnostic-only Samsung Keyguard probe. No FaceWidget, global View,
     * draw, ViewRootImpl, SurfaceControl, or blur-setter hooks are installed.
     */
    private void hookKeyguardTargets(ClassLoader loader) {
        // Narrow lifecycle hooks are filtered to the two Samsung effect containers.
        hookShortcutVisibleLifecycle();
        hookShortcutEffectViewAlpha();
        hookBottomAreaVisibilityTransitions(loader);
        try {
            Class<?> areaClass = XposedHelpers.findClass(SEC_AREA, loader);
            for (String methodName : new String[]{"onAttachedToWindow", "onFinishInflate", "onConfigurationChanged"}) {
                try {
                    XposedBridge.hookAllMethods(areaClass, methodName, new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam q) {
                            View area = (View) q.thisObject;
                            log("KEYGUARD_AREA event=" + methodName
                                    + " size=" + area.getWidth() + "x" + area.getHeight()
                                    + " attached=" + area.isAttachedToWindow()
                                    + " shown=" + area.isShown());
                            watchLayoutTree(area, "keyguard");
                        }
                    });
                } catch (Throwable t) {
                    log("KEYGUARD_AREA_HOOK_FAILED method=" + methodName + " error=" + t);
                }
            }
            log("Diagnostic hooks installed on KeyguardSecBottomAreaView only");
        } catch (Throwable t) {
            log("KEYGUARD_SHORTCUT_CLASS_FAILED " + t);
        }

        try {
            Class<?> affordance = XposedHelpers.findClass(
                    "com.android.systemui.statusbar.KeyguardSecAffordanceView", loader);
            hookAffordanceState(affordance);
            hookAffordanceDraw(affordance);
            hookAffordanceMutators(affordance);
            log("SHORTCUT_AFFORDANCE_CLASS_FOUND " + affordance.getName());
        } catch (Throwable t) {
            log("SHORTCUT_AFFORDANCE_CLASS_NOT_FOUND " + t);
        }
    }

    private void hookAffordanceState(Class<?> affordance) {
        for (Method method : affordance.getDeclaredMethods()) {
            final String name = method.getName();
            if (!"onTouchEvent".equals(name) && !"drawableStateChanged".equals(name)
                    && !"performClick".equals(name)) continue;
            try {
                XposedBridge.hookMethod(method, new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam q) {
                        if (q.getThrowable() != null) {
                            log("SHORTCUT_STATE_ERROR method=" + name
                                    + " error=" + q.getThrowable());
                            return;
                        }
                        if ("onTouchEvent".equals(name) && q.args != null
                                && q.args.length > 0
                                && q.args[0] instanceof android.view.MotionEvent
                                && ((android.view.MotionEvent) q.args[0]).getActionMasked()
                                == android.view.MotionEvent.ACTION_MOVE) return;
                        View view = (View) q.thisObject;
                        if (!isShortcutButtonId(viewId(view))) return;
                        suppressShortcutCirclePaint(view, "state:" + name);
                        syncEffectBlurForButton(view, "state:" + name);
                    }
                });
            } catch (Throwable t) {
                log("SHORTCUT_STATE_HOOK_FAILED method=" + name + " error=" + t);
            }
        }
    }

    /*
     * Keep Samsung's stock shortcut circle paint transparent while this
     * module is active. Do not restore its alpha after onDraw: Samsung can
     * redraw the opaque circle again during pressed/animation state changes.
     */
    private void suppressShortcutCirclePaint(View shortcut, String source) {
        if (shortcut == null || !isShortcutButtonId(viewId(shortcut))) return;
        try {
            Field field = shortcutCirclePaintField;
            if (field == null) {
                synchronized (this) {
                    field = shortcutCirclePaintField;
                    if (field == null) {
                        field = findField(shortcut.getClass(), "mBackgroundCirclePaint");
                        if (field != null) shortcutCirclePaintField = field;
                    }
                }
            }
            if (field == null) return;
            field.setAccessible(true);
            Object value = field.get(shortcut);
            if (value instanceof android.graphics.Paint) {
                android.graphics.Paint paint = (android.graphics.Paint) value;
                int previous = paint.getAlpha();
                if (previous != 0) {
                    paint.setAlpha(0);
                    log("PAINT_ALPHA_LOCKED id=" + viewId(shortcut)
                            + " previousAlpha=" + previous + " alpha=0 source=" + source);
                }
            }
        } catch (Throwable t) {
            log("PAINT_ALPHA_LOCK_FAILED id=" + viewId(shortcut)
                    + " source=" + source + " error=" + t);
        }
    }

    private void hookAffordanceDraw(Class<?> affordance) {
        try {
            for (Method method : affordance.getDeclaredMethods()) {
                if (!"onDraw".equals(method.getName())
                        || method.getParameterTypes().length != 1
                        || method.getParameterTypes()[0] != android.graphics.Canvas.class) continue;
                XposedBridge.hookMethod(method, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam q) {
                        View view = (View) q.thisObject;
                        if (isShortcutButtonId(viewId(view)))
                            suppressShortcutCirclePaint(view, "before-onDraw");
                    }
                    @Override protected void afterHookedMethod(MethodHookParam q) {
                        View view = (View) q.thisObject;
                        if (isShortcutButtonId(viewId(view)))
                            suppressShortcutCirclePaint(view, "after-onDraw");
                    }
                });
            }
        } catch (Throwable t) {
            log("AFFORDANCE_ON_DRAW_HOOK_FAILED " + t);
        }
    }

        /*
     * Reapply the transparent stock circle and native blur after Samsung
     * changes shortcut state. Drawing itself is handled by the dedicated onDraw hook.
     */
    private void hookAffordanceMutators(Class<?> affordance) {
        for (Method method : affordance.getDeclaredMethods()) {
            final String name = method.getName();
            String lower = name.toLowerCase(Locale.ROOT);
            if (!(lower.contains("circle") || lower.contains("background")
                    || lower.contains("blur") || lower.contains("radius")
                    )) continue;
            if ("ondraw".equals(lower)) continue;
            try {
                method.setAccessible(true);
                XposedBridge.hookMethod(method, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam q) {
                        if (!(q.thisObject instanceof View)) return;
                        View view = (View) q.thisObject;
                        if (!isShortcutButtonId(viewId(view))) return;
                        if ("resetBlurRectangleView".equals(name) || "updateBgBlur".equals(name))
                            invalidateShortcutBlurColor(view);
                        if ("resetBlurRectangleView".equals(name))
                            logEffectResetSnapshot(view, "BEFORE_ORIGINAL", name);
                    }
                    @Override protected void afterHookedMethod(MethodHookParam q) {
                        if (!(q.thisObject instanceof View)) return;
                        View view = (View) q.thisObject;
                        if (!isShortcutButtonId(viewId(view))) return;
                        String lowerName = name.toLowerCase(Locale.ROOT);
                        if (lowerName.contains("circle") || lowerName.contains("color")) {
                            log("SHORTCUT_CIRCLE_MUTATION method=" + name
                                    + " id=" + viewId(view)
                                    + " args=" + Arrays.toString(q.args)
                                    + " circleState=" + affordanceStateSnapshot(view)
                                    + " caller=" + mutationCallerStack());
                        }
                        if ("resetBlurRectangleView".equals(name)) {
                            logEffectResetSnapshot(view,
                                    q.getThrowable() == null ? "AFTER_ORIGINAL" : "ORIGINAL_THROW",
                                    name);
                        }
                        if (q.getThrowable() != null) return;
                        suppressShortcutCirclePaint(view, "mutator:" + name);
                        syncEffectBlurForButton(view, "mutator:" + name);
                        if ("resetBlurRectangleView".equals(name))
                            logEffectResetSnapshot(view, "AFTER_MODULE_SYNC", name);
                    }
                });
            } catch (Throwable t) {
                log("AFFORDANCE_METHOD_HOOK_FAILED method=" + signatureSafe(method)
                        + " error=" + t.getClass().getSimpleName() + ":" + t.getMessage());
            }
        }
    }

        private String signatureSafe(Method method) {
        try { return method.toGenericString(); }
        catch (Throwable ignored) { return method.getName(); }
    }

    private String affordanceStateSnapshot(View view) {
        StringBuilder out = new StringBuilder();
        String[] names = {"mIsDrawBackgroundCircle", "mBlurPanelRadius",
                "mIsBlurBgApplied", "mDrawBackgroundColor", "mMaxBackgroundAlpha"};
        for (String name : names) {
            Field field = findField(view.getClass(), name);
            if (field == null) continue;
            try {
                field.setAccessible(true);
                if (out.length() > 0) out.append(",");
                out.append(name).append("=").append(probeValue(field.get(view)));
            } catch (Throwable t) {
                if (out.length() > 0) out.append(",");
                out.append(name).append("=<").append(t.getClass().getSimpleName()).append(">");
            }
        }
        for (String name : new String[]{"mBackgroundCirclePaint", "mForegroundCirclePaint",
                "mTaskOnCirclePaint"}) {
            Field field = findField(view.getClass(), name);
            if (field == null) continue;
            try {
                field.setAccessible(true);
                Object value = field.get(view);
                if (out.length() > 0) out.append(",");
                out.append(name).append("=").append(probeValue(value));
            } catch (Throwable t) {
                if (out.length() > 0) out.append(",");
                out.append(name).append("=<").append(t.getClass().getSimpleName()).append(">");
            }
        }
        return out.toString();
    }

    private boolean isShortcutButtonId(String id) {
        return "start_button".equals(id) || "end_button".equals(id);
    }

    private boolean isShortcutProbeId(String id) {
        return isShortcutButtonId(id) || isShortcutEffectId(id)
                || "left_shortcut_area".equals(id) || "right_shortcut_area".equals(id)
                || "keyguard_bottom_shortcut_area".equals(id);
    }

    private void logLayoutSnapshot(View view, String source) {
        String id = viewId(view);
        log("SHORTCUT_LAYOUT source=" + source
                + " class=" + view.getClass().getName()
                + " id=" + id
                + " size=" + view.getWidth() + "x" + view.getHeight()
                + " visibility=" + view.getVisibility()
                + " alpha=" + view.getAlpha()
                + " attached=" + view.isAttachedToWindow()
                + " shown=" + view.isShown()
                + " hardware=" + view.isHardwareAccelerated()
                + " childCount=" + (view instanceof ViewGroup
                    ? ((ViewGroup) view).getChildCount() : -1)
                + " background=" + drawableInfo(view.getBackground())
                + " foreground=" + drawableInfo(view.getForeground())
                + " clipToOutline=" + view.getClipToOutline()
                + " outlineProvider=" + (view.getOutlineProvider() == null ? "null"
                    : view.getOutlineProvider().getClass().getName())
                + " globalRect=" + globalRect(view));

        if (isShortcutEffectId(id)) {
            dumpTree(view, "EFFECTVIEW_CHILDREN_" + id);
        } else if (isShortcutButtonId(id)) {
            probeAffordanceFields(view);
        }

        if ((isShortcutEffectId(id) || isShortcutButtonId(id))
                && view.getParent() instanceof View
                && dumpedViews.add((View) view.getParent())) {
            dumpTree((View) view.getParent(), "SHORTCUT_PARENT_SIBLINGS_" + id);
        }
    }

    private void probeAffordanceFields(View view) {
        Class<?> type = view.getClass();
        while (type != null && type != View.class && type != Object.class) {
            for (Field field : type.getDeclaredFields()) {
                Class<?> fieldType = field.getType();
                String fieldName = field.getName().toLowerCase(Locale.ROOT);
                boolean interestingType =
                        android.graphics.drawable.Drawable.class.isAssignableFrom(fieldType)
                        || View.class.isAssignableFrom(fieldType)
                        || android.graphics.Paint.class.isAssignableFrom(fieldType)
                        || android.graphics.Rect.class.isAssignableFrom(fieldType)
                        || android.graphics.RectF.class.isAssignableFrom(fieldType);
                boolean interestingName = fieldName.contains("circle")
                        || fieldName.contains("background") || fieldName.contains("blur")
                        || fieldName.contains("effect") || fieldName.contains("paint")
                        || fieldName.contains("radius") || fieldName.contains("drawable")
                        || fieldName.contains("icon") || fieldName.contains("image");
                if (!interestingType && !interestingName) continue;
                try {
                    field.setAccessible(true);
                    Object value = field.get(view);
                    log("SHORTCUT_FIELD owner=" + type.getName()
                            + " name=" + field.getName()
                            + " type=" + fieldType.getName()
                            + " value=" + probeValue(value));
                } catch (Throwable t) {
                    log("SHORTCUT_FIELD_ERROR owner=" + type.getName()
                            + " name=" + field.getName()
                            + " error=" + t.getClass().getSimpleName()
                            + ":" + t.getMessage());
                }
            }
            type = type.getSuperclass();
        }
    }

    private String probeValue(Object value) {
        if (value == null) return "null";
        if (value instanceof View) {
            View v = (View) value;
            return v.getClass().getName() + "(id=" + viewId(v)
                    + ",size=" + v.getWidth() + "x" + v.getHeight()
                    + ",attached=" + v.isAttachedToWindow() + ")";
        }
        if (value instanceof android.graphics.drawable.Drawable) {
            return drawableInfo((android.graphics.drawable.Drawable) value);
        }
        if (value instanceof android.graphics.Paint) {
            android.graphics.Paint p = (android.graphics.Paint) value;
            return "Paint(color=0x" + Integer.toHexString(p.getColor())
                    + ",alpha=" + p.getAlpha() + ",style=" + p.getStyle()
                    + ",strokeWidth=" + p.getStrokeWidth() + ")";
        }
        if (value instanceof android.graphics.Rect)
            return ((android.graphics.Rect) value).toShortString();
        if (value instanceof android.graphics.RectF)
            return ((android.graphics.RectF) value).toString();
        if (value instanceof Number || value instanceof Boolean || value instanceof CharSequence
                || value.getClass().isEnum()) return String.valueOf(value);
        return value.getClass().getName() + "@"
                + Integer.toHexString(System.identityHashCode(value));
    }

    /*
     * Observe only the concrete Samsung Keyguard view trees discovered above.
     * Log each view once, after it receives non-zero laid-out dimensions.
     */
    private void watchFaceWidgetViews(Object wrapper, Object[] args) {
        if (wrapper != null) {
            for (String name : new String[]{"mClockContainer", "mFaceWidgetContainer",
                    "mContentsContainerList"}) {
                try {
                    Field field = findField(wrapper.getClass(), name);
                    if (field == null) continue;
                    field.setAccessible(true);
                    watchValue(field.get(wrapper), "facewidget-" + name);
                } catch (Throwable t) {
                    log("LAYOUT_PROBE_FIELD_FAILED field=" + name + " error=" + t);
                }
            }
        }
        if (args != null) {
            for (int i = 0; i < args.length; i++)
                watchValue(args[i], "facewidget-arg" + i);
        }
    }

    private void watchValue(Object value, String source) {
        if (value instanceof View) {
            watchLayoutTree((View) value, source);
        } else if (value instanceof Iterable) {
            for (Object item : (Iterable<?>) value) watchValue(item, source + "-item");
        }
    }

    private void watchLayoutTree(View root, String source) {
        if (root == null) return;
        if (layoutWatched.add(root)) {
            root.addOnLayoutChangeListener((v, left, top, right, bottom,
                    oldLeft, oldTop, oldRight, oldBottom) -> {
                if (v.getWidth() <= 0 || v.getHeight() <= 0 || !v.isAttachedToWindow()) return;
                String id = viewId(v);
                if (isShortcutEffectId(id))
                    syncEffectChildBlur(v, "layout:" + source);
                else if (v.getParent() instanceof View
                        && isShortcutEffectId(viewId((View) v.getParent())))
                    syncEffectChildBlur((View) v.getParent(), "child-layout:" + source);
            });
        }
        if (isShortcutEffectId(viewId(root)))
            syncEffectChildBlur(root, "tree:" + source);
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++)
                watchLayoutTree(group.getChildAt(i), source);
        }
    }

        private void syncEffectBlurForButton(View button, String source) {
        if (button == null || !isShortcutButtonId(viewId(button))) return;
        try {
            String effectId = "start_button".equals(viewId(button))
                    ? "start_button_effectview" : "end_button_effectview";
            View root = button.getRootView();
            View host = findViewByIdName(root, effectId);
            if (host != null) syncEffectChildBlur(host, source);
            else log("EFFECT_BLUR_HOST_NOT_FOUND button=" + viewId(button)
                    + " expected=" + effectId + " source=" + source);
        } catch (Throwable t) {
            log("EFFECT_BLUR_LOOKUP_FAILED button=" + viewId(button)
                    + " source=" + source + " error=" + t);
        }
    }

    private View findViewByIdName(View root, String wanted) {
        if (root == null) return null;
        if (wanted.equals(viewId(root))) return root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findViewByIdName(group.getChildAt(i), wanted);
                if (found != null) return found;
            }
        }
        return null;
    }

    /*
     * Low-volume reset diagnostics. These snapshots are intentionally limited
     * to resetBlurRectangleView so ordinary shortcut state changes stay quiet.
     */
    private void logEffectResetSnapshot(View button, String phase, String method) {
        try {
            String effectId = "start_button".equals(viewId(button))
                    ? "start_button_effectview" : "end_button_effectview";
            View root = button.getRootView();
            View host = findViewByIdName(root, effectId);
            View target = host instanceof ViewGroup && ((ViewGroup) host).getChildCount() > 0
                    ? ((ViewGroup) host).getChildAt(0) : null;
            android.graphics.drawable.Drawable d = target == null ? null : target.getBackground();
            int[] xy = new int[2];
            if (target != null) target.getLocationOnScreen(xy);
            String parent = target == null || target.getParent() == null ? "null"
                    : target.getParent().getClass().getSimpleName() + "@"
                    + Integer.toHexString(System.identityHashCode(target.getParent()));
            String windowToken = target != null && target.getWindowToken() != null
                    ? "present" : "null";
            String radiusField = readBlurRadiusField(d);
            log("EFFECT_BLUR_RESET phase=" + phase + " method=" + method
                    + " host=" + effectId
                    + " child@" + (target == null ? "null" :
                        Integer.toHexString(System.identityHashCode(target)))
                    + " size=" + (target == null ? "0x0" :
                        target.getWidth() + "x" + target.getHeight())
                    + " pos=" + (target == null ? "n/a" :
                        target.getLeft() + "," + target.getTop() + ","
                        + target.getRight() + "," + target.getBottom())
                    + " screen=" + (target == null ? "n/a" : xy[0] + "," + xy[1])
                    + " bounds=" + (d == null ? "null" : d.getBounds())
                    + " radiusField=" + radiusField
                    + " colorField=" + readBlurColorField(d)
                    + " drawable=" + (d == null ? "null" : d.getClass().getSimpleName()
                        + "@" + Integer.toHexString(System.identityHashCode(d)))
                    + " drawableAlpha=" + (d == null ? -1 : d.getAlpha())
                    + " hostAlpha=" + (host == null ? -1f : host.getAlpha())
                    + " childViewAlpha=" + (target == null ? -1f : target.getAlpha())
                    + " drawableVisible=" + (d == null ? "n/a" : d.isVisible())
                    + " attached=" + (target != null && target.isAttachedToWindow())
                    + " shown=" + (target != null && target.isShown())
                    + " visibility=" + (target == null ? -1 : target.getVisibility())
                    + " windowVisibility=" + (target == null ? -1 : target.getWindowVisibility())
                    + " windowFocus=" + (target != null && target.hasWindowFocus())
                    + " windowToken=" + windowToken + " parent=" + parent);
        } catch (Throwable t) {
            log("EFFECT_BLUR_RESET_SNAPSHOT_FAILED phase=" + phase
                    + " method=" + method + " error=" + t.getClass().getSimpleName());
        }
    }

    private String readBlurRadiusField(android.graphics.drawable.Drawable drawable) {
        if (drawable == null) return "no-drawable";
        for (Class<?> c = drawable.getClass(); c != null; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                String n = f.getName().toLowerCase(Locale.ROOT);
                if (Modifier.isStatic(f.getModifiers()) || !n.contains("blur")
                        || !n.contains("radius")
                        || !(f.getType() == int.class || f.getType() == float.class
                        || f.getType() == long.class || f.getType() == double.class)) continue;
                try {
                    f.setAccessible(true);
                    return f.getName() + "=" + String.valueOf(f.get(drawable));
                } catch (Throwable ignored) {
                    return f.getName() + "=inaccessible";
                }
            }
        }
        return "unavailable";
    }

    private String readBlurColorField(android.graphics.drawable.Drawable drawable) {
        if (drawable == null) return "no-drawable";
        for (Class<?> c = drawable.getClass(); c != null; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                String n = f.getName().toLowerCase(Locale.ROOT);
                if (Modifier.isStatic(f.getModifiers())
                        || !(n.contains("color") || n.contains("tint"))
                        || !(f.getType() == int.class || f.getType() == long.class)) continue;
                try {
                    f.setAccessible(true);
                    Object value = f.get(drawable);
                    if (value instanceof Integer)
                        return f.getName() + "=0x" + Integer.toHexString((Integer) value);
                    return f.getName() + "=" + String.valueOf(value);
                } catch (Throwable ignored) {
                    return f.getName() + "=inaccessible";
                }
            }
        }
        return "unavailable";
    }

    private void logEffectResetSnapshotForTarget(View host, View target,
            android.graphics.drawable.Drawable drawable, String phase, String source) {
        try {
            int[] xy = new int[2];
            target.getLocationOnScreen(xy);
            Object parent = target.getParent();
            String buttonId = "start_button_effectview".equals(viewId(host))
                    ? "start_button" : "end_button";
            View button = host == null ? null
                    : findViewByIdName(host.getRootView(), buttonId);
            log("EFFECT_BLUR_SURFACE phase=" + phase + " source=" + source
                    + " host=" + viewId(host)
                    + " child@" + Integer.toHexString(System.identityHashCode(target))
                    + " size=" + target.getWidth() + "x" + target.getHeight()
                    + " pos=" + target.getLeft() + "," + target.getTop() + ","
                    + target.getRight() + "," + target.getBottom()
                    + " screen=" + xy[0] + "," + xy[1]
                     + " buttonAlpha=" + (button == null ? -1f : button.getAlpha())
                    + " bounds=" + drawable.getBounds()
                    + " radiusField=" + readBlurRadiusField(drawable)
                    + " colorField=" + readBlurColorField(drawable)
                    + " alpha=" + drawable.getAlpha()
                    + " drawableVisible=" + drawable.isVisible()
                    + " attached=" + target.isAttachedToWindow()
                    + " shown=" + target.isShown()
                    + " visibility=" + target.getVisibility()
                    + " windowVisibility=" + target.getWindowVisibility()
                    + " windowFocus=" + target.hasWindowFocus()
                    + " windowToken=" + (target.getWindowToken() == null ? "null" : "present")
                    + " parent=" + (parent == null ? "null" :
                        parent.getClass().getSimpleName() + "@"
                        + Integer.toHexString(System.identityHashCode(parent))));
        } catch (Throwable t) {
            log("EFFECT_BLUR_SURFACE_FAILED phase=" + phase
                    + " error=" + t.getClass().getSimpleName());
        }
    }

    private void logBlurSetterResult(String setter, android.graphics.drawable.Drawable drawable,
            boolean success, String detail) {
        log("EFFECT_BLUR_SETTER setter=" + setter + " result=" + (success ? "OK" : "FAILED")
                + " radiusField=" + readBlurRadiusField(drawable)
                + (detail == null ? "" : " detail=" + detail));
    }

    /*
     * Attach native compositor blur only to child index 0 of Samsung's
     * existing *_effectview. This leaves KeyguardSecAffordanceView's icon
     * rendering untouched. Existing non-null backgrounds are preserved.
     */
    private void syncEffectChildBlur(View host, String source) {
        if (host == null || !isShortcutEffectId(viewId(host))
                || !(host instanceof ViewGroup)) return;
        if (!host.isAttachedToWindow() || host.getVisibility() != View.VISIBLE) return;
        ViewGroup group = (ViewGroup) host;
        if (group.getChildCount() == 0) {
            log("EFFECT_BLUR_NO_CHILD host=" + viewId(host) + " source=" + source);
            return;
        }
        View target = group.getChildAt(0);
        if (target == null || target.getWidth() <= 0 || target.getHeight() <= 0
                || !target.isAttachedToWindow()) return;

        if (effectChildLayoutListeners.add(target)) {
            target.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                if (v.getWidth() > 0 && v.getHeight() > 0 && v.isAttachedToWindow())
                    syncEffectChildBlur(host, "child-layout");
            });
        }

        try {
            android.graphics.drawable.Drawable drawable;
            synchronized (effectChildBlurDrawables) {
                drawable = effectChildBlurDrawables.get(target);
            }
            android.graphics.drawable.Drawable current = target.getBackground();
            String bgName = current == null ? "null" : current.getClass().getName();
            String state = "host=" + viewId(host)
                    + " child@" + Integer.toHexString(System.identityHashCode(target))
                    + " size=" + target.getWidth() + "x" + target.getHeight()
                    + " attached=" + target.isAttachedToWindow()
                    + " shown=" + target.isShown()
                    + " visibility=" + target.getVisibility()
                    + " background=" + bgName
                    + " background@" + (current == null ? "0" :
                        Integer.toHexString(System.identityHashCode(current)))
                    + " expectedBlur@" + (drawable == null ? "none" :
                        Integer.toHexString(System.identityHashCode(drawable)))
                    + " source=" + source;
            String previousState;
            synchronized (lastEffectSurfaceState) {
                previousState = lastEffectSurfaceState.put(target, state);
            }
            if (!state.equals(previousState))
                log("EFFECT_BLUR_STATE " + state);
            if (drawable == null) {
                if (current != null) {
                    log("EFFECT_BLUR_PRESERVE_BACKGROUND host=" + viewId(host)
                            + " childClass=" + target.getClass().getName()
                            + " background=" + current.getClass().getName()
                            + " source=" + source);
                    return;
                }
                Method rootGetter = null;
                for (Class<?> c = target.getClass(); c != null && rootGetter == null;
                        c = c.getSuperclass()) {
                    try { rootGetter = c.getDeclaredMethod("getViewRootImpl"); }
                    catch (NoSuchMethodException ignored) { }
                }
                if (rootGetter == null)
                    throw new NoSuchMethodException("View#getViewRootImpl");
                rootGetter.setAccessible(true);
                Object rootImpl = rootGetter.invoke(target);
                if (rootImpl == null) throw new IllegalStateException("ViewRootImpl is null");
                Method factory = rootImpl.getClass().getDeclaredMethod("createBackgroundBlurDrawable");
                factory.setAccessible(true);
                Object created = factory.invoke(rootImpl);
                if (!(created instanceof android.graphics.drawable.Drawable))
                    throw new IllegalStateException("BackgroundBlurDrawable unavailable");
                drawable = (android.graphics.drawable.Drawable) created;
                synchronized (effectChildBlurDrawables) {
                    effectChildBlurDrawables.put(target, drawable);
                }
                trackedShortcutBlurDrawables.add(drawable);
                log("EFFECT_BLUR_CREATED host=" + viewId(host)
                        + " childIndex=0 child=" + target.getClass().getName());
            }

            trackedShortcutBlurDrawables.add(drawable);
            Class<?> type = drawable.getClass();
            boolean resetDiagnostic = source != null
                    && (source.contains("resetBlurRectangleView") || source.contains("updateBgBlur"));
            if (resetDiagnostic) logEffectResetSnapshotForTarget(host, target, drawable,
                    "BEFORE_SETTERS", source);
            final float desiredCorner = 75f;
            if (!blurRadiusMatches(drawable, EFFECT_CHILD_BLUR_RADIUS_PX)) {
                try {
                    Method radius = type.getDeclaredMethod("setBlurRadius", int.class);
                    radius.setAccessible(true);
                    radius.invoke(drawable, EFFECT_CHILD_BLUR_RADIUS_PX);
                    if (resetDiagnostic) logBlurSetterResult("setBlurRadius(80)", drawable, true,
                            "updated; void return ignored");
                } catch (Throwable t) {
                    if (resetDiagnostic) logBlurSetterResult("setBlurRadius(80)", drawable, false,
                            t.getClass().getSimpleName());
                    throw new RuntimeException(t);
                }
            } else if (resetDiagnostic) {
                logBlurSetterResult("setBlurRadius(80)", drawable, true, "skipped-already-matching");
            }
            if (!cornerRadiusMatches(drawable, desiredCorner)) {
                try {
                    Method corner = type.getDeclaredMethod("setCornerRadius", float.class);
                    corner.setAccessible(true);
                    corner.invoke(drawable, desiredCorner);
                    if (resetDiagnostic) logBlurSetterResult("setCornerRadius(75)", drawable, true, null);
                } catch (Throwable t) {
                    if (resetDiagnostic) logBlurSetterResult("setCornerRadius(75)", drawable, false,
                            t.getClass().getSimpleName());
                    throw new RuntimeException(t);
                }
            } else if (resetDiagnostic) {
                logBlurSetterResult("setCornerRadius(75)", drawable, true, "skipped-already-matching");
            }
            if (!blurColorMatches(drawable, FIXED_SHORTCUT_TINT)) {
                try {
                    Method color = type.getDeclaredMethod("setColor", int.class);
                    color.setAccessible(true);
                    color.invoke(drawable, FIXED_SHORTCUT_TINT);
                    if (resetDiagnostic) logBlurSetterResult("setColor", drawable, true, null);
                } catch (Throwable t) {
                    if (resetDiagnostic) logBlurSetterResult("setColor", drawable, false,
                            t.getClass().getSimpleName());
                    throw new RuntimeException(t);
                }
            } else if (resetDiagnostic) {
                logBlurSetterResult("setColor", drawable, true, "skipped-already-matching");
            }
            // Preserve Samsung's animated drawable alpha and visibility.
            // resetBlurRectangleView / touch animators own these properties.
            if (resetDiagnostic) logEffectResetSnapshotForTarget(host, target, drawable,
                    "AFTER_SETTERS", source);

            if (target.getBackground() == null) {
                target.setBackground(drawable);
                log("EFFECT_BLUR_ATTACHED host=" + viewId(host)
                        + " childIndex=0 size=" + target.getWidth() + "x" + target.getHeight()
                        + " radius=" + EFFECT_CHILD_BLUR_RADIUS_PX
                        + " tint=0x" + Integer.toHexString(FIXED_SHORTCUT_TINT) + " source=" + source);
            } else if (target.getBackground() != drawable) {
                log("EFFECT_BLUR_REATTACH_SKIPPED host=" + viewId(host)
                        + " reason=background-replaced source=" + source);
                return;
            }
            target.invalidate();
        } catch (Throwable t) {
            log("EFFECT_BLUR_FAILED host=" + viewId(host)
                    + " source=" + source + " error=" + t);
        }
    }

    // Inspect the drawable's current native configuration before calling setters.
    // If a field cannot be inspected, the setter is used as a safe fallback.
    private boolean blurRadiusMatches(android.graphics.drawable.Drawable drawable, int wanted) {
        return numericFieldMatches(drawable, new String[]{"blur", "radius"}, wanted);
    }

    private boolean blurColorMatches(android.graphics.drawable.Drawable drawable, int wanted) {
        if (numericFieldMatches(drawable, new String[]{"color"}, wanted)
                || numericFieldMatches(drawable, new String[]{"tint"}, wanted)) return true;
        Integer observed = observedShortcutBlurColors.get(drawable);
        return observed != null && observed.intValue() == wanted;
    }

    private void invalidateShortcutBlurColor(View button) {
        if (button == null || !isShortcutButtonId(viewId(button))) return;
        try {
            String effectId = "start_button".equals(viewId(button))
                    ? "start_button_effectview" : "end_button_effectview";
            View host = findViewByIdName(button.getRootView(), effectId);
            if (!(host instanceof ViewGroup)) return;
            ViewGroup group = (ViewGroup) host;
            if (group.getChildCount() == 0) return;
            View target = group.getChildAt(0);
            android.graphics.drawable.Drawable drawable = target.getBackground();
            if (drawable != null) observedShortcutBlurColors.remove(drawable);
            synchronized (effectChildBlurDrawables) {
                android.graphics.drawable.Drawable tracked = effectChildBlurDrawables.get(target);
                if (tracked != null) observedShortcutBlurColors.remove(tracked);
            }
        } catch (Throwable t) {
            log("EFFECT_BLUR_TINT_CACHE_INVALIDATE_FAILED button=" + viewId(button)
                    + " error=" + t.getClass().getSimpleName());
        }
    }

    private boolean cornerRadiusMatches(android.graphics.drawable.Drawable drawable, float wanted) {
        if (drawable == null) return false;
        for (Class<?> c = drawable.getClass(); c != null; c = c.getSuperclass()) {
            for (Field field : c.getDeclaredFields()) {
                String n = field.getName().toLowerCase(Locale.ROOT);
                if (Modifier.isStatic(field.getModifiers())
                        || !(n.contains("corner") || n.contains("round"))) continue;
                try {
                    field.setAccessible(true);
                    Object value = field.get(drawable);
                    if (value instanceof Number
                            && Math.abs(((Number) value).floatValue() - wanted) < 0.01f) return true;
                    if (value instanceof float[]) {
                        float[] values = (float[]) value;
                        if (values.length >= 4) {
                            boolean match = true;
                            for (int i = 0; i < 4; i++)
                                match &= Math.abs(values[i] - wanted) < 0.01f;
                            if (match) return true;
                        }
                    }
                } catch (Throwable ignored) { }
            }
        }
        return false;
    }

    private boolean numericFieldMatches(android.graphics.drawable.Drawable drawable,
            String[] tokens, long wanted) {
        if (drawable == null) return false;
        for (Class<?> c = drawable.getClass(); c != null; c = c.getSuperclass()) {
            for (Field field : c.getDeclaredFields()) {
                String n = field.getName().toLowerCase(Locale.ROOT);
                boolean matches = true;
                for (String token : tokens) matches &= n.contains(token);
                if (!matches || Modifier.isStatic(field.getModifiers())
                        || !(field.getType() == int.class || field.getType() == long.class
                        || field.getType() == float.class || field.getType() == double.class)) continue;
                try {
                    field.setAccessible(true);
                    Object value = field.get(drawable);
                    if (value instanceof Number && ((Number) value).longValue() == wanted) return true;
                } catch (Throwable ignored) { }
            }
        }
        return false;
    }

    private void inspectBlurClasses(ClassLoader loader) {
        for (String name : BLUR_CLASSES) {
            try {
                Class<?> c = XposedHelpers.findClass(name, loader);
                inspectClass(c, "CLASS_API");
                if (CAPTURED.equals(name)) hookCapturedContainer(c);
                if (BINDER.equals(name)) hookCapturedBlurBinder(c);
            } catch (Throwable t) {
                log("CLASS_NOT_FOUND " + name + " error=" + t);
            }
        }
    }

    private void inspectClass(Class<?> c, String prefix) {
        if (!inspected.add(c.getName())) return;
        log(prefix + " " + c.getName() + " superclass=" +
                (c.getSuperclass() == null ? "null" : c.getSuperclass().getName()));
        for (Field f : c.getDeclaredFields()) {
            try {
                f.setAccessible(true);
                log("FIELD " + c.getName() + "#" + f.getName() + " type=" +
                        f.getType().getName() + " modifiers=" + Modifier.toString(f.getModifiers()));
            } catch (Throwable t) {
                log("FIELD_API_ERROR " + c.getName() + "#" + f.getName() + " " + t);
            }
        }
        for (Method m : c.getDeclaredMethods()) log("METHOD " + m.toGenericString());
        for (Constructor<?> k : c.getDeclaredConstructors()) log("CTOR " + k.toGenericString());
    }

    private void hookBottomArea(ClassLoader loader) {
        try {
            Class<?> c = XposedHelpers.findClass(AREA, loader);
            XposedBridge.hookAllMethods(c, "onAttachedToWindow", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam q) {
                    View v = (View) q.thisObject;
                    log("BOTTOM_AREA_ATTACHED size=" + v.getWidth() + "x" + v.getHeight());
                    dumpTree(v, "bottom-area");
                    dumpObjectFields(q.thisObject, "BOTTOM_AREA_FIELDS");
                }
            });
            XposedBridge.hookAllMethods(c, "onFinishInflate", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam q) {
                    dumpTree((View) q.thisObject, "bottom-area-inflated");
                }
            });
            log("Hooked KeyguardBottomAreaView lifecycle");
        } catch (Throwable t) {
            log("BOTTOM_AREA_HOOK_FAILED " + t);
        }
    }

    private void hookCapturedContainer(Class<?> c) {
        try {
            XposedBridge.hookAllConstructors(c, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam q) {
                    log("CAPTURED_BLUR_CONSTRUCTED " + c.getName());
                    dumpObjectFields(q.thisObject, "CAPTURED_FIELDS");
                    if (q.thisObject instanceof View) dumpTree((View) q.thisObject, "captured-blur");
                }
            });
            for (Method m : c.getDeclaredMethods()) {
                String n = m.getName().toLowerCase(Locale.ROOT);
                if (n.contains("blur") || n.contains("attach") || n.contains("base")) {
                    try {
                        XposedBridge.hookMethod(m, new XC_MethodHook() {
                            @Override protected void afterHookedMethod(MethodHookParam q) {
                                log("CAPTURED_CALL " + m.toGenericString() +
                                        " result=" + describe(q.getResult()));
                                dumpObjectFields(q.thisObject, "CAPTURED_AFTER_CALL");
                                if (q.getResult() instanceof View)
                                    dumpTree((View) q.getResult(), "captured-result");
                            }
                        });
                    } catch (Throwable t) {
                        log("CAPTURED_METHOD_HOOK_FAILED " + m.getName() + " " + t);
                    }
                }
            }
            log("Hooked CapturedBlurContainer constructors and blur methods");
        } catch (Throwable t) {
            log("CAPTURED_HOOK_FAILED " + t);
        }
    }

    private void hookFaceWidget(ClassLoader loader) {
        try {
            Class<?> c = XposedHelpers.findClass(FACE, loader);
            inspectClass(c, "FACEWIDGET_API");
            XposedBridge.hookAllMethods(c, "initPlugin", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam q) {
                    log("FACEWIDGET_INIT args=" + (q.args == null ? 0 : q.args.length));
                    dumpObjectFields(q.thisObject, "FACEWIDGET_FIELDS");
                    if (q.args != null) {
                        for (int i = 0; i < q.args.length; i++) {
                            Object arg = q.args[i];
                            log("FACEWIDGET_ARG index=" + i + " value=" + describe(arg));
                            if (arg instanceof View) dumpTree((View) arg, "facewidget-root-arg" + i);
                        }
                    }
                }
            });
            for (Method m : c.getDeclaredMethods()) {
                String n = m.getName().toLowerCase(Locale.ROOT);
                if (n.contains("facewidget") || n.contains("blur") || n.contains("attach")) {
                    try {
                        XposedBridge.hookMethod(m, new XC_MethodHook() {
                            @Override protected void afterHookedMethod(MethodHookParam q) {
                                log("FACEWIDGET_CALL " + m.toGenericString() +
                                        " result=" + describe(q.getResult()));
                                dumpObjectFields(q.thisObject, "FACEWIDGET_AFTER_CALL");
                                if (q.getResult() instanceof View)
                                    dumpTree((View) q.getResult(), "facewidget-result");
                            }
                        });
                    } catch (Throwable t) {
                        log("FACEWIDGET_METHOD_HOOK_FAILED " + m.getName() + " " + t);
                    }
                }
            }
            log("Hooked FaceWidgetContainerWrapper");
        } catch (Throwable t) {
            log("FACEWIDGET_HOOK_FAILED " + t);
        }
    }


    private void hookSecBottomArea(ClassLoader loader) {
        try {
            Class<?> c = XposedHelpers.findClass(SEC_AREA, loader);
            inspectClass(c, "SEC_BOTTOM_AREA_API");
            for (String method : new String[]{"onAttachedToWindow", "onFinishInflate", "onLayout", "setVisibility"}) {
                try {
                    XposedBridge.hookAllMethods(c, method, new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam q) {
                            View v = (View) q.thisObject;
                            log("SEC_BOTTOM_AREA event=" + method + " size=" + v.getWidth() + "x" + v.getHeight()
                                + " vis=" + v.getVisibility() + " alpha=" + v.getAlpha()
                                + " shown=" + v.isShown() + " parents=" + parentChain(v));
                            if ("onAttachedToWindow".equals(method) || "onLayout".equals(method))
                                dumpTree(v, "sec-bottom-area");
                        }
                    });
                } catch (Throwable t) {
                    log("SEC_BOTTOM_AREA_HOOK_FAILED " + method + " " + t);
                }
            }
            log("Hooked KeyguardSecBottomAreaView lifecycle");
        } catch (Throwable t) {
            log("SEC_BOTTOM_AREA_NOT_FOUND " + t);
        }
    }

    private void hookCapturedBlurBinder(Class<?> c) {
        try {
            inspectClass(c, "CAPTURED_BLUR_BINDER_API");
            XposedBridge.hookAllConstructors(c, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam q) {
                    log("BLUR_BINDER_CONSTRUCTED");
                    dumpObjectFields(q.thisObject, "BLUR_BINDER_FIELDS");
                }
            });
            for (Method m : c.getDeclaredMethods()) {
                String n = m.getName().toLowerCase(Locale.ROOT);
                if (n.contains("blur") || n.contains("bind") || n.contains("attach")) {
                    try {
                        XposedBridge.hookMethod(m, new XC_MethodHook() {
                            @Override protected void beforeHookedMethod(MethodHookParam q) {
                                log("BLUR_BINDER_BEFORE method=" + m.toGenericString()
                                    + " args=" + Arrays.toString(q.args));
                                dumpObjectFields(q.thisObject, "BLUR_BINDER_BEFORE_FIELDS");
                            }
                            @Override protected void afterHookedMethod(MethodHookParam q) {
                                log("BLUR_BINDER_AFTER method=" + m.toGenericString()
                                    + " result=" + describe(q.getResult()));
                                dumpObjectFields(q.thisObject, "BLUR_BINDER_AFTER_FIELDS");
                            }
                        });
                    } catch (Throwable t) {
                        log("BLUR_BINDER_METHOD_HOOK_FAILED " + m.getName() + " " + t);
                    }
                }
            }
            log("Hooked SecCapturedBlurContainerBinder methods");
        } catch (Throwable t) {
            log("BLUR_BINDER_HOOK_FAILED " + t);
        }
    }

    /*
     * Verify that the BackgroundBlurDrawable region is actually dispatched
     * from ViewRootImpl to SurfaceFlinger, and whether the system allows
     * cross-window blur at runtime.
     */
    private void hookBlurRegionDispatch() {
        try {
            Class<?> c = Class.forName("android.view.ViewRootImpl");
            boolean hooked = false;
            for (Method m : c.getDeclaredMethods()) {
                if (!"dispatchBlurRegionsEx".equals(m.getName())) continue;
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam q) {
                        Object regions = q.args != null && q.args.length > 0 ? q.args[0] : null;
                        int count = regions instanceof Object[] ? ((Object[]) regions).length : -1;
                        long frame = q.args != null && q.args.length > 1 && q.args[1] instanceof Number
                                ? ((Number) q.args[1]).longValue() : -1L;
                        log("BLUR_DISPATCH_ENTER thread=" + Thread.currentThread().getName()
                                + " root=" + q.thisObject.getClass().getName()
                                + " regionType=" + (regions == null ? "null" : regions.getClass().getName())
                                + " regionCount=" + count + " frameNumber=" + frame
                                + " args=" + (q.args == null ? 0 : q.args.length));
                        log("BLUR_REGIONS_EX_DISPATCH root=" + q.thisObject.getClass().getName()
                                + " regionType=" + (regions == null ? "null" : regions.getClass().getName())
                                + " regionCount=" + count + " frameNumber=" + frame
                                + " args=" + (q.args == null ? 0 : q.args.length));
                        try {
                            Field queue = findField(q.thisObject.getClass(), "mBlastBufferQueue");
                            if (queue != null) {
                                queue.setAccessible(true);
                                Object value = queue.get(q.thisObject);
                                log("BLUR_REGIONS_EX_BLAST_QUEUE present=" + (value != null)
                                        + " type=" + (value == null ? "null" : value.getClass().getName()));
                            } else {
                                log("BLUR_REGIONS_EX_BLAST_QUEUE_FIELD_NOT_FOUND");
                            }
                        } catch (Throwable t) {
                            log("BLUR_REGIONS_EX_BLAST_QUEUE_READ_FAILED " + t);
                        }
                    }
                    @Override protected void afterHookedMethod(MethodHookParam q) {
                        if (q.getThrowable() != null) {
                            log("BLUR_DISPATCH_EXIT status=THREW error=" + q.getThrowable());
                            log("BLUR_REGIONS_EX_DISPATCH_FAILED error=" + q.getThrowable());
                        } else {
                            log("BLUR_DISPATCH_EXIT status=RETURNED");
                        }
                    }
                });
                hooked = true;
                log("Hooked ViewRootImpl#" + m.toGenericString());
            }
            if (!hooked) log("BLUR_REGIONS_EX_DISPATCH_METHOD_NOT_FOUND");
        } catch (Throwable t) {
            log("BLUR_REGIONS_EX_DISPATCH_HOOK_FAILED " + t);
        }
    }


    /*
     * Trace the internal BackgroundBlurDrawable aggregator lifecycle. This tells us
     * whether the shortcut drawable is registered, whether PreDraw is installed,
     * and whether non-empty regions reach the RenderThread dispatch stage.
     */
    private void hookBlurAggregator() {
        final String name = "com.android.internal.graphics.drawable.BackgroundBlurDrawable$Aggregator";
        try {
            Class<?> c = Class.forName(name);
            inspectClass(c, "BLUR_AGGREGATOR_API");
            for (Method m : c.getDeclaredMethods()) {
                String n = m.getName();
                if (!("onBlurDrawableUpdated".equals(n)
                        || "registerPreDrawListener".equals(n)
                        || "getBlurRegionsCopyForRT".equals(n)
                        || "handleDispatchBlurTransactionLocked".equals(n))) continue;
                try {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam q) {
                            Object drawable = q.args != null && q.args.length > 0 ? q.args[0] : null;
                            String regionDetails = "";
                            if ("handleDispatchBlurTransactionLocked".equals(m.getName())
                                    && q.args != null && q.args.length > 1) {
                                regionDetails = describeBlurRegionArray(q.args[1]);
                            }
                            if (!"getBlurRegionsCopyForRT".equals(m.getName())) {
                                log("BLUR_AGGREGATOR_BEFORE method=" + m.getName()
                                        + " receiverId=" + System.identityHashCode(q.thisObject)
                                        + " args=" + Arrays.toString(q.args)
                                        + " state=" + blurAggregatorSnapshot(q.thisObject, drawable)
                                        + regionDetails);
                            }
                        }
                        @Override protected void afterHookedMethod(MethodHookParam q) {
                            Object drawable = q.args != null && q.args.length > 0 ? q.args[0] : null;
                            if ("onBlurDrawableUpdated".equals(m.getName()) || "hasRegions".equals(m.getName())) {
                                log("BLUR_AGGREGATOR_MEMBERSHIP method=" + m.getName()
                                        + " receiverId=" + System.identityHashCode(q.thisObject)
                                        + " state=" + blurAggregatorSnapshot(q.thisObject, drawable));
                            }
                            Object result = q.getResult();
                            String extra = "";
                            if (result instanceof Object[]) {
                                Object[] rows = (Object[]) result;
                                extra = " resultRows=" + rows.length;
                            } else if (result instanceof float[][]) {
                                float[][] rows = (float[][]) result;
                                extra = " resultRows=" + rows.length
                                        + " firstRowLength=" + (rows.length > 0 && rows[0] != null
                                        ? rows[0].length : -1);
                            } else if (result != null) {
                                extra = " result=" + result;
                            }
                            if (q.getThrowable() != null)
                                extra += " throwable=" + q.getThrowable();
                            if (!"getBlurRegionsCopyForRT".equals(m.getName())
                                    || q.getThrowable() != null
                                    || (result instanceof Object[] && ((Object[]) result).length != 0)) {
                                log("BLUR_AGGREGATOR_AFTER method=" + m.getName() + extra);
                            }
                            if ("onBlurDrawableUpdated".equals(m.getName())
                                    || "registerPreDrawListener".equals(m.getName())) {
                                dumpObjectFields(q.thisObject, "BLUR_AGGREGATOR_STATE");
                            }
                        }
                    });
                    log("Hooked BlurRegionAggregator#" + m.toGenericString());
                } catch (Throwable t) {
                    log("BLUR_AGGREGATOR_METHOD_HOOK_FAILED method=" + m.getName()
                            + " error=" + t);
                }
            }
        } catch (Throwable t) {
            log("BLUR_AGGREGATOR_CLASS_FAILED " + t);
        }
    }


    private String describeBlurRegionArray(Object value) {
        if (value == null) return " blurRegions=null";
        if (!value.getClass().isArray()) return " blurRegionsType=" + value.getClass().getName();
        int count = java.lang.reflect.Array.getLength(value);
        StringBuilder out = new StringBuilder(" blurRegionCount=").append(count);
        for (int i = 0; i < count && i < 8; i++) {
            Object region = java.lang.reflect.Array.get(value, i);
            if (region == null) {
                out.append(" [").append(i).append("]=null");
                continue;
            }
            out.append(" [").append(i).append("] ")
                    .append(region.getClass().getName()).append("{");
            boolean first = true;
            for (Class<?> k = region.getClass(); k != null && k != Object.class; k = k.getSuperclass()) {
                for (Field field : k.getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers())) continue;
                    try {
                        field.setAccessible(true);
                        Object fieldValue = field.get(region);
                        if (!first) out.append(", ");
                        first = false;
                        out.append(field.getName()).append("=");
                        if (fieldValue != null && fieldValue.getClass().isArray()) {
                            int length = java.lang.reflect.Array.getLength(fieldValue);
                            out.append(fieldValue.getClass().getComponentType().getSimpleName())
                                    .append("[length=").append(length).append("]");
                            if (length <= 16) out.append(Arrays.deepToString(new Object[]{fieldValue}));
                        } else {
                            out.append(String.valueOf(fieldValue));
                        }
                    } catch (Throwable t) {
                        if (!first) out.append(", ");
                        first = false;
                        out.append(field.getName()).append("=<")
                                .append(t.getClass().getSimpleName()).append(">");
                    }
                }
            }
            out.append("}");
        }
        return out.toString();
    }

    /*
     * Diagnostic only: observe compositor transaction APIs that accept blur
     * parameters. No transaction is modified by this hook.
     */
    private void hookSurfaceControlBlurTransaction() {
        try {
            Class<?> c = Class.forName("android.view.SurfaceControl$Transaction");
            boolean found = false;
            for (Method m : c.getDeclaredMethods()) {
                if (!m.getName().toLowerCase(Locale.ROOT).contains("blur")) continue;
                try {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam q) {
                            log("SURFACE_TRANSACTION_BLUR_BEFORE transactionId="
                                    + System.identityHashCode(q.thisObject)
                                    + " method=" + m.toGenericString()
                                    + " args=" + Arrays.deepToString(q.args));
                        }
                        @Override protected void afterHookedMethod(MethodHookParam q) {
                            String extra = q.getThrowable() == null ? "" :
                                    " throwable=" + q.getThrowable();
                            log("SURFACE_TRANSACTION_BLUR_AFTER transactionId="
                                    + System.identityHashCode(q.thisObject)
                                    + " method=" + m.getName()
                                    + " result=" + describe(q.getResult())
                                    + " resultTransactionId="
                                    + (q.getResult() instanceof android.view.SurfaceControl.Transaction
                                        ? System.identityHashCode(q.getResult()) : -1)
                                    + extra);
                        }
                    });
                    found = true;
                    log("Hooked SurfaceControl.Transaction#" + m.toGenericString());
                } catch (Throwable t) {
                    log("SURFACE_TRANSACTION_BLUR_HOOK_FAILED method=" + m.getName()
                            + " error=" + t);
                }
            }
            if (!found) log("SURFACE_TRANSACTION_BLUR_METHODS_NOT_FOUND");
        } catch (Throwable t) {
            log("SURFACE_TRANSACTION_BLUR_CLASS_FAILED " + t);
        }
    }

    /*
     * Trace whether transactions carrying Samsung blur regions are actually
     * submitted. Diagnostic only: this hook never changes transaction contents.
     */
    private void hookSurfaceControlTransactionApply() {
        try {
            Class<?> c = Class.forName("android.view.SurfaceControl$Transaction");
            int hooked = 0;
            for (Method m : c.getDeclaredMethods()) {
                if (!"apply".equals(m.getName())) continue;
                try {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam q) {
                            log("SURFACE_TRANSACTION_APPLY_BEFORE transactionId="
                                    + System.identityHashCode(q.thisObject)
                                    + " method=" + m.toGenericString()
                                    + " args=" + Arrays.deepToString(q.args));
                        }
                        @Override protected void afterHookedMethod(MethodHookParam q) {
                            log("SURFACE_TRANSACTION_APPLY_AFTER transactionId="
                                    + System.identityHashCode(q.thisObject)
                                    + " method=" + m.getName()
                                    + " result=" + describe(q.getResult())
                                    + (q.getThrowable() == null ? "" :
                                      " throwable=" + q.getThrowable()));
                        }
                    });
                    hooked++;
                    log("Hooked SurfaceControl.Transaction#" + m.toGenericString());
                } catch (Throwable t) {
                    log("SURFACE_TRANSACTION_APPLY_HOOK_FAILED method="
                            + m.toGenericString() + " error=" + t);
                }
            }
            if (hooked == 0) log("SURFACE_TRANSACTION_APPLY_METHODS_NOT_FOUND count=0");
        } catch (Throwable t) {
            log("SURFACE_TRANSACTION_APPLY_CLASS_FAILED " + t);
        }
    }

    private String blurAggregatorSnapshot(Object aggregator, Object drawable) {
        try {
            Field drawablesField = findField(aggregator.getClass(), "mDrawables");
            Object drawables = null;
            int count = -1;
            boolean contains = false;
            String members = "unavailable";
            if (drawablesField != null) {
                drawablesField.setAccessible(true);
                drawables = drawablesField.get(aggregator);
                if (drawables != null) {
                    Method size = drawables.getClass().getMethod("size");
                    count = ((Number) size.invoke(drawables)).intValue();
                    if (drawable != null) {
                        Method has = drawables.getClass().getMethod("contains", Object.class);
                        contains = (Boolean) has.invoke(drawables, drawable);
                    }
                    members = String.valueOf(drawables);
                }
            }
            Object drawableAggregator = null;
            String drawableState = "null";
            if (drawable != null) {
                Field owner = findField(drawable.getClass(), "mAggregator");
                if (owner != null) {
                    owner.setAccessible(true);
                    drawableAggregator = owner.get(drawable);
                }
                drawableState = "drawableId=" + System.identityHashCode(drawable)
                        + ",ownerAggregatorId=" + (drawableAggregator == null ? "null"
                        : System.identityHashCode(drawableAggregator))
                        + ",state=" + drawable;
            }
            return "aggregatorId=" + System.identityHashCode(aggregator)
                    + ",drawablesSize=" + count + ",containsArg=" + contains
                    + ",members=" + members + "," + drawableState;
        } catch (Throwable t) {
            return "snapshotError=" + t.getClass().getSimpleName() + ":" + t.getMessage();
        }
    }

    private void hookNativeBlurSetter() {
        try {
            for (Method m : View.class.getDeclaredMethods()) {
                if (!m.getName().equals("semSetBlurInfo") &&
                    !m.getName().equals("hidden_semSetBlurInfo")) continue;
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam q) {
                        if (q.thisObject instanceof View) {
                            View v = (View) q.thisObject;
                            String id = viewId(v);
                            if (isShortcutEffectId(id) && q.args != null
                                    && q.args.length > 0 && q.args[0] != null) {
                                log("SHORTCUT_NATIVE_WHITE_EFFECT_BLOCKED target=" + id
                                        + " source=" + m.getName()
                                        + " incoming=" + q.args[0].getClass().getName());
                                q.args[0] = null;
                            }
                        }
                        log("NATIVE_BLUR_SET target=" + describe(q.thisObject) +
                                " args=" + Arrays.toString(q.args));
                    }
                    @Override protected void afterHookedMethod(MethodHookParam q) {
                        if (!(q.thisObject instanceof View)) return;
                        View v = (View) q.thisObject;
                        String id = viewId(v);
                        if (isShortcutEffectId(id)) {
                            synchronized (blurApplied) { blurApplied.remove(v); }
                            View child = findShortcutChild(v);
                            if (child != null && v.isAttachedToWindow()
                                    && v.getVisibility() == View.VISIBLE && v.isShown()) {
                                applyShortcutBlur(child);
                            }
                            log("SHORTCUT_NATIVE_EFFECT_CLEARED target=" + id
                                    + " source=" + m.getName());
                        }
                    }
                });
                log("Hooked native blur setter " + m.toGenericString());
            }
        } catch (Throwable t) {
            log("NATIVE_BLUR_HOOK_FAILED " + t);
        }
    }

    /*
     * Samsung may replace a shortcut host background while the keyguard animates.
     * When that happens, invalidate our one-time marker so the next visible draw
     * can safely attach SemBlurInfo again. Only the two shortcut effect hosts are watched.
     */
    private void hookShortcutSurfaceReset() {
        for (String methodName : new String[]{"setBackground", "setBackgroundColor"}) {
            try {
                for (Method m : View.class.getDeclaredMethods()) {
                    if (!m.getName().equals(methodName)) continue;
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam q) {
                            if (!(q.thisObject instanceof View)) return;
                            View v = (View) q.thisObject;
                            String id = viewId(v);
                            if (!isShortcutEffectId(id)) return;
                            boolean wasApplied;
                            synchronized (blurApplied) { wasApplied = blurApplied.remove(v); }
                            if (wasApplied) {
                                log("SHORTCUT_HOST_BACKGROUND_CHANGED target=" + id
                                        + " method=" + methodName
                                        + " background=" + (v.getBackground() == null ? "null" :
                                        v.getBackground().getClass().getName()));
                            }
                        }
                    });
                }
            } catch (Throwable t) {
                log("SHORTCUT_SURFACE_RESET_HOOK_FAILED method=" + methodName + " error=" + t);
            }
        }
        log("Hooked shortcut host background reset detection");
    }

    private boolean isShortcutEffectId(String id) {
        return "start_button_effectview".equals(id) || "end_button_effectview".equals(id);
    }

    private void hookShortcutLifecycle() {
        String[] methods = {"layout", "setVisibility", "setAlpha",
                "onAttachedToWindow", "onVisibilityChanged", "onWindowVisibilityChanged"};
        for (String name : methods) {
            try {
                Method target = null;
                for (Method m : View.class.getDeclaredMethods()) {
                    if (m.getName().equals(name)) { target = m; break; }
                }
                if (target == null) continue;
                XposedBridge.hookMethod(target, new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam q) {
                        View v = (View) q.thisObject;
                        String id = viewId(v);
                        if (isLockscreenProbeId(id)) {
                            String state = id + ":" + v.getVisibility() + ":" + v.getAlpha()
                                    + ":" + v.getWidth() + "x" + v.getHeight()
                                    + ":" + v.getWindowVisibility() + ":" + v.isShown()
                                    + ":" + v.isAttachedToWindow() + ":" + parentChain(v);
                            synchronized (lastDrawState) {
                                if (state.equals(lastDrawState.get(v))) return;
                                lastDrawState.put(v, state);
                            }
                            log("LOCKSCREEN_VISIBILITY id=" + id + " event=" + name +
                                    " size=" + v.getWidth() + "x" + v.getHeight() +
                                    " visibility=" + v.getVisibility() + " alpha=" + v.getAlpha() +
                                    " shown=" + v.isShown() +
                                    " attached=" + v.isAttachedToWindow() +
                                    " windowVisibility=" + v.getWindowVisibility() +
                                    " details=" + viewDetails(v) +
                                    " parents=" + parentChain(v));
                        }
                    }
                });
                log("Hooked View#" + name);
            } catch (Throwable t) {
                log("VIEW_HOOK_FAILED " + name + " " + t);
            }
        }
    }


    private boolean isLockscreenProbeId(String id) {
        return "start_button".equals(id) || "end_button".equals(id)
                || "start_button_effectview".equals(id) || "end_button_effectview".equals(id)
                || "left_shortcut_area".equals(id) || "right_shortcut_area".equals(id)
                || "keyguard_bottom_shortcut_area".equals(id)
                || "keyguard_bottom_area".equals(id)
                || "keyguard_root_view".equals(id)
                || "notification_panel".equals(id)
                || "legacy_window_root".equals(id);
    }

    /*
     * Observe only the two Samsung shortcut effect containers. When a host
     * becomes attached and visible, wait one animation frame before restoring
     * its existing native BackgroundBlurDrawable state.
     */
    private void hookShortcutVisibleLifecycle() {
        for (String methodName : new String[]{"onVisibilityChanged", "onWindowVisibilityChanged",
                "onAttachedToWindow"}) {
            try {
                Method target = null;
                for (Method m : View.class.getDeclaredMethods()) {
                    if (m.getName().equals(methodName)) { target = m; break; }
                }
                if (target == null) {
                    log("SHORTCUT_VISIBLE_HOOK_MISSING method=" + methodName);
                    continue;
                }
                XposedBridge.hookMethod(target, new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam q) {
                        if (!(q.thisObject instanceof View)) return;
                        View host = (View) q.thisObject;
                        if (!isShortcutEffectId(viewId(host))) return;
                        scheduleEffectBlurResync(host, methodName);
                    }
                });
                log("Hooked shortcut visibility lifecycle " + methodName);
            } catch (Throwable t) {
                log("SHORTCUT_VISIBLE_HOOK_FAILED method=" + methodName + " error=" + t);
            }
        }
    }

    /*
     * Trace Samsung's two bottom-area visibility update paths after they finish.
     * Diagnostic only: never override SystemUI visibility decisions here.
     */
    private void hookBottomAreaVisibilityTransitions(ClassLoader loader) {
        final String controllerName =
                "com.android.systemui.shade.NotificationPanelViewController";
        try {
            Class<?> controller = XposedHelpers.findClass(controllerName, loader);
            for (String methodName : new String[]{
                    "updateVisibility", "setKeyguardSecBottomAreaVisibility"}) {
                boolean found = false;
                for (Method method : controller.getDeclaredMethods()) {
                    if (!methodName.equals(method.getName())) continue;
                    found = true;
                    try {
                        XposedBridge.hookMethod(method, new XC_MethodHook() {
                            @Override protected void afterHookedMethod(MethodHookParam q) {
                                if (q.getThrowable() != null) {
                                    log("BOTTOM_VISIBILITY_TRANSITION_ERROR method="
                                            + methodName + " error=" + q.getThrowable());
                                    return;
                                }
                                logBottomShortcutVisibility(q.thisObject, methodName);
                            }
                        });
                    } catch (Throwable t) {
                        log("BOTTOM_VISIBILITY_HOOK_FAILED method=" + methodName
                                + " signature=" + signatureSafe(method)
                                + " error=" + t.getClass().getSimpleName());
                    }
                }
                if (!found) log("BOTTOM_VISIBILITY_METHOD_NOT_FOUND method=" + methodName);
            }
            hookNamedParentVisibilityChanges();
            log("BOTTOM_VISIBILITY_HOOKS_INSTALLED controller=" + controllerName);
        } catch (Throwable t) {
            log("BOTTOM_VISIBILITY_CONTROLLER_NOT_FOUND error="
                    + t.getClass().getSimpleName() + ":" + t.getMessage());
        }
    }

    /**
     * Trace only visibility changes on the small set of Keyguard shortcut
     * containers that can suppress the native BackgroundBlurDrawable.
     * This is diagnostic-only: it never changes a View or Drawable state.
     */
    private void hookNamedParentVisibilityChanges() {
        try {
            Method method = View.class.getDeclaredMethod("setVisibility", int.class);
            XposedBridge.hookMethod(method, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam q) {
                    View view = (View) q.thisObject;
                    String id = viewId(view);
                    if (!isBottomVisibilityTarget(id)) return;
                    int oldVisibility = view.getVisibility();
                    int newVisibility = (Integer) q.args[0];
                    if (oldVisibility == newVisibility) return;
                    q.setObjectExtra("qpblur_old_visibility", oldVisibility);
                    q.setObjectExtra("qpblur_visibility_target", id);
                }

                @Override protected void afterHookedMethod(MethodHookParam q) {
                    Object oldValue = q.getObjectExtra("qpblur_old_visibility");
                    Object targetValue = q.getObjectExtra("qpblur_visibility_target");
                    if (!(oldValue instanceof Integer) || !(targetValue instanceof String)
                            || q.getThrowable() != null) return;
                    View view = (View) q.thisObject;
                    log("BOTTOM_PARENT_VISIBILITY_CHANGED target=" + targetValue
                            + " old=" + oldValue
                            + " new=" + view.getVisibility()
                            + " shown=" + view.isShown()
                            + " attached=" + view.isAttachedToWindow()
                            + " size=" + view.getWidth() + "x" + view.getHeight()
                            + " parents=" + parentChain(view));
                }
            });
            log("BOTTOM_PARENT_VISIBILITY_HOOK_INSTALLED");
        } catch (Throwable t) {
            log("BOTTOM_PARENT_VISIBILITY_HOOK_FAILED error="
                    + t.getClass().getSimpleName() + ":" + t.getMessage());
        }
    }

    private boolean isBottomVisibilityTarget(String id) {
        return "keyguard_bottom_shortcut_area".equals(id)
                || "left_shortcut_area".equals(id)
                || "right_shortcut_area".equals(id)
                || "notification_panel".equals(id)
                || "start_button_effectview".equals(id)
                || "end_button_effectview".equals(id);
    }

    private void logBottomShortcutVisibility(Object controller, String source) {
        try {
            View root = null;
            // Prefer the controller's shade/keyguard root view, then fall back to
            // the known KeyguardSecBottomAreaView fields.
            for (Class<?> c = controller.getClass(); c != null && root == null;
                    c = c.getSuperclass()) {
                for (Field field : c.getDeclaredFields()) {
                    if (!View.class.isAssignableFrom(field.getType())) continue;
                    String name = field.getName().toLowerCase(Locale.ROOT);
                    if (!(name.contains("root") || name.contains("keyguard")
                            || name.contains("panel") || name.contains("shade"))) continue;
                    try {
                        field.setAccessible(true);
                        Object value = field.get(controller);
                        if (value instanceof View) {
                            View candidate = (View) value;
                            if (findViewByIdName(candidate, "start_button_effectview") != null
                                    || findViewByIdName(candidate, "end_button_effectview") != null)
                                root = candidate;
                        }
                    } catch (Throwable ignored) { }
                }
            }
            if (root == null) {
                log("BOTTOM_VISIBILITY_SNAPSHOT source=" + source
                        + " root=not-found controller=" + controller.getClass().getName());
                return;
            }
            for (String id : new String[]{
                    "start_button_effectview", "end_button_effectview"}) {
                View host = findViewByIdName(root, id);
                if (host == null) {
                    log("BOTTOM_VISIBILITY_SNAPSHOT source=" + source
                            + " target=" + id + " host=not-found");
                    continue;
                }
                View child = host instanceof ViewGroup
                        && ((ViewGroup) host).getChildCount() > 0
                        ? ((ViewGroup) host).getChildAt(0) : null;
                android.graphics.drawable.Drawable bg =
                        child == null ? null : child.getBackground();
                log("BOTTOM_VISIBILITY_SNAPSHOT source=" + source
                        + " target=" + id
                        + " hostVisibility=" + host.getVisibility()
                        + " hostShown=" + host.isShown()
                        + " hostSize=" + host.getWidth() + "x" + host.getHeight()
                        + " childVisibility=" + (child == null ? -1 : child.getVisibility())
                        + " childSize=" + (child == null ? "none"
                            : child.getWidth() + "x" + child.getHeight())
                        + " drawable=" + (bg == null ? "null"
                            : bg.getClass().getSimpleName() + "@"
                                + Integer.toHexString(System.identityHashCode(bg)))
                        + " drawableVisible=" + (bg != null && bg.isVisible())
                        + " bounds=" + (bg == null ? "null" : bg.getBounds())
                        + " parents=" + parentChain(host));
            }
        } catch (Throwable t) {
            log("BOTTOM_VISIBILITY_SNAPSHOT_FAILED source=" + source
                    + " error=" + t.getClass().getSimpleName() + ":" + t.getMessage());
        }
    }

    private void scheduleEffectBlurResync(View host, String event) {
        if (host == null || !isShortcutEffectId(viewId(host))
                || !host.isAttachedToWindow()
                || host.getWindowVisibility() != View.VISIBLE
                || host.getVisibility() != View.VISIBLE || !host.isShown()) return;

        synchronized (pendingEffectBlurResync) {
            if (!pendingEffectBlurResync.add(host)) return;
        }
        log("SHORTCUT_POSTFRAME_RESYNC_SCHEDULED target=" + viewId(host)
                + " event=" + event + " shown=" + host.isShown()
                + " windowVisibility=" + host.getWindowVisibility());

        try {
            // View.postOnAnimation() returns void; completion is observed in the callback.
            host.postOnAnimation(() -> {
                synchronized (pendingEffectBlurResync) {
                    pendingEffectBlurResync.remove(host);
                }
                if (!host.isAttachedToWindow()
                        || host.getWindowVisibility() != View.VISIBLE
                        || host.getVisibility() != View.VISIBLE || !host.isShown()) {
                    log("SHORTCUT_POSTFRAME_RESYNC_SKIPPED target=" + viewId(host)
                            + " reason=host-not-active event=" + event);
                    return;
                }
                try {
                    syncEffectChildBlur(host, "post-frame:" + event);
                    if (host instanceof ViewGroup && ((ViewGroup) host).getChildCount() > 0) {
                        View child = ((ViewGroup) host).getChildAt(0);
                        android.graphics.drawable.Drawable bg =
                                child == null ? null : child.getBackground();
                        if (bg != null) {
                            logEffectResetSnapshotForTarget(host, child, bg,
                                    "AFTER_POSTFRAME_RESYNC", event);
                        }
                    }
                    log("SHORTCUT_POSTFRAME_RESYNC_DONE target=" + viewId(host)
                            + " event=" + event);
                } catch (Throwable t) {
                    log("SHORTCUT_POSTFRAME_RESYNC_FAILED target=" + viewId(host)
                            + " event=" + event + " error=" + t);
                }
            });
        } catch (Throwable t) {
            synchronized (pendingEffectBlurResync) {
                pendingEffectBlurResync.remove(host);
            }
            log("SHORTCUT_POSTFRAME_RESYNC_POST_FAILED target=" + viewId(host)
                    + " event=" + event + " error=" + t);
        }
    }

    private View findShortcutChild(View host) {
        if (!(host instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) host;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            String id = viewId(child);
            if ("start_button".equals(id) || "end_button".equals(id)) return child;
            if (child instanceof ViewGroup) {
                View nested = findShortcutChild(child);
                if (nested != null) return nested;
            }
        }
        return null;
    }

    private void hookVisibleDraw() {
        try {
            Method draw = View.class.getDeclaredMethod("draw", android.graphics.Canvas.class);
            XposedBridge.hookMethod(draw, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam q) {
                    View v = (View) q.thisObject;
                    String id = viewId(v);
                    if (!"start_button".equals(id) && !"end_button".equals(id) &&
                        !"keyguard_status_view".equals(id)) return;
                    if (!v.isAttachedToWindow() || v.getWindowVisibility() != View.VISIBLE ||
                        v.getVisibility() != View.VISIBLE || v.getAlpha() <= 0f) return;
                    android.graphics.Rect r = new android.graphics.Rect();
                    if (!v.getGlobalVisibleRect(r) || r.isEmpty()) return;
                    boolean ancestorsVisible = true;
                    ViewParentCheck:
                    for (android.view.ViewParent p = v.getParent(); p instanceof View;
                         p = p.getParent()) {
                        View parent = (View) p;
                        if (parent.getVisibility() != View.VISIBLE || parent.getAlpha() <= 0f) {
                            ancestorsVisible = false;
                            break ViewParentCheck;
                        }
                    }
                    if (!ancestorsVisible) return;
                    applyShortcutBlur(v);
                    String state = id + ":" + r.toShortString() + ":" +
                            v.getWidth() + "x" + v.getHeight() + ":" +
                            (v.getBackground() == null ? "null" : v.getBackground().getClass().getName()) +
                            ":" + parentChain(v);
                    synchronized (lastDrawState) {
                        if (state.equals(lastDrawState.get(v))) return;
                        lastDrawState.put(v, state);
                    }
                    log("VISIBLE_DRAW id=" + id + " rect=" + r.toShortString() +
                            " size=" + v.getWidth() + "x" + v.getHeight() +
                            " background=" + (v.getBackground() == null ? "null" :
                            v.getBackground().getClass().getName()) +
                            " parents=" + parentChain(v));
                }
            });
            log("Hooked View#draw for visible lockscreen targets");
        } catch (Throwable t) {
            log("VISIBLE_DRAW_HOOK_FAILED " + t);
        }
    }



    /*
     * Trace whether Android actually draws the background blur drawable and
     * whether its internal compositor rect is populated during drawing.
     */
    private String drawableCallerStack() {
        StackTraceElement[] frames = Thread.currentThread().getStackTrace();
        StringBuilder out = new StringBuilder();
        int added = 0;
        for (int i = 0; i < frames.length && added < 18; i++) {
            StackTraceElement frame = frames[i];
            String cls = frame.getClassName();
            if (cls.equals(Thread.class.getName())
                    || cls.equals(LockScreenShortcutBlurHook.class.getName())
                    || cls.startsWith("de.robv.android.xposed.")) continue;
            if (out.length() > 0) out.append(" <- ");
            out.append(cls).append("#").append(frame.getMethodName())
                    .append(":").append(frame.getLineNumber());
            added++;
        }
        return out.toString();
    }

    private boolean isTrackedShortcutEffectView(View view) {
        return view != null && isShortcutEffectId(viewId(view));
    }

    private void hookShortcutEffectViewAlpha() {
        try {
            Method setter = View.class.getDeclaredMethod("setAlpha", float.class);
            setter.setAccessible(true);
            XposedBridge.hookMethod(setter, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam q) {
                    View view = (View) q.thisObject;
                    if (!isTrackedShortcutEffectView(view) || q.getThrowable() != null) return;
                    log("SHORTCUT_EFFECT_VIEW_ALPHA id=" + viewId(view)
                            + " alpha=" + view.getAlpha()
                            + " visibility=" + view.getVisibility()
                            + " shown=" + view.isShown()
                            + " caller=" + mutationCallerStack());
                }
            });
            log("Hooked View#setAlpha(float) for the two shortcut effectviews");
        } catch (Throwable t) {
            log("SHORTCUT_EFFECT_VIEW_ALPHA_HOOK_FAILED " + t);
        }
    }

    private String mutationCallerStack() {
        StackTraceElement[] frames = Thread.currentThread().getStackTrace();
        StringBuilder out = new StringBuilder();
        int added = 0;
        for (StackTraceElement frame : frames) {
            String cls = frame.getClassName();
            if (cls.equals(Thread.class.getName())
                    || cls.equals(LockScreenShortcutBlurHook.class.getName())
                    || cls.startsWith("de.robv.android.xposed.")
                    || cls.startsWith("android.os.")
                    || cls.startsWith("dalvik.")) continue;
            if (out.length() > 0) out.append(" <- ");
            out.append(cls).append("#").append(frame.getMethodName())
                    .append(":").append(frame.getLineNumber());
            if (++added >= 8) break;
        }
        return out.toString();
    }

    private void hookBackgroundBlurDrawableLifecycle() {
        try {
            Class<?> c = Class.forName(
                    "com.android.internal.graphics.drawable.BackgroundBlurDrawable");
            inspectClass(c, "SHORTCUT_BACKGROUND_DRAWABLE_API");
            for (Method m : c.getDeclaredMethods()) {
                final String n = m.getName();
                if (!("setVisible".equals(n) || "setAlpha".equals(n)
                        || "setBlurRadius".equals(n) || "setColor".equals(n)
                        || "onBoundsChange".equals(n))) continue;
                try {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam q) {
                            android.graphics.drawable.Drawable d =
                                    (android.graphics.drawable.Drawable) q.thisObject;
                            if (!trackedShortcutBlurDrawables.contains(d)) return;
                            if (q.getThrowable() != null) {
                                log("SHORTCUT_DRAWABLE_FAILED method=" + n
                                        + " error=" + q.getThrowable());
                                return;
                            }
                            if ("setColor".equals(n) && q.args != null && q.args.length > 0
                                    && q.args[0] instanceof Integer) {
                                observedShortcutBlurColors.put(d, (Integer) q.args[0]);
                            }
                            android.graphics.Rect bounds = d.getBounds();
                            boolean alphaZero = "setAlpha".equals(n) && d.getAlpha() == 0;
                            boolean hidden = "setVisible".equals(n) && !d.isVisible();
                            boolean emptyBounds = "onBoundsChange".equals(n)
                                    && (bounds == null || bounds.isEmpty());
                            if (alphaZero || hidden || emptyBounds
                                    || "setAlpha".equals(n) || "setColor".equals(n)) {
                                log("SHORTCUT_DRAWABLE_CALLER method=" + n
                                        + " drawableId=" + System.identityHashCode(d)
                                        + " args=" + Arrays.toString(q.args)
                                        + " bounds=" + bounds
                                        + " alpha=" + d.getAlpha()
                                        + " visible=" + d.isVisible()
                                        + " caller=" + drawableCallerStack());
                            }
                            log("SHORTCUT_DRAWABLE_MUTATION method=" + n
                                    + " drawableId=" + System.identityHashCode(d)
                                    + " args=" + Arrays.toString(q.args)
                                    + " bounds=" + bounds
                                    + " alpha=" + d.getAlpha()
                                    + " visible=" + d.isVisible()
                                    + " state=" + d);
                        }
                    });
                    log("Hooked BackgroundBlurDrawable#" + m.toGenericString());
                } catch (Throwable t) {
                    log("SHORTCUT_DRAWABLE_HOOK_FAILED method=" + n + " error=" + t);
                }
            }
        } catch (Throwable t) {
            log("SHORTCUT_DRAWABLE_CLASS_FAILED " + t);
        }
    }

    /*
     * Experimental Samsung SemBlurInfo path. Blur is attached only to the
     * two 150x150 effect FrameLayouts that host the lockscreen affordances.
     * No overlay, visibility changes, or SystemUI-wide blur are used.
     */
    /*
     * Use the compositor-backed BackgroundBlurDrawable owned by this ViewRootImpl.
     * SemBlurInfo on an arbitrary Samsung FrameLayout was accepted by the API but
     * did not create a visible region on this firmware. BackgroundBlurDrawable
     * registers its RenderNode bounds with the ViewRootImpl blur-region aggregator.
     */
    /*
     * Stable fallback appearance for Samsung lockscreen shortcuts:
     * a translucent black circular surface, without compositor blur APIs.
     * Only the two shortcut effect FrameLayouts are changed.
     */
    // Keep this drawable exclusively on index-0 of *_effectview.
    private static final int EFFECT_CHILD_BLUR_RADIUS_PX = 80;
    // Fixed light-mode appearance: dark translucent blue-grey, independent of wallpaper/uiMode.
    private static final int FIXED_SHORTCUT_TINT = 0x382A3044; // Color.argb(56, 42, 48, 68)

    /* Legacy direct-to-icon BackgroundBlurDrawable path intentionally removed.
     * Blur is attached only to the existing effect-container child.
     */
    private void applyShortcutBlur(View shortcut) {
        syncEffectBlurForButton(shortcut, "applyShortcutBlur");
    }

    private void logShortcutSurfaceChain(View target, String effectId) {
        try {
            Method getter = null;
            try { getter = View.class.getDeclaredMethod("semGetBlurInfo"); }
            catch (Throwable ignored) {
                try { getter = View.class.getDeclaredMethod("hidden_semGetBlurInfo"); }
                catch (Throwable ignoredAgain) {}
            }
            if (getter != null) getter.setAccessible(true);
            View current = target;
            int depth = 0;
            while (current != null && depth < 8) {
                String bg = current.getBackground() == null ? "null" :
                        current.getBackground().getClass().getName() +
                        "(alpha=" + current.getBackground().getAlpha() + ")";
                String fg = current.getForeground() == null ? "null" :
                        current.getForeground().getClass().getName();
                String tint = String.valueOf(current.getBackgroundTintList());
                String blur = "getter-unavailable";
                if (getter != null) {
                    try { blur = String.valueOf(getter.invoke(current)); }
                    catch (Throwable t) { blur = "getter-error:" + t.getClass().getSimpleName(); }
                }
                log("SHORTCUT_SURFACE_CHAIN target=" + effectId + " depth=" + depth
                        + " class=" + current.getClass().getName()
                        + " id=" + viewId(current)
                        + " size=" + current.getWidth() + "x" + current.getHeight()
                        + " bg=" + bg + " fg=" + fg + " tint=" + tint
                        + " clip=" + current.getClipToOutline()
                        + " hardware=" + current.isHardwareAccelerated()
                        + " semBlur=" + blur);
                android.view.ViewParent parent = current.getParent();
                current = parent instanceof View ? (View) parent : null;
                depth++;
            }
        } catch (Throwable t) {
            log("SHORTCUT_SURFACE_CHAIN_ERROR target=" + effectId + " error=" + t);
        }
    }

    /*
     * Diagnostic only: determine whether SystemUI's owning window is opaque.
     * No window flags, backgrounds, visibility, or blur settings are modified.
     */
    private void logWindowSurface(View target, String effectId) {
        try {
            View root = target.getRootView();
            String rootInfo = "rootClass=" + root.getClass().getName()
                    + " rootSize=" + root.getWidth() + "x" + root.getHeight()
                    + " rootAlpha=" + root.getAlpha()
                    + " rootBackground=" + (root.getBackground() == null ? "null" :
                    root.getBackground().getClass().getName())
                    + " rootToken=" + String.valueOf(root.getWindowToken())
                    + " hardwareAccelerated=" + root.isHardwareAccelerated();
            boolean matched = false;
            Class<?> globalClass = Class.forName("android.view.WindowManagerGlobal");
            Method getInstance = globalClass.getDeclaredMethod("getInstance");
            getInstance.setAccessible(true);
            Object global = getInstance.invoke(null);
            Field rootsField = globalClass.getDeclaredField("mRoots");
            rootsField.setAccessible(true);
            Object roots = rootsField.get(global);
            if (roots instanceof List) {
                for (Object viewRoot : (List<?>) roots) {
                    if (viewRoot == null) continue;
                    Field viewField = findField(viewRoot.getClass(), "mView");
                    Field attrsField = findField(viewRoot.getClass(), "mWindowAttributes");
                    if (viewField == null || attrsField == null) continue;
                    viewField.setAccessible(true);
                    attrsField.setAccessible(true);
                    Object windowView = viewField.get(viewRoot);
                    if (windowView != root) continue;
                    Object attrs = attrsField.get(viewRoot);
                    if (attrs instanceof android.view.WindowManager.LayoutParams) {
                        android.view.WindowManager.LayoutParams lp =
                                (android.view.WindowManager.LayoutParams) attrs;
                        log("SHORTCUT_WINDOW_SURFACE target=" + effectId + " " + rootInfo
                                + " matchedRoot=true flags=0x" + Integer.toHexString(lp.flags)
                                + " format=" + lp.format + " type=" + lp.type
                                + " alpha=" + lp.alpha + " dimAmount=" + lp.dimAmount
                                + " blurBehindRadius=" + lp.getBlurBehindRadius()
                                + " title=" + lp.getTitle());
                        matched = true;
                    }
                }
            }
            if (!matched) log("SHORTCUT_WINDOW_SURFACE target=" + effectId + " " +
                    rootInfo + " matchedRoot=false");
        } catch (Throwable t) {
            log("SHORTCUT_WINDOW_SURFACE_ERROR target=" + effectId + " error=" + t);
        }
    }

    private Field findField(Class<?> type, String name) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            try { return c.getDeclaredField(name); }
            catch (NoSuchFieldException ignored) { }
        }
        return null;
    }

    private void invokeBuilderSetter(Object builder, String[] names, Class<?> type, Object value)
            throws Exception {
        Method selected = null;
        for (Method m : builder.getClass().getDeclaredMethods()) {
            if (m.getParameterTypes().length != 1 || m.getParameterTypes()[0] != type) continue;
            for (String name : names) if (name.equals(m.getName())) selected = m;
        }
        if (selected == null) throw new NoSuchMethodException(Arrays.toString(names));
        selected.setAccessible(true);
        selected.invoke(builder, value);
    }

    private void invokeCornerSetter(Object builder, float radius) throws Exception {
        for (Method m : builder.getClass().getDeclaredMethods()) {
            if (!(m.getName().toLowerCase(Locale.ROOT).contains("corner") ||
                  m.getName().toLowerCase(Locale.ROOT).contains("round"))) continue;
            Class<?>[] p = m.getParameterTypes();
            if (p.length == 4 && p[0] == float.class && p[1] == float.class &&
                p[2] == float.class && p[3] == float.class) {
                m.setAccessible(true);
                m.invoke(builder, radius, radius, radius, radius);
                return;
            }
            if (p.length == 1 && p[0] == float.class) {
                m.setAccessible(true);
                m.invoke(builder, radius);
                return;
            }
        }
        throw new NoSuchMethodException("SemBlurInfo corner radius setter");
    }

    private String viewDetails(View v) {
        String background = "null";
        try {
            if (v.getBackground() != null)
                background = v.getBackground().getClass().getName() +
                        "(alpha=" + v.getBackground().getAlpha() + ")";
        } catch (Throwable ignored) {}
        String lp = "null";
        try {
            ViewGroup.LayoutParams p = v.getLayoutParams();
            if (p != null) lp = p.getClass().getSimpleName() +
                    "(" + p.width + "x" + p.height + ")";
        } catch (Throwable ignored) {}
        return "background=" + background +
                ",foreground=" + (v.getForeground() == null ? "null" : v.getForeground().getClass().getName()) +
                ",layoutParams=" + lp +
                ",elevation=" + v.getElevation() +
                ",clipToOutline=" + v.getClipToOutline() +
                ",globalRect=" + globalRect(v);
    }

    private String globalRect(View v) {
        try {
            android.graphics.Rect r = new android.graphics.Rect();
            boolean visible = v.getGlobalVisibleRect(r);
            return visible + ":" + r.toShortString();
        } catch (Throwable t) {
            return "error:" + t.getClass().getSimpleName();
        }
    }

    private void dumpObjectFields(Object object, String prefix) {
        if (object == null) return;
        Class<?> c = object.getClass();
        int count = 0;
        while (c != null && count++ < 8) {
            for (Field f : c.getDeclaredFields()) {
                try {
                    f.setAccessible(true);
                    Object value = f.get(object);
                    String n = f.getName().toLowerCase(Locale.ROOT);
                    if (value instanceof View || value instanceof ViewGroup ||
                        n.contains("blur") || n.contains("facewidget") ||
                        n.contains("container") || n.contains("widget")) {
                        log(prefix + " " + c.getName() + "#" + f.getName() +
                                " type=" + f.getType().getName() + " value=" + describe(value));
                        if (value instanceof View) dumpTree((View) value, prefix + "-" + f.getName());
                    }
                } catch (Throwable t) {
                    log(prefix + "_FIELD_ERROR " + f.getName() + " " + t);
                }
            }
            c = c.getSuperclass();
        }
    }

    private String describe(Object value) {
        if (value == null) return "null";
        if (value instanceof View) {
            View v = (View) value;
            return v.getClass().getName() + "(id=" + viewId(v) + ",size=" +
                    v.getWidth() + "x" + v.getHeight() + ",vis=" +
                    v.getVisibility() + ",alpha=" + v.getAlpha() + ")";
        }
        String s = String.valueOf(value);
        if (s.length() > 220) s = s.substring(0, 220);
        return value.getClass().getName() + "(" + s + ")";
    }

    private String parentChain(View v) {
        StringBuilder out = new StringBuilder();
        View current = v;
        int depth = 0;
        while (current != null && depth++ < 10) {
            if (out.length() > 0) out.append(" <- ");
            out.append(current.getClass().getSimpleName())
                .append("[id=").append(viewId(current))
                .append(",vis=").append(current.getVisibility())
                .append(",alpha=").append(current.getAlpha())
                .append(",shown=").append(current.isShown())
                .append(",size=").append(current.getWidth()).append("x").append(current.getHeight())
                .append("]");
            android.view.ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        return out.toString();
    }

    private String drawableInfo(android.graphics.drawable.Drawable d) {
        if (d == null) return "null";
        try {
            return d.getClass().getName() + "(alpha=" + d.getAlpha()
                    + ",bounds=" + d.getBounds().toShortString()
                    + ",visible=" + d.isVisible() + ")";
        } catch (Throwable t) {
            return d.getClass().getName() + "(info-error="
                    + t.getClass().getSimpleName() + ")";
        }
    }

    private String viewId(View v) {
        try {
            return v.getId() == View.NO_ID ? "" :
                    v.getResources().getResourceEntryName(v.getId());
        } catch (Throwable t) {
            return "";
        }
    }

    private void dumpTree(View root, String from) {
        if (root == null) return;
        Set<View> seen = Collections.newSetFromMap(new IdentityHashMap<View, Boolean>());
        walk(root, 0, from, seen);
    }

    private void walk(View v, int depth, String from, Set<View> seen) {
        if (v == null || depth > 12 || !seen.add(v)) return;
        log(from + " " + String.join("", Collections.nCopies(depth, "  ")) +
                v.getClass().getName() + " id=" + viewId(v) +
                " size=" + v.getWidth() + "x" + v.getHeight() +
                " vis=" + v.getVisibility() + " alpha=" + v.getAlpha() +
                " attached=" + v.isAttachedToWindow() + " shown=" + v.isShown() +
                " childCount=" + (v instanceof ViewGroup ? ((ViewGroup) v).getChildCount() : -1) +
                " background=" + drawableInfo(v.getBackground()) +
                " foreground=" + drawableInfo(v.getForeground()) +
                " elevation=" + v.getElevation() +
                " clipToOutline=" + v.getClipToOutline());
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++)
                walk(g.getChildAt(i), depth + 1, from, seen);
        }
    }

    private static void log(String s) {
        if (s == null) return;
        // Keep failures plus a small set of state-transition diagnostics.
        // Tree dumps and per-frame success messages remain suppressed.
        if (s.contains("FAILED") || s.contains("ERROR") || s.contains("NOT_FOUND")
                || s.startsWith("EFFECT_BLUR_STATE")
                || s.startsWith("EFFECT_BLUR_CREATED")
                || s.startsWith("EFFECT_BLUR_ATTACHED")
                || s.startsWith("EFFECT_BLUR_REATTACH_SKIPPED")
                || s.startsWith("EFFECT_BLUR_PRESERVE_BACKGROUND")
                || s.startsWith("EFFECT_BLUR_RESET")
                || s.startsWith("EFFECT_BLUR_SETTER")
                || s.startsWith("EFFECT_BLUR_SURFACE")
                || s.startsWith("KEYGUARD_AREA")
                || s.startsWith("BLUR_AGGREGATOR_")
                || s.startsWith("BLUR_DISPATCH_")
                || s.startsWith("BLUR_REGIONS_EX_")
                || s.startsWith("SHORTCUT_DRAWABLE_MUTATION")
                || s.startsWith("SHORTCUT_DRAWABLE_CALLER")
                || s.startsWith("SHORTCUT_EFFECT_VIEW_ALPHA")
                || s.startsWith("SHORTCUT_CIRCLE_MUTATION")
                || s.startsWith("BLUR_AGGREGATOR_API")
                || s.startsWith("BLUR_AGGREGATOR_STATE")
                || s.startsWith("SHORTCUT_BACKGROUND_DRAWABLE_API")
                || s.startsWith("BOTTOM_VISIBILITY_"))
            XposedBridge.log("[" + TAG + "] " + s);
    }
}
