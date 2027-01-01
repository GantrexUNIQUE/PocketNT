package com.pocketnt.app;

import android.content.Context;

/** Whether Windows programs run only on the phone's fastest cores. */
final class FastCores {
    private static final String PREFS = "app", KEY = "fast cores";

    private FastCores() { }

    static boolean wanted(Context ctx) {
        return ctx != null && ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false);
    }

    static void setWanted(Context ctx, boolean on) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply();
    }
}
