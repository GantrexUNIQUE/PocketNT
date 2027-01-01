package com.pocketnt.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

/**
 * What is asked when a program is started from Start or the file manager: the screen it gets, and the
 * arguments that are given to it, such as --rendering-driver opengl3. The answer is kept for that program.
 * By default the screen is the desktop's, and follows it when it changes.
 */
final class ProgramOptions {
    static final String EXTRA_ARGS = "args", EXTRA_RES = "res", EXTRA_KEY = "key";
    private static final String PREFS = "app";
    private static final int[] RES = {-1, 100, 75, 50, 35, 25};  // -1: the desktop's

    private ProgramOptions() { }

    private static String keyOf(String program) {
        return "program " + program + " ";
    }

    static String args(Context ctx, String program) {
        return prefs(ctx).getString(keyOf(program) + "args", "");
    }

    static int res(Context ctx, String program) {
        return prefs(ctx).getInt(keyOf(program) + "res", -1);
    }

    /** Gives the intent the saved screen and arguments of this program. */
    static Intent apply(Context ctx, String program, Intent i) {
        i.putExtra(EXTRA_KEY, program);
        i.putExtra(EXTRA_ARGS, args(ctx, program));
        i.putExtra(EXTRA_RES, res(ctx, program));
        return i;
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static void ask(Activity a, String program, String name, Intent launch) {
        float d = a.getResources().getDisplayMetrics().density;
        int pad = Math.round(16 * d);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);

        TextView screenLabel = new TextView(a);
        screenLabel.setText(R.string.options_screen);
        screenLabel.setTextSize(13);
        box.addView(screenLabel);
        Spinner screen = new Spinner(a);
        String[] names = {a.getString(R.string.options_follow_desktop), "100%", "75%", "50%", "35%", "25%"};
        screen.setAdapter(new ArrayAdapter<>(a, android.R.layout.simple_spinner_dropdown_item, names));
        int saved = res(a, program);
        int at = 0;
        for (int i = 0; i < RES.length; i++) if (RES[i] == saved) at = i;
        screen.setSelection(at);
        box.addView(screen, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView argsLabel = new TextView(a);
        argsLabel.setText(R.string.options_args);
        argsLabel.setTextSize(13);
        argsLabel.setPadding(0, pad / 2, 0, 0);
        box.addView(argsLabel);
        EditText args = new EditText(a);
        args.setSingleLine();
        args.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        args.setHint(R.string.options_args_hint);
        args.setText(args(a, program));
        box.addView(args, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView note = new TextView(a);
        note.setText(R.string.options_note);
        note.setTextSize(12);
        note.setAlpha(0.75f);
        box.addView(note);

        ScrollView scroll = new ScrollView(a);
        scroll.addView(box);

        new AlertDialog.Builder(a).setTitle(name).setView(scroll)
                .setPositiveButton(R.string.options_start, (dialog, which) -> {
                    String text = args.getText().toString().trim();
                    int r = RES[Math.max(0, screen.getSelectedItemPosition())];
                    prefs(a).edit().putString(keyOf(program) + "args", text).putInt(keyOf(program) + "res", r).apply();
                    launch.putExtra(EXTRA_KEY, program);
                    launch.putExtra(EXTRA_ARGS, text);
                    launch.putExtra(EXTRA_RES, r);
                    a.startActivity(launch);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }
}
