package com.snowfall.launcher;

import android.app.Activity;
import android.content.Context;
import android.hardware.SensorManager;
import android.os.Bundle;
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
        hookWorkspacePageChanges(lpparam);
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
                "com.android.searchlauncher.SearchLauncher"
        };
        for (String clsName : candidates) {
            try {
                Class<?> cls = XposedHelpers.findClassIfExists(clsName, lpparam.classLoader);
                if (cls == null) continue;
                hookLifecycleMethods(cls);
                GLog.i(TAG, "hooked launcher class " + clsName);
            } catch (Throwable t) {
                GLog.e(TAG, "skip hook class " + clsName, t);
            }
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
            XposedBridge.hookAllMethods(activityClass, "dispatchTouchEvent", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        Activity a = asLauncherActivity(param.thisObject);
                        if (a == null) return;
                        LauncherState s = stateFor(a);
                        if (s == null) return;
                        Object ev = param.args != null && param.args.length > 0 ? param.args[0] : null;
                        if (ev instanceof android.view.MotionEvent) {
                            s.onTouch((android.view.MotionEvent) ev);
                        }
                    } catch (Throwable t) {
                        // never break touch dispatch
                    }
                }
            });
            GLog.i(TAG, "hooked Activity lifecycle/dispatchTouchEvent");
        } catch (Throwable t) {
            GLog.e(TAG, "hookActivityLifecycle failed", t);
        }
    }

    private void hookWorkspacePageChanges(final XC_LoadPackage.LoadPackageParam lpparam) {
        try {
            Class<?> workspace = XposedHelpers.findClassIfExists("com.android.launcher3.Workspace", lpparam.classLoader);
            if (workspace == null) return;
            XC_MethodHook pageHook = new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        if (!(param.thisObject instanceof View)) return;
                        Context ctx = ((View) param.thisObject).getContext();
                        if (!(ctx instanceof Activity)) return;
                        Activity a = asLauncherActivity(ctx);
                        if (a == null) return;
                        LauncherState s = stateFor(a);
                        if (s != null) s.onPageChanged(a);
                    } catch (Throwable ignored) {
                    }
                }
            };
            for (String m : new String[]{"onPageEndTransition", "snapToPage", "onPageEndMoving", "onScrollChanged"}) {
                try { XposedBridge.hookAllMethods(workspace, m, pageHook); } catch (Throwable ignored) {}
            }
            GLog.i(TAG, "hooked Workspace page changes");
        } catch (Throwable t) {
            GLog.e(TAG, "hookWorkspacePageChanges failed", t);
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
        private ShakeDetector shakeDetector;
        private SensorManager sensorManager;
        private SnowView snowView;
        private boolean initialized;
        private long lastPageRefreshMs;

        synchronized void onResume(Activity activity) {
            activityRef = new WeakReference<>(activity);
            if (!initialized) {
                sensorManager = (SensorManager) activity.getSystemService(Context.SENSOR_SERVICE);
                shakeDetector = new ShakeDetector(new ShakeDetector.Listener() {
                    @Override
                    public void onShake() {
                        Activity a = activityRef != null ? activityRef.get() : null;
                        if (a == null) return;
                        a.runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                toggleMode(a);
                            }
                        });
                    }
                });
                initialized = true;
            }
            if (shakeDetector != null && sensorManager != null) {
                shakeDetector.register(sensorManager);
            }
            attachOrRefresh(activity);
            if (snowView != null) snowView.onResume();
        }

        synchronized void onPause() {
            if (shakeDetector != null && sensorManager != null) {
                shakeDetector.unregister(sensorManager);
            }
            if (snowView != null) snowView.onPause();
        }

        synchronized void onDestroy() {
            if (shakeDetector != null && sensorManager != null) {
                shakeDetector.unregister(sensorManager);
            }
            detach();
            initialized = false;
        }

        synchronized void onTouch(android.view.MotionEvent ev) {
            if (snowView != null) snowView.onTouchEventExternal(ev);
        }

        synchronized void onPageChanged(Activity activity) {
            if (snowView == null) return;
            long now = android.os.SystemClock.uptimeMillis();
            if (now - lastPageRefreshMs < 250L) return;
            lastPageRefreshMs = now;
            snowView.refreshSurfacesForActivePage(activity);
        }

        private void toggleMode(Activity activity) {
            if (snowView == null) attachOrRefresh(activity);
            if (snowView == null) return;
            snowView.onShakeToggle();
        }

        private void attachOrRefresh(Activity activity) {
            try {
                View root = activity.getWindow() != null ? activity.getWindow().getDecorView() : null;
                if (!(root instanceof ViewGroup)) return;
                ViewGroup decor = (ViewGroup) root;
                if (snowView == null) {
                    snowView = new SnowView(activity);
                    snowView.setTag("GravitationSnowView");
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
                snowView.refreshSurfacesForActivePage(activity);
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
