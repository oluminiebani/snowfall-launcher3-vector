package com.snowfall.launcher;

import android.app.Activity;
import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import java.lang.ref.WeakReference;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class SnowfallHook implements IXposedHookLoadPackage {

    private static final String TAG = "SnowfallHook";

    @Override
    public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if (lpparam == null || lpparam.packageName == null) return;
        if (!isTargetPackage(lpparam.packageName)) return;

        GLog.i(TAG, "loaded in package=" + lpparam.packageName + " process=" + lpparam.processName);
        hookActivityLifecycle(lpparam);
        hookLauncherSpecific(lpparam);
    }

    private boolean isTargetPackage(String pkg) {
        return "com.android.launcher3".equals(pkg)
                || "com.google.android.apps.nexuslauncher".equals(pkg)
                || (pkg != null && (pkg.contains("launcher3") || pkg.endsWith(".launcher") || pkg.contains("nexuslauncher")));
    }

    private void hookLauncherSpecific(final XC_LoadPackage.LoadPackageParam lpparam) {
        String[] candidates = new String[]{
                "com.android.launcher3.Launcher",
                "com.android.launcher3.uioverrides.QuickstepLauncher",
                "com.android.launcher3.Launcher3QuickStep",
                "com.android.searchlauncher.SearchLauncher",
                "com.android.launcher3.views.BaseDragLayer"
        };
        for (String clsName : candidates) {
            try {
                Class<?> cls = XposedHelpers.findClassIfExists(clsName, lpparam.classLoader);
                if (cls == null) continue;
                hookDispatchTouch(cls);
                hookLifecycleMethods(cls);
                GLog.i(TAG, "hooked launcher class " + clsName);
            } catch (Throwable t) {
                GLog.e(TAG, "skip hook class " + clsName, t);
            }
        }
    }

    private void hookDispatchTouch(Class<?> cls) {
        try {
            XposedBridge.hookAllMethods(cls, "dispatchTouchEvent", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        Activity a = findActivity(param.thisObject);
                        if (a == null) return;
                        LauncherState s = stateFor(a);
                        if (s == null) return;
                        Object ev = param.args != null && param.args.length > 0 ? param.args[0] : null;
                        if (ev instanceof MotionEvent) {
                            s.onTouch((MotionEvent) ev);
                        }
                    } catch (Throwable ignored) {
                        // never break touch dispatch
                    }
                }
            });
        } catch (Throwable t) {
            GLog.e(TAG, "hookDispatchTouch failed for " + cls.getName(), t);
        }
    }

    private void hookActivityLifecycle(final XC_LoadPackage.LoadPackageParam lpparam) {
        try {
            Class<?> activityClass = XposedHelpers.findClass("android.app.Activity", lpparam.classLoader);

            XposedBridge.hookAllMethods(activityClass, "onResume", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        Activity a = asLauncherActivity(param.thisObject);
                        if (a == null) return;
                        getOrCreateState(a).onResume(a);
                    } catch (Throwable t) {
                        GLog.e(TAG, "onResume hook error", t);
                    }
                }
            });
            XposedBridge.hookAllMethods(activityClass, "onPause", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        Activity a = asLauncherActivity(param.thisObject);
                        if (a == null) return;
                        LauncherState s = stateFor(a);
                        if (s != null) s.onPause();
                    } catch (Throwable t) {
                        GLog.e(TAG, "onPause hook error", t);
                    }
                }
            });
            XposedBridge.hookAllMethods(activityClass, "onDestroy", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        Activity a = asLauncherActivity(param.thisObject);
                        if (a == null) return;
                        LauncherState s = stateFor(a);
                        if (s != null) s.onDestroy();
                    } catch (Throwable t) {
                        GLog.e(TAG, "onDestroy hook error", t);
                    }
                }
            });
            hookDispatchTouch(activityClass);
            GLog.i(TAG, "hooked Activity lifecycle/dispatchTouchEvent");
        } catch (Throwable t) {
            GLog.e(TAG, "hookActivityLifecycle failed", t);
        }
    }

    private void hookLifecycleMethods(Class<?> cls) {
        try {
            XposedHelpers.findAndHookMethod(cls, "onResume", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        if (!(param.thisObject instanceof Activity)) return;
                        Activity a = (Activity) param.thisObject;
                        getOrCreateState(a).onResume(a);
                    } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable ignored) {}
    }

    private Activity asLauncherActivity(Object obj) {
        if (!(obj instanceof Activity)) return null;
        Activity a = (Activity) obj;
        try {
            String name = a.getClass().getName();
            String pkg = a.getPackageName();
            if (isTargetPackage(pkg)) return a;
            if (name.startsWith("com.android.launcher3.")) return a;
            if (name.contains("Launcher")) return a;
        } catch (Throwable ignored) {}
        return null;
    }

    private Activity findActivity(Object obj) {
        Activity a = asLauncherActivity(obj);
        if (a != null) return a;
        if (obj instanceof View) {
            try {
                Context ctx = ((View) obj).getContext();
                if (ctx instanceof Activity) return asLauncherActivity(ctx);
            } catch (Throwable ignored) {}
        }
        return null;
    }

    private static final java.util.WeakHashMap<Activity, LauncherState> STATES = new java.util.WeakHashMap<>();

    private static synchronized LauncherState getOrCreateState(Activity activity) {
        LauncherState s = STATES.get(activity);
        if (s == null) {
            s = new LauncherState();
            STATES.put(activity, s);
        }
        return s;
    }

    private static synchronized LauncherState stateFor(Activity activity) {
        return STATES.get(activity);
    }

    private static final class LauncherState {
        private WeakReference<Activity> activityRef;
        private SnowView snowView;

        synchronized void onResume(Activity activity) {
            activityRef = new WeakReference<>(activity);
            attachOrRefresh(activity);
            if (snowView != null) snowView.onResume();
        }

        synchronized void onPause() {
            if (snowView != null) snowView.onPause();
        }

        synchronized void onDestroy() {
            detach();
        }

        synchronized void onTouch(MotionEvent ev) {
            if (snowView != null) snowView.onTouchEventExternal(ev);
        }

        private void attachOrRefresh(Activity activity) {
            try {
                View root = activity.getWindow() != null ? activity.getWindow().getDecorView() : null;
                if (!(root instanceof ViewGroup)) return;
                ViewGroup decor = (ViewGroup) root;
                if (snowView == null) {
                    snowView = new SnowView(activity);
                }
                if (snowView.getParent() != decor) {
                    try {
                        ViewParent old = snowView.getParent();
                        if (old instanceof ViewGroup) ((ViewGroup) old).removeView(snowView);
                    } catch (Throwable ignored) {}
                    ViewGroup.LayoutParams lp = new ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
                    decor.addView(snowView, lp);
                    GLog.i(TAG, "SnowView attached to decor");
                }
            } catch (Throwable t) {
                GLog.e(TAG, "attachOrRefresh failed", t);
            }
        }

        private void detach() {
            try {
                if (snowView != null) {
                    snowView.onDestroy();
                    ViewParent p = snowView.getParent();
                    if (p instanceof ViewGroup) ((ViewGroup) p).removeView(snowView);
                    snowView = null;
                }
            } catch (Throwable t) {
                GLog.e(TAG, "detach failed", t);
            }
        }
    }
}
