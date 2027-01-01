package com.pocketnt.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * Which Vulkan present modes pntvk offers to the Windows programs it runs. All of them by default; a
 * program that stutters or heats the phone with one of them can be kept to the others.
 */
final class PresentMode {
    private static final String PREFS = "app", KEY = "vulkan present modes";
    static final String ALL = "all", MAILBOX = "mailbox", FIFO = "fifo";

    private PresentMode() { }

    private static String choice(Context ctx) {
        String c = ctx == null ? null : ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, ALL);
        return MAILBOX.equals(c) || FIFO.equals(c) ? c : ALL;
    }

    /** What POCKETNT_VK_PRESENT says: the modes pntvk lets a program choose from. */
    static String setting(Context ctx) {
        return choice(ctx);
    }

    /** What the choice is called, for the menu. */
    static String choiceName(Context ctx) {
        String c = choice(ctx);
        return ctx.getString(c.equals(FIFO) ? R.string.present_fifo : c.equals(MAILBOX) ? R.string.present_mailbox : R.string.present_all);
    }

    /** Lets the user take present modes away from programs, or give them back. */
    static void choose(Activity a) {
        String now = choice(a);
        List<CharSequence> names = new ArrayList<>();
        List<String> values = new ArrayList<>();
        String[][] choices = {
                {ALL, a.getString(R.string.present_all), a.getString(R.string.present_all_about)},
                {MAILBOX, a.getString(R.string.present_mailbox), a.getString(R.string.present_mailbox_about)},
                {FIFO, a.getString(R.string.present_fifo), a.getString(R.string.present_fifo_about)},
        };
        for (String[] c : choices) {
            names.add((c[0].equals(now) ? "\u2713 " : "") + c[1] + "\n" + c[2]);
            values.add(c[0]);
        }
        new AlertDialog.Builder(a).setTitle(R.string.present_title)
                .setItems(names.toArray(new CharSequence[0]), (d, i) -> {
                    String value = values.get(i);
                    if (value.equals(now)) return;
                    a.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, value).apply();
                    Toast.makeText(a, R.string.gpu_next_start, Toast.LENGTH_LONG).show();
                })
                .setNegativeButton(R.string.cancel, null).show();
    }
}
