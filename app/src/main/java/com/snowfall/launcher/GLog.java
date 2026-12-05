package com.snowfall.launcher;

import android.util.Log;

import de.robv.android.xposed.XposedBridge;

final class GLog {

    private GLog() {
    }

    static void d(String tag, String msg) {
        try {
            Log.d(tag, msg);
            XposedBridge.log(tag + ": " + msg);
        } catch (Throwable ignored) {
        }
    }

    static void i(String tag, String msg) {
        try {
            Log.i(tag, msg);
            XposedBridge.log(tag + ": " + msg);
        } catch (Throwable ignored) {
        }
    }

    static void e(String tag, String msg, Throwable t) {
        try {
            Log.e(tag, msg, t);
            XposedBridge.log(tag + ": " + msg + "\n" + Log.getStackTraceString(t));
        } catch (Throwable ignored) {
        }
    }

    static void e(String tag, String msg) {
        try {
            Log.e(tag, msg);
            XposedBridge.log(tag + ": " + msg);
        } catch (Throwable ignored) {
        }
    }
}
