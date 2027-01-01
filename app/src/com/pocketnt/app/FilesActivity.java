package com.pocketnt.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.view.ViewGroup.LayoutParams;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The folders of Windows, in Android: a file manager of its own, without the desktop. A tap on a folder opens it; a
 * tap on a program starts it in an Android window, as Start does; any other file opens with its program. A long press
 * offers to add it to Start, or a shortcut to it on the Home screen. The phone's storage is drive D:, when Windows
 * has it too.
 */
public final class FilesActivity extends Activity {
    private static final int WIDEST = 640;

    private static final class Entry {
        final String name;   // what is shown
        final String file;   // its name on the drive
        final boolean dir;
        final long size;
        final String win;    // its path as Windows writes it
        final WindowsApps.App app;  // the program, for one of Start's list

        Entry(String name, String file, boolean dir, long size, String win, WindowsApps.App app) {
            this.name = name;
            this.file = file;
            this.dir = dir;
            this.size = size;
            this.win = win;
            this.app = app;
        }
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Entry> rows = new ArrayList<>();
    private ListView list;
    private TextView pathView, nothing;
    private TextView chipC, chipD;
    private int back, card, line, ink, faint, chipInk;  // colours
    private char drive = 'C';
    private String rel = "";  // the folder on the drive, with '/' between its parts
    private int generation;
    private boolean loading;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(Older.themed(base));
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (!Session.get(this).kernel.installed()) {  // the setup is there
            toDesktop();
            finish();
            return;
        }
        boolean dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        back = dark ? 0xFF202020 : 0xFFF3F3F3;
        card = dark ? 0xFF2D2D2D : 0xFFFFFFFF;
        line = dark ? 0xFF424242 : 0xFFDADADA;
        ink = dark ? 0xFFF2F2F2 : 0xFF1B1B1B;
        faint = dark ? 0xFFA0A0A0 : 0xFF5F5F5F;
        Older.wholeScreen(getWindow());

        if (state != null) {
            drive = state.getChar("drive", 'C') == 'D' ? 'D' : 'C';
            rel = String.valueOf(state.getString("rel", ""));
        } else {
            drive = 'C';
            rel = startRel();
        }

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setFocusableInTouchMode(true);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(10), dp(14), dp(14), dp(4));
        ImageView up = symbol(R.drawable.ic_up, ink);
        up.setPadding(dp(12), dp(12), dp(12), dp(12));
        up.setBackground(touched());
        up.setContentDescription(getString(R.string.files_up));
        up.setOnClickListener(v -> up());
        top.addView(up, new LinearLayout.LayoutParams(dp(44), dp(44)));
        pathView = text(15, ink);
        pathView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        pathView.setSingleLine();
        pathView.setEllipsize(TextUtils.TruncateAt.START);
        pathView.setPadding(dp(6), 0, 0, 0);
        top.addView(pathView, new LinearLayout.LayoutParams(0, -2, 1));
        page.addView(top, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout drives = new LinearLayout(this);
        drives.setGravity(Gravity.CENTER_VERTICAL);
        drives.setPadding(dp(20), 0, dp(20), dp(6));
        chipC = chip("C:");
        chipC.setOnClickListener(v -> toDrive('C'));
        drives.addView(chipC, chipSize());
        if (Older.mayUseFiles(this)) {
            chipD = chip("D:");
            chipD.setOnClickListener(v -> toDrive('D'));
            drives.addView(chipD, chipSize());
        }
        page.addView(drives, new LinearLayout.LayoutParams(-1, -2));

        FrameLayout middle = new FrameLayout(this);
        list = new ListView(this);
        list.setDivider(null);
        list.setSelector(new ColorDrawable(0));
        list.setPadding(dp(12), 0, dp(12), dp(12));
        list.setClipToPadding(false);
        list.setScrollBarStyle(View.SCROLLBARS_OUTSIDE_OVERLAY);
        list.setAdapter(entries);
        middle.addView(list, new FrameLayout.LayoutParams(-1, -1));
        nothing = text(15, faint);
        nothing.setGravity(Gravity.CENTER);
        nothing.setPadding(dp(24), dp(24), dp(24), dp(24));
        middle.addView(nothing, new FrameLayout.LayoutParams(-1, -1));
        page.addView(middle, new LinearLayout.LayoutParams(-1, 0, 1));

        View edge = new View(this);
        edge.setBackgroundColor(line);
        page.addView(edge, new LinearLayout.LayoutParams(-1, Math.max(1, dp(1) / 2)));
        LinearLayout foot = new LinearLayout(this);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        foot.setPadding(dp(20), dp(6), dp(20), dp(6));
        foot.addView(shortcut(R.drawable.ic_start, R.string.apps_title, () ->
                startActivity(new Intent(this, AppsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))));
        foot.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        foot.addView(shortcut(R.drawable.ic_desktop, R.string.apps_desktop, this::toDesktop));
        page.addView(foot, new LinearLayout.LayoutParams(-1, -2));

        // On a wide screen it stays as narrow as Start is.
        FrameLayout whole = new FrameLayout(this);
        whole.setBackgroundColor(back);
        int width = getResources().getConfiguration().screenWidthDp > WIDEST ? dp(WIDEST) : -1;
        whole.addView(page, new FrameLayout.LayoutParams(width, -1, Gravity.CENTER_HORIZONTAL));
        whole.setOnApplyWindowInsetsListener((v, in) -> {
            Insets i = Older.covered(in);
            v.setPadding(i.left, i.top, i.right, i.bottom);
            return Older.consumed(in);
        });
        setContentView(whole);
        Older.colourBars(getWindow(), dark);
        page.requestFocus();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putChar("drive", drive);
        out.putString("rel", rel);
    }

    @Override
    protected void onStart() {
        super.onStart();
        load();
    }

    /** Where C: opens: the user's own folder, if there is one. */
    private String startRel() {
        return new File(new File(getFilesDir(), "rootfs"), "Users/user").isDirectory() ? "Users/user" : "";
    }

    private File base() {
        return drive == 'D' ? WindowsFiles.storage() : new File(getFilesDir(), "rootfs");
    }

    /** The folder that is seen, as Windows writes it. */
    private String winPath() {
        return drive + ":\\" + rel.replace('/', '\\');
    }

    private static String winOf(char drive, String rel, String name) {
        return drive + ":\\" + (rel.isEmpty() ? "" : rel.replace('/', '\\') + "\\") + name;
    }

    private void toDrive(char which) {
        if (drive == which) return;
        drive = which;
        rel = which == 'C' ? startRel() : "";
        load();
    }

    private void up() {
        if (rel.isEmpty()) return;
        int slash = rel.lastIndexOf('/');
        rel = slash < 0 ? "" : rel.substring(0, slash);
        load();
    }

    private void down(String folder) {
        rel = rel.isEmpty() ? folder : rel + "/" + folder;
        load();
    }

    /** Reads the folder on a thread of its own: a big one takes a moment, and the screen must stay quick. */
    private void load() {
        final int gen = ++generation;
        final char which = drive;
        final String folderRel = rel;
        loading = true;
        pathView.setText(winPath());
        matchDrives();
        rows.clear();
        entries.notifyDataSetChanged();
        nothing.setText("…");
        nothing.setVisibility(View.VISIBLE);
        list.setVisibility(View.INVISIBLE);
        new Thread(() -> {
            List<Entry> found = new ArrayList<>();
            int problem = 0;
            File folder = null;
            try {
                File root = base();
                folder = folderRel.isEmpty() ? root : new File(root, folderRel);
                String under = root.getCanonicalPath();
                String now = folder.getCanonicalPath();
                if (!now.equals(under) && !now.startsWith(under + "/")) throw new IOException("outside");
                File[] files = folder.listFiles();
                if (files == null) throw new IOException("list");
                Map<String, WindowsApps.App> byPath = new HashMap<>(), byTarget = new HashMap<>();
                for (WindowsApps.App a : WindowsApps.read(WindowsApps.file(getApplicationContext()))) {
                    byPath.put(a.path.toLowerCase(Locale.ROOT), a);
                    if (!a.target.isEmpty()) byTarget.put(a.target.toLowerCase(Locale.ROOT), a);
                }
                for (File f : files) {
                    String name = f.getName();
                    if (name.startsWith(".") || !WindowsDocuments.shown(f)) continue;
                    boolean dir = f.isDirectory();
                    if (!dir && !f.isFile()) continue;
                    String win = winOf(which, folderRel, name);
                    WindowsApps.App app = null;
                    if (!dir) {
                        String low = name.toLowerCase(Locale.ROOT);
                        app = low.endsWith(".lnk") ? byPath.get(win.toLowerCase(Locale.ROOT)) : byTarget.get(win.toLowerCase(Locale.ROOT));
                        if (app != null) name = app.name;
                        else if (low.endsWith(".lnk")) name = name.substring(0, name.length() - 4);
                    }
                    found.add(new Entry(name, f.getName(), dir, dir ? 0 : f.length(), win, app));
                }
                found.sort((a, b) -> a.dir != b.dir ? (a.dir ? -1 : 1) : a.name.compareToIgnoreCase(b.name));
            } catch (IOException | SecurityException e) {
                problem = R.string.files_unreadable;
            }
            final int why = problem;
            main.post(() -> {
                if (gen != generation || isDestroyed()) return;
                loading = false;
                rows.clear();
                rows.addAll(found);
                entries.notifyDataSetChanged();
                boolean any = !found.isEmpty();
                list.setVisibility(any ? View.VISIBLE : View.INVISIBLE);
                nothing.setVisibility(any ? View.GONE : View.VISIBLE);
                nothing.setText(why != 0 ? getString(why) : getString(R.string.files_empty));
            });
        }, "pocketnt-files").start();
    }

    /** What a tap does: another folder, or the file in its program. */
    private void open(Entry e) {
        if (e.dir) {
            down(e.file);
            return;
        }
        String low = e.file.toLowerCase(Locale.ROOT);
        if (low.endsWith(".lnk")) {
            if (e.app != null) ProgramOptions.ask(this, e.app.path, e.name, ProgramActivity.back(ProgramActivity.starter(this, e.app), this));
            else ProgramOptions.ask(this, e.win, e.name, ProgramActivity.back(ProgramActivity.starterPath(this, "pntshell.exe\trun\t" + e.win, null, e.name), this));
        } else if (low.endsWith(".exe")) {
            ProgramOptions.ask(this, e.win, e.name, ProgramActivity.back(ProgramActivity.starterPath(this, e.win, e.win, e.name), this));
        } else {
            startActivity(ProgramActivity.back(ProgramActivity.starterPath(this, "pntshell.exe\trun\t" + e.win, null, e.name), this));
        }
    }

    /** What a long press offers: open it, put it in Start, or a shortcut to it on the Home screen. */
    private void menu(Entry e) {
        String[] names = {getString(R.string.files_open), getString(R.string.files_add_start), getString(R.string.bar_shortcut)};
        new AlertDialog.Builder(this).setTitle(e.name).setItems(names, (d, which) -> {
            if (which == 0) open(e);
            else if (which == 1) addToStart(e);
            else pinToHome(e);
        }).show();
    }

    /** The program or folder among the pinned ones of Windows' Start menu, through the shell. */
    private void addToStart(Entry e) {
        Session s = Session.get(this);
        Link l = s.running() ? s.link() : null;
        if (l == null) {
            Toast.makeText(this, R.string.files_add_start_off, Toast.LENGTH_LONG).show();
            return;
        }
        l.start("pntshell.exe\tpin\t" + e.win);
        Toast.makeText(this, getString(R.string.files_add_start_done, e.name), Toast.LENGTH_SHORT).show();
    }

    /** An icon on the Home screen that opens this file or folder, as ProgramActivity's shortcuts do. */
    private void pinToHome(Entry e) {
        Intent i;
        if (e.app != null) {
            i = ProgramActivity.starter(this, e.app);
        } else if (!e.dir && e.file.toLowerCase(Locale.ROOT).endsWith(".exe")) {
            i = ProgramActivity.starterPath(this, e.win, e.win, e.name);
        } else {
            i = ProgramActivity.starterPath(this, "pntshell.exe\trun\t" + e.win, null, e.name);
        }
        String key = e.app != null ? e.app.path : e.win;
        if (e.app != null || (!e.dir && e.file.toLowerCase(Locale.ROOT).endsWith(".exe"))) ProgramOptions.apply(this, key, i);
        ProgramActivity.pin(this, key, e.name, e.app != null ? e.app.icon : null, i);
    }

    private final BaseAdapter entries = new BaseAdapter() {
        @Override
        public int getCount() {
            return rows.size();
        }

        @Override
        public Object getItem(int at) {
            return rows.get(at);
        }

        @Override
        public long getItemId(int at) {
            return at;
        }

        @Override
        public boolean isEnabled(int at) {
            return false;
        }

        @Override
        public View getView(int at, View old, ViewGroup parent) {
            Entry e = rows.get(at);
            LinearLayout v = new LinearLayout(FilesActivity.this);
            v.setGravity(Gravity.CENTER_VERTICAL);
            v.setPadding(dp(12), 0, dp(12), 0);
            v.setMinimumHeight(dp(48));
            v.setBackground(touched());
            if (e.app != null && e.app.icon != null) {
                ImageView i = new ImageView(FilesActivity.this);
                i.setImageBitmap(e.app.icon);
                v.addView(i, new LinearLayout.LayoutParams(dp(28), dp(28)));
            } else {
                ImageView i = symbol(e.dir ? R.drawable.ic_folder : R.drawable.ic_file, e.dir ? 0xFFD99A1E : faint);
                v.addView(i, new LinearLayout.LayoutParams(dp(28), dp(28)));
            }
            LinearLayout words = new LinearLayout(FilesActivity.this);
            words.setOrientation(LinearLayout.VERTICAL);
            words.setPadding(dp(14), 0, 0, 0);
            words.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = text(14, ink);
            name.setText(e.name);
            name.setSingleLine();
            words.addView(name);
            if (!e.dir && e.size > 0) {
                TextView size = text(12, faint);
                size.setText(android.text.format.Formatter.formatShortFileSize(FilesActivity.this, e.size));
                size.setSingleLine();
                words.addView(size);
            }
            v.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
            v.setOnClickListener(x -> open(e));
            v.setOnLongClickListener(x -> {
                menu(e);
                return true;
            });
            return v;
        }
    };

    @Override
    public void onBackPressed() {
        if (!rel.isEmpty()) {
            up();
            return;
        }
        super.onBackPressed();
    }

    private void toDesktop() {
        startActivity(new Intent(this, MainActivity.class).setAction(Intent.ACTION_MAIN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    // ---- The views ----

    private void matchDrives() {
        matchChip(chipC, drive == 'C');
        if (chipD != null) matchChip(chipD, drive == 'D');
    }

    private void matchChip(TextView chip, boolean on) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(8));
        bg.setColor(on ? 0xFF1A73E8 : 0x26808080);
        chip.setBackground(bg);
        chip.setTextColor(on ? 0xFFFFFFFF : chipInk);
    }

    private TextView chip(String label) {
        TextView t = text(13, ink);
        chipInk = ink;
        t.setText(label);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(14), dp(6), dp(14), dp(6));
        return t;
    }

    private LinearLayout.LayoutParams chipSize() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMarginEnd(dp(8));
        return lp;
    }

    private LinearLayout shortcut(int icon, int label, Runnable r) {
        LinearLayout v = new LinearLayout(this);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setPadding(dp(12), 0, dp(12), 0);
        v.setBackground(touched());
        v.addView(symbol(icon, ink), new LinearLayout.LayoutParams(dp(20), dp(20)));
        TextView t = text(13, ink);
        t.setText(label);
        t.setPadding(dp(10), 0, 0, 0);
        v.addView(t);
        v.setOnClickListener(x -> r.run());
        return v;
    }

    private TextView text(int sp, int color) {
        TextView t = new TextView(this);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    private ImageView symbol(int what, int color) {
        ImageView i = new ImageView(this);
        i.setImageResource(what);
        i.setImageTintList(ColorStateList.valueOf(color));
        return i;
    }

    private GradientDrawable round(int color, int corner, int border) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(corner));
        if (border != 0) d.setStroke(Math.max(1, dp(1) / 2), border);
        return d;
    }

    private RippleDrawable touched() {
        return new RippleDrawable(ColorStateList.valueOf(ink & 0xFFFFFF | 0x22000000), null, round(0xFFFFFFFF, 6, 0));
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
