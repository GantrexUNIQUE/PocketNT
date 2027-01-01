package com.pocketnt.app;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The task manager over the screen that is there now: it comes at once, and goes with the x or Back.
 * It asks the kernel for the processes, and to end one.
 */
final class TaskPanel {
    interface Host {
        void list();

        void kill(long pid);
    }

    private static TaskPanel open;

    /** A line from the kernel: part of the list, or "end". */
    static void feed(String what) {
        TaskPanel p = open;
        if (p != null) p.got(what);
    }

    private static final class Row {
        long pid, mem, cpu;
        String name;
        int pct;
    }

    private final Activity activity;
    private final Host host;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final StringBuilder pending = new StringBuilder();
    private final List<Row> rows = new ArrayList<>();
    private final Map<Long, Long> lastCpu = new HashMap<>();
    private FrameLayout overlay;
    private LinearLayout list;
    private TextView end, summary;
    private long lastAt, selected;
    private boolean shown;

    TaskPanel(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    boolean shown() {
        return shown;
    }

    void show() {
        if (shown) return;
        shown = true;
        open = this;
        if (overlay == null) build();
        ViewGroup root = activity.findViewById(android.R.id.content);
        if (root != null && overlay.getParent() == null) root.addView(overlay, new ViewGroup.LayoutParams(-1, -1));
        overlay.setVisibility(View.VISIBLE);
        pending.setLength(0);
        lastAt = 0;
        lastCpu.clear();
        selected = 0;
        host.list();
        main.postDelayed(poll, 1000);
    }

    void hide() {
        if (!shown) return;
        shown = false;
        if (open == this) open = null;
        main.removeCallbacks(poll);
        if (overlay != null) {
            ViewGroup parent = (ViewGroup) overlay.getParent();
            if (parent != null) parent.removeView(overlay);
        }
    }

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            if (!shown) return;
            host.list();
            main.postDelayed(this, 1000);
        }
    };

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, activity.getResources().getDisplayMetrics()));
    }

    private void build() {
        overlay = new FrameLayout(activity);
        overlay.setBackgroundColor(0x99000000);
        overlay.setClickable(true);
        overlay.setOnClickListener(v -> hide());

        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF2202024);
        bg.setCornerRadius(dp(14));
        card.setBackground(bg);
        card.setPadding(dp(14), dp(10), dp(14), dp(12));
        card.setClickable(true);
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER);
        cp.setMargins(dp(20), dp(20), dp(20), dp(20));
        overlay.addView(card, cp);

        LinearLayout head = new LinearLayout(activity);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(activity);
        title.setText(R.string.bar_taskmgr);
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        TextView close = new TextView(activity);
        close.setText("\u00d7");
        close.setTextColor(Color.WHITE);
        close.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        close.setPadding(dp(14), 0, dp(6), 0);
        close.setOnClickListener(v -> hide());
        head.addView(close, new LinearLayout.LayoutParams(-2, -2));
        card.addView(head, new LinearLayout.LayoutParams(-1, -2));

        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list, new ViewGroup.LayoutParams(-1, -2));
        int h = Math.round(activity.getResources().getDisplayMetrics().heightPixels * 0.55f);
        card.addView(scroll, new LinearLayout.LayoutParams(-1, h));

        LinearLayout foot = new LinearLayout(activity);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        summary = new TextView(activity);
        summary.setTextColor(0xFFB0B0B8);
        summary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        foot.addView(summary, new LinearLayout.LayoutParams(0, -2, 1));
        end = new TextView(activity);
        end.setText(R.string.task_end);
        end.setTextColor(Color.WHITE);
        end.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        end.setGravity(Gravity.CENTER);
        GradientDrawable eb = new GradientDrawable();
        eb.setColor(0xFF0078D4);
        eb.setCornerRadius(dp(6));
        end.setBackground(eb);
        end.setPadding(dp(16), dp(8), dp(16), dp(8));
        end.setOnClickListener(v -> endSelected());
        foot.addView(end, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(-1, -2);
        fp.topMargin = dp(10);
        card.addView(foot, fp);
    }

    private void got(String what) {
        if (!shown) {
            pending.setLength(0);
            return;
        }
        if (what.equals("end")) {
            List<Row> parsed = parse(pending.toString());
            pending.setLength(0);
            render(parsed);
            return;
        }
        if (pending.length() > 0) pending.append(';');
        pending.append(what);
    }

    private List<Row> parse(String text) {
        List<Row> out = new ArrayList<>();
        long now = SystemClock.elapsedRealtime();
        long dt = lastAt == 0 ? 0 : now - lastAt;
        int cpus = Math.max(1, Runtime.getRuntime().availableProcessors());
        Map<Long, Long> next = new HashMap<>();
        for (String part : text.split(";")) {
            if (part.isEmpty()) continue;
            String[] f = part.split(",", 4);
            if (f.length < 4) continue;
            Row r = new Row();
            try {
                r.pid = Long.parseLong(f[0]);
                r.name = f[1];
                r.mem = Long.parseLong(f[2]);
                r.cpu = Long.parseLong(f[3]);
            } catch (NumberFormatException e) {
                continue;
            }
            Long was = lastCpu.get(r.pid);
            r.pct = dt > 200 && was != null && r.cpu > was ? (int) Math.min(100, (r.cpu - was) * 100.0 / (dt * 10000.0 * cpus) + 0.5) : 0;
            next.put(r.pid, r.cpu);
            out.add(r);
        }
        lastCpu.clear();
        lastCpu.putAll(next);
        lastAt = now;
        out.sort((a, b) -> a.mem != b.mem ? Long.compare(b.mem, a.mem) : a.name.compareToIgnoreCase(b.name));
        return out;
    }

    private void render(List<Row> parsed) {
        if (!shown) return;
        rows.clear();
        rows.addAll(parsed);
        boolean found = false;
        for (Row r : rows) if (r.pid == selected) found = true;
        if (!found) selected = 0;
        list.removeAllViews();
        long total = 0;
        for (Row r : rows) {
            total += r.mem;
            LinearLayout line = new LinearLayout(activity);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setPadding(dp(6), dp(7), dp(6), dp(7));
            if (r.pid == selected) line.setBackgroundColor(0xFF2D2D33);
            TextView name = new TextView(activity);
            name.setText(r.name.isEmpty() ? "?" : r.name);
            name.setTextColor(Color.WHITE);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            line.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            TextView mem = new TextView(activity);
            mem.setText(Math.round(r.mem / 1048576.0) + " MB");
            mem.setTextColor(0xFFB0B0B8);
            mem.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            mem.setPadding(dp(8), 0, dp(8), 0);
            line.addView(mem, new LinearLayout.LayoutParams(dp(72), -2));
            TextView cpu = new TextView(activity);
            cpu.setText(r.pct + "%");
            cpu.setTextColor(0xFFB0B0B8);
            cpu.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            cpu.setGravity(Gravity.END);
            line.addView(cpu, new LinearLayout.LayoutParams(dp(44), -2));
            line.setOnClickListener(v -> {
                selected = r.pid;
                for (int i = 0; i < list.getChildCount() && i < rows.size(); i++)
                    list.getChildAt(i).setBackgroundColor(rows.get(i).pid == selected ? 0xFF2D2D33 : 0);
            });
            list.addView(line, new LinearLayout.LayoutParams(-1, -2));
        }
        summary.setText(rows.size() + "  \u00b7  " + Math.round(total / 1048576.0) + " MB");
    }

    private void endSelected() {
        if (selected == 0) return;
        final long pid = selected;
        selected = 0;
        host.kill(pid);
        main.postDelayed(() -> {
            if (shown) host.list();
        }, 250);
    }
}
