package com.pocketnt.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/** Where users find the project and each other. */
final class Help {
    private static final String DISCORD = "https://discord.gg/GJquA7AbEs";
    private static final String TELEGRAM = "https://t.me/pocketnt";

    private Help() { }

    static void show(Activity a) {
        List<CharSequence> names = new ArrayList<>();
        List<Runnable> does = new ArrayList<>();
        names.add(a.getString(R.string.help_report));
        does.add(() -> Report.show(a));
        names.add(a.getString(R.string.help_gl_driver, GlDriver.choiceName(a)));
        does.add(() -> GlDriver.choose(a));
        names.add(a.getString(R.string.help_present, PresentMode.choiceName(a)));
        does.add(() -> PresentMode.choose(a));
        if (Gpu.fits()) {
            boolean off = Gpu.unwanted(a);
            names.add(a.getString(off ? R.string.gpu_on : R.string.gpu_off));
            does.add(() -> {
                Gpu.want(a, off);
                Toast.makeText(a, R.string.gpu_next_start, Toast.LENGTH_LONG).show();
            });
        }
        boolean hudOn = Hud.wanted(a);
        names.add(a.getString(hudOn ? R.string.help_hud_off : R.string.help_hud_on));
        does.add(() -> Hud.setWanted(a, !hudOn));
        boolean fastOn = FastCores.wanted(a);
        names.add(a.getString(fastOn ? R.string.help_fast_off : R.string.help_fast_on));
        does.add(() -> {
            FastCores.setWanted(a, !fastOn);
            Toast.makeText(a, R.string.gpu_next_start, Toast.LENGTH_LONG).show();
        });
        if (Logging.wanted(a) || Logging.glWanted(a)) {
            names.add(a.getString(R.string.help_logs_off));
            does.add(() -> {
                Logging.setWanted(a, false);
                Logging.setGlWanted(a, false);
                Toast.makeText(a, R.string.gpu_next_start, Toast.LENGTH_LONG).show();
            });
        }
        boolean logOn = Logging.wanted(a);
        names.add(a.getString(logOn ? R.string.help_log_off : R.string.help_log_on));
        does.add(() -> {
            Logging.setWanted(a, !logOn);
            Toast.makeText(a, R.string.gpu_next_start, Toast.LENGTH_LONG).show();
        });
        boolean glLogOn = Logging.glWanted(a);
        names.add(a.getString(glLogOn ? R.string.help_gl_log_off : R.string.help_gl_log_on));
        does.add(() -> {
            Logging.setGlWanted(a, !glLogOn);
            Toast.makeText(a, R.string.gpu_next_start, Toast.LENGTH_LONG).show();
        });
        names.add(a.getString(R.string.kept_title));
        does.add(() -> Kept.show(a));
        names.add(a.getString(R.string.help_updates, Updates.version(a)));
        does.add(() -> Updates.lookNow(a));
        names.add(a.getString(R.string.help_discord));
        does.add(() -> open(a, DISCORD));
        names.add(a.getString(R.string.help_telegram));
        does.add(() -> open(a, TELEGRAM));
        names.add(a.getString(R.string.about));
        does.add(() -> About.show(a));
        new AlertDialog.Builder(a).setTitle(R.string.help)
                .setItems(names.toArray(new CharSequence[0]), (d, i) -> does.get(i).run())
                .setNegativeButton(R.string.close, null).show();
    }

    /** Opens a web page in the browser, or the app that has it. False if there is none. */
    static boolean open(Activity a, String page) {
        try {
            a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(page)));
            return true;
        } catch (RuntimeException e) {
            Toast.makeText(a, a.getString(R.string.error_no_browser, page), Toast.LENGTH_LONG).show();
            return false;
        }
    }

    /** Opens the page in the browser, also if another app takes the site's addresses: GitHub's has no forms once there is a title. */
    static boolean browse(Activity a, String page) {
        try {
            Intent browser = new Intent(Intent.ACTION_VIEW, Uri.fromParts("https", "", null)).addCategory(Intent.CATEGORY_BROWSABLE);
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(page));
            i.setSelector(browser);
            a.startActivity(i);
            return true;
        } catch (RuntimeException e) {  // a Huawei phone without one that fits throws an AndroidRuntimeException
            return open(a, page);
        }
    }
}
