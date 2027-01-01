package com.pocketnt.app;

import android.content.Context;

/** Whether the session writes its log. On by default; when off nothing is written at all. */
final class Logging {
    private static final String PREFS = "app", KEY = "no log", KEY_GL = "gl log";

    private Logging() { }

    static boolean wanted(Context ctx) {
        return ctx == null || !ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false);
    }

    static void setWanted(Context ctx, boolean on) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, !on).apply();
    }

    /** Whether pntgl also writes the details of every draw, texture and fence. */
    static boolean glWanted(Context ctx) {
        return ctx != null && ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_GL, false);
    }

    static void setGlWanted(Context ctx, boolean on) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_GL, on).apply();
    }
}
