package com.pocketnt.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.widget.Toast;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * The OpenGL driver the user chooses for the Android-side daemon, pntgl: the bundled Freedreno DRI3 zip
 * (libGL.so.1 with its libgallium beside it), a file the user picks, or nothing (the phone's own OpenGL ES).
 * The choice goes to Windows as POCKETNT_GL_DRIVER, so pntgl loads that file.
 */
final class GlDriver {
    static final int PICK = 4;
    private static final String PREF = "gl choice";  // "off", "freedreno", or the path of libGL.so.1
    private static final long LIMIT = 256L << 20;

    private GlDriver() { }

    private static String choice(Context ctx) {
        return ctx.getSharedPreferences("app", Context.MODE_PRIVATE).getString(PREF, "off");
    }

    /** What the choice is called, for the menu. */
    static String choiceName(Context ctx) {
        String c = choice(ctx);
        if (c.equals("off")) return ctx.getString(R.string.gl_driver_off);
        if (c.equals("freedreno")) return ctx.getString(R.string.gl_driver_freedreno);
        return new File(c).getName();
    }

    private static File dir(Context ctx) {
        return new File(ctx.getFilesDir(), "gldrivers");
    }

    private static File bundled(Context ctx) {
        return new File(new File(dir(ctx), "freedreno"), "libGL.so.1");
    }

    /**
     * The library pntgl is to load as POCKETNT_GL_DRIVER, or null for none. The bundled zip is unpacked the
     * first time it is used.
     */
    static String path(Context ctx) {
        String c = choice(ctx);
        if (c.equals("off")) return null;
        if (c.equals("freedreno")) {
            File lib = bundled(ctx);
            if (!lib.isFile()) unpack(ctx, lib.getParentFile());
            return lib.isFile() ? lib.getAbsolutePath() : null;
        }
        return new File(c).isFile() ? c : null;
    }

    /** Unpacks the bundled zip: libGL.so.1, its libgallium and meta.json. */
    private static void unpack(Context ctx, File to) {
        if (!to.isDirectory() && !to.mkdirs()) return;
        try (InputStream in = ctx.getAssets().open("freedreno-dri3.zip")) {
            ZipInputStream z = new ZipInputStream(new BufferedInputStream(in, 1 << 16));
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                if (e.isDirectory()) continue;
                String name = e.getName();
                name = name.substring(name.lastIndexOf('/') + 1);
                if (!name.endsWith(".so") && !name.endsWith(".so.1") && !name.equals("meta.json")) continue;
                try (OutputStream out = new FileOutputStream(new File(to, name))) {
                    byte[] buf = new byte[1 << 16];
                    for (int n; (n = z.read(buf)) > 0; ) out.write(buf, 0, n);
                }
            }
        } catch (IOException | RuntimeException e) {
            // path() returns null when the library is not there
        }
    }

    /** Lets the user choose the OpenGL driver that pntgl loads. */
    static void choose(Activity a) {
        String now = choice(a);
        List<CharSequence> names = new ArrayList<>();
        List<String> values = new ArrayList<>();
        names.add((now.equals("off") ? "\u2713 " : "") + a.getString(R.string.gl_driver_off) + "\n" + a.getString(R.string.gl_driver_off_about));
        values.add("off");
        names.add((now.equals("freedreno") ? "\u2713 " : "") + a.getString(R.string.gl_driver_freedreno) + "\n" + a.getString(R.string.gl_driver_freedreno_about));
        values.add("freedreno");
        String about = now.startsWith("/") ? new File(now).getName() : a.getString(R.string.gl_driver_file_about);
        names.add(a.getString(R.string.gl_driver_file) + "\n" + about);
        values.add(null);
        new AlertDialog.Builder(a).setTitle(R.string.gl_driver_title)
                .setItems(names.toArray(new CharSequence[0]), (d, i) -> {
                    String value = values.get(i);
                    if (value == null) {
                        try {
                            a.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                                    .setType("*/*"), PICK);
                        } catch (ActivityNotFoundException e) {
                            Toast.makeText(a, R.string.error_no_chooser, Toast.LENGTH_LONG).show();
                        }
                    } else setChoice(a, value);
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    private static void setChoice(Activity a, String value) {
        if (value.equals(choice(a))) return;
        a.getSharedPreferences("app", Context.MODE_PRIVATE).edit().putString(PREF, value).apply();
        Toast.makeText(a, R.string.gl_driver_next_start, Toast.LENGTH_LONG).show();
    }

    /** Copies the chosen driver file to the app's folder, unpacks it when it is a zip, and uses it from the next start. */
    static void picked(Activity a, Uri uri) {
        new Thread(() -> {
            try {
                File dir = new File(dir(a), "chosen");
                if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot make " + dir);
                for (File f : dir.listFiles()) if (f.isFile()) f.delete();
                String lib = save(a, uri, dir);
                a.runOnUiThread(() -> setChoice(a, new File(dir, lib).getAbsolutePath()));
            } catch (IOException | RuntimeException e) {
                a.runOnUiThread(() -> {
                    if (a.isDestroyed()) return;
                    new AlertDialog.Builder(a).setTitle(R.string.gl_driver_title)
                            .setMessage(a.getString(R.string.driver_file_failed, String.valueOf(e.getMessage())))
                            .setPositiveButton(R.string.close, null).show();
                });
            }
        }, "pocketnt-gl-driver").start();
    }

    /** Saves a .so, or unpacks a zip's .so files, and returns the name of the GL library to load. */
    private static String save(Context ctx, Uri uri, File dir) throws IOException {
        try (InputStream raw = ctx.getContentResolver().openInputStream(uri)) {
            if (raw == null) throw new IOException("cannot open file");
            BufferedInputStream in = new BufferedInputStream(raw, 1 << 16);
            in.mark(4);
            byte[] head = new byte[4];
            int n = 0;
            for (int r; n < 4 && (r = in.read(head, n, 4 - n)) > 0; ) n += r;
            in.reset();
            if (n < 2 || head[0] != 'P' || head[1] != 'K') {
                String name = clean(uri.getLastPathSegment());
                File to = new File(dir, name);
                copy(in, to);
                return name;
            }
            ZipInputStream z = new ZipInputStream(in);
            String gl = null;
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                String entry = e.getName();
                if (e.isDirectory() || !entry.toLowerCase(Locale.ROOT).contains(".so")) continue;
                String base = entry.substring(entry.lastIndexOf('/') + 1);
                copy(z, new File(dir, base));
                if (base.equals("libGL.so.1") || base.equals("libGL.so") || base.startsWith("libgallium")) gl = gl == null || base.startsWith("libgallium") ? base : gl;
                if (base.startsWith("libGL.") && gl == null) gl = base;
            }
            if (gl == null) throw new IOException("no OpenGL library in the zip");
            return gl;
        }
    }

    private static void copy(InputStream in, File to) throws IOException {
        long total = 0;
        try (OutputStream out = new FileOutputStream(to)) {
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) > 0; ) {
                total += n;
                if (total > LIMIT) throw new IOException("driver file is too large");
                out.write(buf, 0, n);
            }
        }
    }

    private static String clean(String name) {
        if (name != null) name = name.substring(name.lastIndexOf('/') + 1);
        StringBuilder ok = new StringBuilder();
        if (name != null) for (char ch : name.toCharArray()) {
            ok.append(ch >= 'a' && ch <= 'z' || ch >= 'A' && ch <= 'Z' || ch >= '0' && ch <= '9' || ch == '.' || ch == '_' || ch == '-' || ch == '+' ? ch : '_');
        }
        String s = ok.toString();
        if (s.isEmpty() || s.startsWith(".")) s = "driver-" + s;
        return s;
    }
}
