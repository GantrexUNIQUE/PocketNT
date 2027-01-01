package com.pocketnt.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import java.io.File;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A small counter of the processor's and the GPU's use, drawn over the desktop when the user asks for
 * it. The processor comes from /proc/stat, or, where Android hides it, from the idle times of the cores.
 * The GPU and its clock come from the phone's GPU driver files; where Android hides them, they come
 * from Adreno's kgsl memstore and cycle counter without root, read by libgpuclock. That library is a
 * port of the readers of Bannerlator's Fusion HUD (github.com/The412Banner/FusionHUD, GPL-3.0), which
 * are ports of DroidDeck's (github.com/Droid-Deck/DroidDeck, PRs #1969 and #1981).
 */
final class Hud {
    private static final String TAG = "PocketNT";
    private static final String PREFS = "app", KEY = "hud";
    private static final String KEY_COLOR = "hud color", KEY_POS = "hud position", KEY_VERTICAL = "hud vertical";
    private static final int[] COLORS = {0xFFFFFFFF, 0xFF00E5FF, 0xFFFFEB3B, 0xFF69F0AE, 0xFFFF5252, 0xFFFFB74D, 0xFFE040FB, 0xFFB0BEC5};
    private static final int[] COLOR_NAMES = {R.string.hud_white, R.string.hud_cyan, R.string.hud_yellow, R.string.hud_green,
            R.string.hud_red, R.string.hud_orange, R.string.hud_purple, R.string.hud_grey};
    private static final int[] POSITIONS = {R.string.hud_top_left, R.string.hud_top_center, R.string.hud_top_right,
            R.string.hud_middle_left, R.string.hud_middle_center, R.string.hud_middle_right,
            R.string.hud_bottom_left, R.string.hud_bottom_center, R.string.hud_bottom_right};
    private static final long PERIOD_MS = 1000;
    private static volatile int api;  // 0 not known, 1 Direct3D, 2 OpenGL, 3 Vulkan

    private static final String[] GPU_USE_PATHS = {
        "/sys/class/kgsl/kgsl-3d0/gpubusy",
        "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage",
        "/sys/class/kgsl/kgsl-3d0/devfreq/gpu_load",
        "/sys/class/kgsl/kgsl-3d0/gpuload",
        "/sys/kernel/gpu/gpu_busy",
    };
    private static final String[] GPU_CLOCK_PATHS = {
        "/sys/class/kgsl/kgsl-3d0/clock_mhz",
        "/sys/class/kgsl/kgsl-3d0/gpu_clock",
        "/sys/class/kgsl/kgsl-3d0/gpuclk",
        "/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq",
        "/sys/kernel/gpu/gpu_clock",
    };
    private static final String KGSL_DIR = "/sys/class/kgsl/kgsl-3d0", KGSL_DEV = "/dev/kgsl-3d0";

    private static final Object lock = new Object();
    private static final List<WeakReference<View>> views = new ArrayList<>();
    private static Thread thread;
    private static volatile String line = "";
    private static Context appCtx;
    private static final AtomicInteger frames = new AtomicInteger();

    /** A frame of the desktop or of a program's window was shown. */
    static void frame() {
        frames.incrementAndGet();
    }

    private static boolean nativeTried, nativeOk;
    private static Boolean kgslPresent;

    private static final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final RectF box = new RectF();
    static {
        textPaint.setColor(0xFFFFFFFF);
        textPaint.setTypeface(Typeface.MONOSPACE);
        bgPaint.setColor(0xB0000000);
    }

    private Hud() { }

    // ---- the kgsl readers, without root (libgpuclock, from FusionHUD and DroidDeck) ----
    private static native long busyOpen(int[] error);
    private static native int busyMode(long handle);
    private static native void busyRun(long handle, boolean on);
    private static native boolean busyRead(long handle, long[] out);
    private static native void busyClose(long handle);
    private static native long clockOpen(int[] error);
    private static native int clockSample(long handle);
    private static native void clockClose(long handle);

    // ---- what the user chose ----
    static boolean wanted(Context ctx) {
        return ctx != null && prefs(ctx).getBoolean(KEY, false);
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static void setWanted(Context ctx, boolean on) {
        prefs(ctx).edit().putBoolean(KEY, on).apply();
        if (on) appCtx = ctx.getApplicationContext();
        synchronized (lock) {
            updateLocked();
        }
        notifyViews();
    }

    static void watch(View v) {
        appCtx = v.getContext().getApplicationContext();
        synchronized (lock) {
            boolean there = false;
            for (Iterator<WeakReference<View>> it = views.iterator(); it.hasNext();) {
                View w = it.next().get();
                if (w == null) it.remove();
                else if (w == v) there = true;
            }
            if (!there) views.add(new WeakReference<>(v));
            updateLocked();
        }
    }

    static void unwatch(View v) {
        synchronized (lock) {
            views.removeIf(r -> r.get() == null || r.get() == v);
            updateLocked();
        }
    }

    private static void updateLocked() {
        if (wanted(appCtx) && !views.isEmpty()) {
            if (thread == null) {
                Thread t = new Thread(Hud::loop, "pocketnt-hud");
                t.setDaemon(true);
                thread = t;
                t.start();
            }
        } else if (!wanted(appCtx)) {
            line = "";
        }
    }

    private static void notifyViews() {
        List<View> now = new ArrayList<>();
        synchronized (lock) {
            for (Iterator<WeakReference<View>> it = views.iterator(); it.hasNext();) {
                View v = it.next().get();
                if (v == null) it.remove();
                else now.add(v);
            }
        }
        for (View v : now) v.postInvalidateOnAnimation();
    }

    /** What the window in front draws with, or 0 when it is not known. */
    static void setApi(int what) {
        if (api == what) return;
        api = what;
        notifyViews();
    }

    private static String apiName(int what) {
        switch (what) {
            case 1: return "Direct3D";
            case 2: return "OpenGL";
            case 3: return "Vulkan";
            default: return "";
        }
    }

    // ---- drawing ----
    static void draw(Canvas c, View v) {
        String s = line;
        if (s.isEmpty()) {
            // The counters are wanted but the first sample has not come yet: the bar is there, still empty.
            if (!wanted(v.getContext())) return;
            s = "CPU \u2026  GPU \u2026  FPS \u2026";
        }
        SharedPreferences p = prefs(v.getContext());
        int color = p.getInt(KEY_COLOR, 0xFFFFFFFF), pos = Math.max(0, Math.min(8, p.getInt(KEY_POS, 0)));
        boolean vertical = p.getBoolean(KEY_VERTICAL, false);
        if (vertical) {
            String[] parts = s.split("  ");
            StringBuilder stacked = new StringBuilder();
            for (String part : parts) {
                if (stacked.length() > 0) stacked.append("\n");
                stacked.append(part);
            }
            s = stacked.toString();
        }
        float d = v.getResources().getDisplayMetrics().density;
        textPaint.setTextSize(11 * d);
        textPaint.setColor(color);
        float pad = 7 * d, h = 19 * d, gap = 3 * d, margin = 8 * d;
        String[] lines = s.split("\n");
        float w = 0;
        for (String part : lines) w = Math.max(w, textPaint.measureText(part));
        w += 2 * pad;
        float total = lines.length * h + (lines.length - 1) * gap;
        int col = pos % 3, row = pos / 3;
        float left = col == 0 ? margin : col == 1 ? (v.getWidth() - w) / 2 : v.getWidth() - w - margin;
        float top = row == 0 ? margin : row == 1 ? (v.getHeight() - total) / 2 : v.getHeight() - total - margin;
        left = Math.max(0, left);
        top = Math.max(0, top);
        float y = top;
        for (String part : lines) {
            float lw = textPaint.measureText(part) + 2 * pad;
            float x = col == 0 ? left : col == 1 ? left + (w - lw) / 2 : left + w - lw;
            box.set(x, y, x + lw, y + h);
            c.drawRoundRect(box, h / 2f, h / 2f, bgPaint);
            c.drawText(part, x + pad, y + h / 2f - (textPaint.descent() + textPaint.ascent()) / 2f, textPaint);
            y += h + gap;
        }
    }

    /** Chooses whether the counters are there, their colour, where they are and their shape. */
    static void choose(Activity a, Runnable changed) {
        SharedPreferences p = prefs(a);
        float d = a.getResources().getDisplayMetrics().density;
        int pad = Math.round(16 * d);
        ScrollView scroll = new ScrollView(a);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);

        CheckBox on = new CheckBox(a);
        on.setText(R.string.bar_hud);
        on.setChecked(wanted(a));
        box.addView(on);

        TextView label = new TextView(a);
        label.setText(R.string.hud_color);
        label.setTextSize(13);
        label.setPadding(0, pad / 2, 0, 0);
        box.addView(label);
        RadioGroup group = new RadioGroup(a);
        final int[] chosenColor = {p.getInt(KEY_COLOR, COLORS[0])};
        for (int i = 0; i < COLORS.length; i++) {
            RadioButton b = new RadioButton(a);
            b.setId(i + 1);
            b.setText(COLOR_NAMES[i]);
            b.setTextColor(COLORS[i] == 0xFFFFFFFF ? 0xFF757575 : COLORS[i]);
            if (COLORS[i] == chosenColor[0]) group.check(i + 1);
            group.addView(b);
        }
        group.setOnCheckedChangeListener((g, id) -> {
            if (id > 0 && id <= COLORS.length) chosenColor[0] = COLORS[id - 1];
        });
        box.addView(group);

        TextView whereLabel = new TextView(a);
        whereLabel.setText(R.string.hud_position);
        whereLabel.setTextSize(13);
        whereLabel.setPadding(0, pad / 2, 0, 0);
        box.addView(whereLabel);
        Spinner where = new Spinner(a);
        String[] names = new String[POSITIONS.length];
        for (int i = 0; i < POSITIONS.length; i++) names[i] = a.getString(POSITIONS[i]);
        where.setAdapter(new ArrayAdapter<>(a, android.R.layout.simple_spinner_dropdown_item, names));
        where.setSelection(Math.max(0, Math.min(8, p.getInt(KEY_POS, 0))));
        box.addView(where, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        CheckBox vertical = new CheckBox(a);
        vertical.setText(R.string.hud_vertical);
        vertical.setChecked(p.getBoolean(KEY_VERTICAL, false));
        vertical.setPadding(0, pad / 2, 0, 0);
        box.addView(vertical);

        TextView note = new TextView(a);
        note.setText(R.string.hud_about);
        note.setTextSize(12);
        note.setAlpha(0.75f);
        box.addView(note);
        scroll.addView(box);

        new AlertDialog.Builder(a).setTitle(R.string.bar_hud).setView(scroll)
                .setPositiveButton(R.string.display_apply, (dialog, which) -> {
                    boolean was = wanted(a);
                    p.edit().putBoolean(KEY, on.isChecked()).putInt(KEY_COLOR, chosenColor[0])
                            .putInt(KEY_POS, where.getSelectedItemPosition()).putBoolean(KEY_VERTICAL, vertical.isChecked()).apply();
                    if (was != on.isChecked()) setWanted(a, on.isChecked());
                    else notifyViews();
                    if (changed != null) changed.run();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    // ---- sampling ----
    private static void loop() {
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
        } catch (Throwable ignored) {
        }
        Context ctx = appCtx;
        long[] prevCpu = null;
        KgslGpu gpu = new KgslGpu();
        int lastFrames = frames.get(), fps = 0;
        long lastAt = SystemClock.elapsedRealtime();
        while (true) {
            try {
                // Every view redraws itself while it is attached (HudBar), so the counters stay even when none is
                // attached for a moment. Only turning them off ends the line.
                if (!wanted(ctx)) {
                    line = "";
                    gpu.close();
                    prevCpu = null;
                    resetCpu();
                    lastFrames = frames.get();
                    lastAt = SystemClock.elapsedRealtime();
                    Thread.sleep(500);
                    continue;
                }
                long[] cpu = cpuTimes();
                Integer cpuPct = percent(cpu, prevCpu);
                prevCpu = cpu;
                Integer gpuPct = gpu.percent();
                Integer mhz = gpu.mhz();
                long nowAt = SystemClock.elapsedRealtime();
                int count = frames.get();
                if (nowAt - lastAt >= 500) {
                    fps = Math.round((count - lastFrames) * 1000f / (nowAt - lastAt));
                    lastFrames = count;
                    lastAt = nowAt;
                }
                StringBuilder sb = new StringBuilder();
                if (cpuPct == null) {
                    sb.append("CPU --");
                } else {
                    int cores = onlineCpus();
                    if (cores <= 0) cores = Runtime.getRuntime().availableProcessors();
                    float used = cpuPct * cores / 100f;
                    sb.append("CPU ").append(cpuPct).append("% (")
                            .append(String.format(java.util.Locale.US, "%.1f", used))
                            .append("/").append(cores).append(" cores)");
                }
                sb.append("  GPU ").append(gpuPct == null ? "--" : gpuPct + "%");
                if (mhz != null) sb.append("  ").append(mhz).append(" MHz");
                sb.append("  FPS ").append(fps);
                String what = apiName(api);
                if (!what.isEmpty()) sb.append("  API ").append(what);
                line = sb.toString();
                notifyViews();
            } catch (Throwable t) {
                Log.w(TAG, "hud: " + t);
            }
            try {
                Thread.sleep(PERIOD_MS);
            } catch (InterruptedException e) {
                break;
            }
        }
        synchronized (lock) {
            thread = null;
        }
        gpu.close();
    }

    private static Integer percent(long[] now, long[] before) {
        if (now == null || before == null) return null;
        long dt = now[1] - before[1], db = now[0] - before[0];
        if (dt <= 0 || db < 0) return null;
        return (int) Math.max(0, Math.min(100, db * 100 / dt));
    }

    private static boolean loggedCpu;

    // The cpuidle fallback counts only cores that have cpuidle files, one delta at a time, so
    // cores without them (or offline cores) never look busy.
    private static final long[] lastIdle = new long[64];
    private static long cpuidleAt;
    private static long idleBusy, idleTotal;

    private static void resetCpu() {
        cpuidleAt = 0;
        idleBusy = idleTotal = 0;
        for (int i = 0; i < lastIdle.length; i++) lastIdle[i] = -1;
    }

    /**
     * {busy, total} of all cores since the phone started. Android 8 and later keep /proc/stat from
     * apps, and Android 10 usually keeps /proc/uptime too, so where both are hidden the cores'
     * cpuidle files give idle time, and only the cores that report it are counted.
     */
    private static long[] cpuTimes() {
        try {
            for (String row : Files.readAllLines(new File("/proc/stat").toPath(), StandardCharsets.UTF_8)) {
                if (!row.startsWith("cpu ")) continue;
                String[] f = row.trim().split("\\s+");
                if (f.length < 5) break;
                long total = 0, idle = 0;
                for (int i = 1; i < f.length && i <= 8; i++) {
                    long v = Long.parseLong(f[i]);
                    total += v;
                    if (i == 4 || i == 5) idle += v;  // idle and iowait
                }
                noteCpu("/proc/stat");
                return new long[] {total - idle, total};
            }
        } catch (Throwable ignored) {
            // Android keeps /proc/stat from apps.
        }
        long[] up = uptimeCpu();
        if (up != null) {
            noteCpu("/proc/uptime");
            return up;
        }
        long[] idle = cpuidleCpu();
        if (idle != null) {
            noteCpu("cpuidle");
            return idle;
        }
        return null;
    }

    private static void noteCpu(String source) {
        if (loggedCpu) return;
        loggedCpu = true;
        Log.i(TAG, "hud: cpu from " + source);
    }

    /** {busy, total} from /proc/uptime (idle is the sum of all cores), in 10 ms units. */
    private static long[] uptimeCpu() {
        String text = readText("/proc/uptime");
        if (text == null) return null;
        String[] f = text.trim().split("\\s+");
        if (f.length < 2) return null;
        try {
            long up = Math.round(Double.parseDouble(f[0]) * 100);
            long idle = Math.round(Double.parseDouble(f[1]) * 100);
            long total = up * onlineCpus();
            if (total <= 0) return null;
            idle = Math.max(0, Math.min(total, idle));
            return new long[] {total - idle, total};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static boolean cpuOnline(int cpu) {
        String s = readText("/sys/devices/system/cpu/cpu" + cpu + "/online");
        return s == null || !s.trim().equals("0");  // cpu0 has no online file
    }

    /** Total idle time of the reporting, online cores since boot, from their cpuidle states. */
    private static long[] cpuidleCpu() {
        long now = SystemClock.elapsedRealtime();
        long elapsed = cpuidleAt == 0 ? 0 : Math.max(0, now - cpuidleAt) * 1000L;
        cpuidleAt = now;
        int measured = 0;
        long measuredElapsed = 0, idleDelta = 0;
        for (int cpu = 0; cpu < 64; cpu++) {
            if (!new File("/sys/devices/system/cpu/cpu" + cpu).exists()) break;
            if (!cpuOnline(cpu)) {
                lastIdle[cpu] = -1;
                continue;
            }
            long idle = 0;
            boolean any = false;
            for (int state = 0; state < 16; state++) {
                String s = readText("/sys/devices/system/cpu/cpu" + cpu + "/cpuidle/state" + state + "/time");
                if (s == null) break;
                try {
                    idle += Long.parseLong(s.trim());
                    any = true;
                } catch (NumberFormatException ignored) {
                    // Not a number.
                }
            }
            if (!any) {
                lastIdle[cpu] = -1;
                continue;
            }
            measured++;
            if (elapsed > 0 && lastIdle[cpu] >= 0) {
                long d = idle - lastIdle[cpu];
                if (d < 0) d = 0;
                if (d > elapsed) d = elapsed;
                idleDelta += d;
                measuredElapsed += elapsed;
            }
            lastIdle[cpu] = idle;
        }
        if (measured == 0) return null;
        if (measuredElapsed > 0) {
            idleTotal += measuredElapsed;
            idleBusy += Math.max(0, measuredElapsed - idleDelta);
        }
        return new long[] {idleBusy, idleTotal};
    }

    /** How many cores are online, from /sys or the runtime. */
    private static int onlineCpus() {
        String s = readText("/sys/devices/system/cpu/online");
        if (s != null) {
            int n = 0;
            for (String part : s.trim().split(",")) {
                try {
                    int dash = part.indexOf('-');
                    if (dash < 0) n += 1;
                    else n += Integer.parseInt(part.substring(dash + 1)) - Integer.parseInt(part.substring(0, dash)) + 1;
                } catch (NumberFormatException ignored) {
                    // Use the runtime's count instead.
                    n = 0;
                    break;
                }
            }
            if (n > 0) return n;
        }
        return Runtime.getRuntime().availableProcessors();
    }

    private static String readText(String path) {
        try {
            return new String(Files.readAllBytes(new File(path).toPath()), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Integer parsePercent(String text) {
        if (text == null) return null;
        String[] f = text.trim().split("\\s+");
        try {
            if (f.length >= 2) {
                long busy = Long.parseLong(f[0]), total = Long.parseLong(f[1]);
                if (total > 0) return (int) Math.max(0, Math.min(100, busy * 100 / total));
            }
            if (f.length >= 1) {
                long v = Long.parseLong(f[0]);
                if (v >= 0 && v <= 100) return (int) v;
            }
        } catch (NumberFormatException ignored) {
            // Not a number: another file holds it.
        }
        return null;
    }

    private static Integer parseClockMhz(String text) {
        if (text == null) return null;
        String[] f = text.trim().split("\\s+");
        if (f.length == 0) return null;
        try {
            long v = Long.parseLong(f[0]);
            if (v > 10_000_000) v /= 1_000_000;  // Hz
            else if (v > 10_000) v /= 1000;  // kHz
            if (v >= 1 && v <= 3000) return (int) v;
        } catch (NumberFormatException ignored) {
            // Not a number.
        }
        return null;
    }

    /** GPU use in percent and clock in MHz: the driver's own files first, then kgsl without root. */
    private static final class KgslGpu {
        private static final long RETRY_MS = 30_000;

        private long busyHandle, clockHandle;
        private long busyRetryAt, clockRetryAt;
        private boolean failed;
        private final ArrayDeque<long[]> history = new ArrayDeque<>();
        private boolean working;
        private long waited;
        private Integer lastPercent;
        private Integer lastClock;

        private boolean kgsl() {
            if (kgslPresent == null) kgslPresent = new File(KGSL_DIR).exists() || new File(KGSL_DEV).exists();
            return kgslPresent;
        }

        private static boolean loadNative() {
            if (nativeTried) return nativeOk;
            nativeTried = true;
            try {
                System.loadLibrary("gpuclock");
                nativeOk = true;
            } catch (Throwable t) {
                Log.w(TAG, "hud: gpuclock library: " + t);
            }
            return nativeOk;
        }

        Integer percent() {
            for (String path : GPU_USE_PATHS) {
                Integer p = parsePercent(readText(path));
                if (p != null) return p;
            }
            if (!kgsl() || !loadNative()) return null;
            long now = SystemClock.elapsedRealtime();
            if (busyHandle == 0) {
                if (now < busyRetryAt) return null;
                int[] err = new int[1];
                long h = busyOpen(err);
                if (h == 0) {
                    busyRetryAt = now + RETRY_MS;
                    Log.i(TAG, "hud: kgsl memstore open failed: " + err[0]);
                    return null;
                }
                busyHandle = h;
                busyRun(busyHandle, true);
                history.clear();
                working = false;
                failed = false;
                waited = 0;
                lastPercent = null;
            }
            long[] out = new long[3];
            if (!busyRead(busyHandle, out)) return lastPercent;
            Integer p = sample(now, out);
            if (failed) {
                close();
                busyRetryAt = now + RETRY_MS;
            }
            return p;
        }

        private Integer sample(long nowMs, long[] counts) {
            if (failed) return null;
            long[] previous = history.peekLast();
            history.addLast(new long[] {nowMs, counts[0], counts[1], counts[2]});
            while (history.size() > 2) {
                Iterator<long[]> it = history.iterator();
                it.next();
                if (nowMs - it.next()[0] < 1000) break;
                history.removeFirst();
            }
            if (previous == null) return null;
            long fresh = counts[1] - previous[2];
            if (fresh <= 0) return lastPercent;
            if (!working) {
                if (counts[2] > previous[3]) {
                    working = true;
                } else {
                    waited += fresh;
                    if (waited >= 5000) failed = true;
                    return null;
                }
            }
            long[] base = history.peekFirst();
            long samples = counts[1] - base[2];
            if (samples <= 0) return lastPercent;
            long p = (counts[0] - base[1]) * 100 / samples;
            lastPercent = (int) Math.max(0, Math.min(100, p));
            return lastPercent;
        }

        Integer mhz() {
            for (String path : GPU_CLOCK_PATHS) {
                Integer m = parseClockMhz(readText(path));
                if (m != null) return m;
            }
            if (!kgsl() || !loadNative()) return null;
            long now = SystemClock.elapsedRealtime();
            if (clockHandle == 0) {
                if (now < clockRetryAt) return null;
                int[] err = new int[1];
                long h = clockOpen(err);
                if (h == 0) {
                    clockRetryAt = now + RETRY_MS;
                    Log.i(TAG, "hud: kgsl clock open failed: " + err[0]);
                    return null;
                }
                clockHandle = h;
            }
            int sample = clockSample(clockHandle);
            if (sample > 0) lastClock = sample;
            return lastClock;
        }

        void close() {
            if (busyHandle != 0) {
                busyRun(busyHandle, false);
                busyClose(busyHandle);
                busyHandle = 0;
            }
            if (clockHandle != 0) {
                clockClose(clockHandle);
                clockHandle = 0;
            }
            history.clear();
            lastPercent = null;
            lastClock = null;
        }
    }
}
