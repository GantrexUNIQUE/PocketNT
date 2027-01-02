package com.pocketnt.app;

import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;

/**
 * One window of a Windows program, as an Android window of its own: with its own card among the recent
 * apps, in split screen, and from a shortcut on the home screen. Not exported: only this app, and the
 * shortcuts the user made with it, can have programs started.
 */
public final class ProgramActivity extends PanelActivity {
    private static final String RUN = "com.pocketnt.app.RUN", PROGRAM = "program",
            TARGET = "target", NAME = "name", BACK = "back";  // `back`: Start or Files, where to go when the window ends

    private long hwnd;
    private Link view;
    private SurfaceView screen;  // under the panel: direct present of a Vulkan program draws there
    private DirectScreen direct;
    private View waiting;
    private AlertDialog late;  // no window yet
    private boolean free;  // the window goes on without this activity
    private int resOverride = -1;  // the screen resolution chosen for this program; -1: the desktop's

    /** Shows a window that is there, or goes to where it is shown. */
    static void open(Context from, long hwnd) {
        from.startActivity(new Intent(from, ProgramActivity.class).setData(Uri.parse("pocketnt://window/" + hwnd))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT));
    }

    long hwnd() {
        return hwnd;
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        session.attach(this);
        Uri data = getIntent().getData();
        String program = getIntent().getStringExtra(PROGRAM);
        if (data != null && "window".equals(data.getHost()) && session.running()) {
            Session.Window w = session.window(Long.parseLong(data.getLastPathSegment()));
            if (w != null) {
                makePanel();
                show(w);
                return;
            }
        }
        if (program == null || !session.kernel.installed()) {  // of a Windows that ended
            finishAndRemoveTask();
            return;
        }
        String target = getIntent().getStringExtra(TARGET), name = getIntent().getStringExtra(NAME);
        String flags = getIntent().getStringExtra(ProgramOptions.EXTRA_ARGS);
        resOverride = getIntent().getIntExtra(ProgramOptions.EXTRA_RES, -1);
        Session.Window there = target == null ? null : session.windowOf(target);
        if (there != null) {  // as Android does with an app that runs
            session.bringUp(this, there.hwnd);
            finishAndRemoveTask();
            return;
        }
        makePanel();
        TextView t = text(getString(R.string.starting, name != null ? name : program.substring(program.lastIndexOf('\\') + 1)), 16, 0xFFCFD8DC);
        waiting = t;
        ((FrameLayout) panel.getParent()).addView(t, 1, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        panel.post(() -> Gpu.ask(this, () -> {
            if (isDestroyed() || panel == null) return;
            try {
                boolean ran = session.running();
                int[] size = desktopSize();
                // Without the desktop's shell: only what the program itself needs.
                session.start(Math.max(size[0], size[1]), Math.min(Math.max(size[0], size[1]), Math.max(600, Math.min(size[0], size[1]))), desktopDpi(), false);
                session.startFor(this, withArgs(program, target, flags), target != null ? target : program);
                main.postDelayed(noWindow, ran ? 20000 : 60000);
            } catch (IOException e) {
                showLost(R.string.not_started, e.getMessage(), null);
            }
        }));
    }

    /** A program can fail to start, or go on in a window that was there: then none comes, and nothing tells. */
    private final Runnable noWindow = this::askToWait;

    private void askToWait() {
        if (hwnd != 0 || isFinishing() || isDestroyed() || !session.running()) return;
        String name = getIntent().getStringExtra(NAME), program = getIntent().getStringExtra(PROGRAM);
        if (name == null) name = program.substring(program.lastIndexOf('\\') + 1);
        late = new AlertDialog.Builder(this).setMessage(getString(R.string.no_window_yet, name)).setCancelable(false)
                .setPositiveButton(R.string.slow_wait, (d, w) -> main.postDelayed(noWindow, 20000))
                .setNegativeButton(R.string.bar_desktop, (d, w) -> toDesktop()).show();
    }

    private void makePanel() {
        showPanel();
        makeBar();
        // A surface under the panel where a Vulkan program of this window draws its frames straight (direct
        // present). Without one the frames come as the composed picture, as before.
        screen = new SurfaceView(this);
        ((FrameLayout) panel.getParent()).addView(screen, 0, new FrameLayout.LayoutParams(-1, -1));
        screen.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(SurfaceHolder h) {
                if (direct != null) direct.surfaceReady();
            }
            @Override public void surfaceChanged(SurfaceHolder h, int format, int width, int height) {
                if (direct != null) direct.surfaceReady();
            }
            @Override public void surfaceDestroyed(SurfaceHolder h) {
                if (direct != null) direct.surfaceLost();
            }
        });
    }

    /** A Vulkan program of this window draws straight on the screen, or stops. */
    @Override
    public void onDirect(boolean on) {
        panel.setDirect(on);
    }

    /** What this window's program draws with, for the counters on the screen. */
    void setApi(int api) {
        Hud.setApi(api);
    }

    /** The screen resolution chosen for this program, in place of the desktop's. */
    @Override
    protected int savedResScale() {
        return resOverride >= 0 ? resOverride : super.savedResScale();
    }

    /** The program with its arguments, one per tab as the session host wants them. */
    private static String withArgs(String program, String target, String flags) {
        if (flags == null || flags.trim().isEmpty()) return program;
        String base = program;
        // A shortcut of Start's list: the arguments go to the program that it opens, when it is known.
        if (program.startsWith("pntshell.exe\trun\t") && target != null && !target.equals(program))
            base = "pntshell.exe\trun\t" + target;
        StringBuilder out = new StringBuilder(base);
        StringBuilder word = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i <= flags.length(); i++) {
            char c = i < flags.length() ? flags.charAt(i) : ' ';
            if (c == '"') quoted = !quoted;
            else if (!quoted && Character.isWhitespace(c)) {
                if (word.length() > 0) {
                    out.append('\t').append(word);
                    word.setLength(0);
                }
            } else word.append(c);
        }
        return out.toString();
    }

    @Override
    protected void fillBar() {
        barTile(R.string.bar_desktop, R.drawable.ic_menu_display, 0xFFC2410C, this::toDesktop);
        barTile(R.string.bar_keyboard, R.drawable.ic_menu_keyboard, 0xFF0067C0, this::togglePcKeyboard);
        barButton(R.string.bar_android_keyboard, R.drawable.ic_menu_keyboard, this::androidKeyboard);
        addKeysButton();
        addHudButton();
        addGamepadButton();
        barTile(R.string.bar_mouse, R.drawable.ic_menu_mouse, 0xFF7A4FD0, this::toggleMouseMode);
        barTile(R.string.bar_shortcut, R.drawable.ic_menu_home, 0xFF0F7B4F, this::addShortcut);
        barTile(R.string.bar_taskmgr, R.drawable.ic_menu_chip, 0xFF5B4BC4, this::openTaskManager);
        barTile(R.string.help, R.drawable.ic_menu_help, 0xFF0E7490, () -> Help.show(this));
        addAwakeButton();

        addKeyboardSwitches();
        // addScreenKeysButton();  // removed: the gamepad is driven by the floating button and its menu
        addDockButton();
        addCaptureButton();
        addHelpSettings();
    }

    /** The window is there. */
    void show(Session.Window w) {
        hwnd = w.hwnd;
        main.removeCallbacks(noWindow);
        if (late != null) late.dismiss();
        if (waiting != null) waiting.setVisibility(View.GONE);
        describe(w);
        int[] size = desktopSize();
        view = new Link(session.kernel.socket(), hwnd, size[0], size[1], this);
        direct = new DirectScreen(session.kernel.socket(), hwnd, screen);
        view.direct = direct;
        direct.surfaceReady();
        Hud.setApi(w.api);
        panel.attach(view, desktopDpi());
        if (hasWindowFocus()) view.focus();
        panel.post(this::onSize);
    }

    /** The card among the recent apps. */
    void describe(Session.Window w) {
        setTitle(w.title);
        setTaskDescription(new ActivityManager.TaskDescription(w.title, w.icon));
    }

    @Override
    protected Link link() {
        return view;
    }

    @Override
    protected void onSize() {
        if (view == null) return;
        if (!isShown()) {  // the desktop, or another program, has the screen for itself
            view.size(0, 0);
            return;
        }
        // The window has buttons in its corners. Beside it the screen stays black.
        int[] size = desktopSize();
        int side = size[0] > 0 ? edge() * panel.getWidth() / size[0] : 0;
        if (size[0] > 0) view.size(size[0], size[1]);
        placePanel(side);  // if the margins change, this is called once more
    }

    private void toDesktop() {
        free = true;
        startActivity(new Intent(this, MainActivity.class).setAction(Intent.ACTION_MAIN));
        finishAndRemoveTask();
    }

    private void addShortcut() {
        Session.Window w = session.window(hwnd);
        if (w == null) return;
        makeShortcut(this, w);
    }

    /** Our task manager, over the screen, at any time. */
    private void openTaskManager() {
        showTaskManager();
    }

    /** The activity to go back to when the window ends: Start or Files. */
    static Intent back(Intent i, Context from) {
        if (from instanceof AppsActivity) i.putExtra(BACK, "apps");
        else if (from instanceof FilesActivity) i.putExtra(BACK, "files");
        return i;
    }

    /** Starts a program in a window of its own. */
    static Intent starter(Context ctx, String program) {
        return new Intent(RUN, Uri.parse("pocketnt://program/" + Uri.encode(program)), ctx, ProgramActivity.class)
                .putExtra(PROGRAM, program).addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
    }

    /** A program or file straight from a folder, instead of Start's list. `target` is the program that shows its window, when known. */
    static Intent starterPath(Context ctx, String program, String target, String name) {
        Intent i = starter(ctx, program);
        if (target != null) i.putExtra(TARGET, target);
        if (name != null) i.putExtra(NAME, name);
        return i;
    }

    /** The same for one from the list of programs, which the shell opens: a shortcut can have arguments. */
    static Intent starter(Context ctx, WindowsApps.App a) {
        // run, not start: without the desktop's shell there is no taskbar to ask, and start would wait for one.
        return starter(ctx, "pntshell.exe\trun\t" + a.path).putExtra(TARGET, a.target).putExtra(NAME, a.name);
    }

    static void makeShortcut(Context ctx, Session.Window w) {
        String name = w.file().replaceAll("(?i)\\.exe$", "");
        // "Untitled - Notepad": the program's name is mostly the last part.
        String[] parts = w.title.split(" [-–—] ");
        String label = parts.length > 1 ? parts[parts.length - 1] : name;
        pin(ctx, w.program, label, w.icon, starter(ctx, w.program));
    }

    /** Start by itself, which the app's own icon offers when it is held, and which can have one of its own. */
    private static ShortcutInfo apps(Context ctx) {
        return new ShortcutInfo.Builder(ctx, "start").setShortLabel(ctx.getString(R.string.apps_title))
                .setLongLabel(ctx.getString(R.string.apps_title)).setIcon(Icon.createWithResource(ctx, R.drawable.ic_start))
                .setIntent(new Intent(Intent.ACTION_MAIN, null, ctx, AppsActivity.class)).build();
    }

    static void offerApps(Context ctx) {
        ShortcutManager m = ctx.getSystemService(ShortcutManager.class);
        try {
            if (m != null) m.setDynamicShortcuts(java.util.Collections.singletonList(apps(ctx)));
        } catch (IllegalStateException e) {  // before the phone is unlocked for the first time
            android.util.Log.i(Kernel.TAG, "shortcuts: " + e);
        }
    }

    static void pinApps(Context ctx) {
        pin(ctx, apps(ctx));
    }

    /** Start's icon among Android's apps. Its class keeps the name of the package it is written in, also in an app with another id. */
    private static ComponentName listed(Context ctx) {
        return new ComponentName(ctx, "com.pocketnt.app.StartIcon");
    }

    static boolean appsListed(Context ctx) {
        return ctx.getPackageManager().getComponentEnabledSetting(listed(ctx)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
    }

    /** Android keeps this, also when the app is updated. */
    static void listApps(Context ctx, boolean on) {
        ctx.getPackageManager().setComponentEnabledSetting(listed(ctx),
                on ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED : PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP);
    }

    private static void pin(Context ctx, ShortcutInfo what) {
        ShortcutManager m = ctx.getSystemService(ShortcutManager.class);
        if (m == null || !m.isRequestPinShortcutSupported()) Toast.makeText(ctx, R.string.no_shortcuts, Toast.LENGTH_LONG).show();
        else m.requestPinShortcut(what, null);
    }

    static void pin(Context ctx, String program, String label, Bitmap picture, Intent i) {
        Icon icon = picture == null ? Icon.createWithResource(ctx, R.drawable.ic_launcher)
                : Icon.createWithBitmap(Bitmap.createScaledBitmap(picture, 144, 144, true));
        pin(ctx, new ShortcutInfo.Builder(ctx, "program:" + program).setShortLabel(label)
                .setLongLabel(label).setIcon(icon).setIntent(i).build());
    }

    @Override
    public void onWindowGone() {
        main.post(this::windowEnded);
    }

    /** The program closed its window: back to Start or Files, unless another window is still open. */
    private void windowEnded() {
        String back = getIntent().getStringExtra(BACK);
        boolean others = session.otherProgram(this);
        finishAndRemoveTask();
        if (free || others || back == null) return;
        Intent i = new Intent(this, "files".equals(back) ? FilesActivity.class : AppsActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
    }

    @Override
    public void onWindowMinimized() {
        main.post(() -> moveTaskToBack(true));
    }

    @Override
    public void onBackPressed() {
        if (hideTaskPanel()) return;
        if (backIsEscape()) return;
        if (bar != null && bar.getVisibility() == View.VISIBLE) bar.setVisibility(View.GONE);
        else if (hideKeysRow()) return;
        else if (backForKeyboard()) return;
        else moveTaskToBack(true);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        main.removeCallbacks(noWindow);
        if (late != null) late.dismiss();
        // Its card was swiped away: the window closes, as with its button.
        if (isFinishing() && !displayGone() && !free && hwnd != 0 && session.link() != null) session.link().closeWindow(hwnd);
        if (direct != null) direct.surfaceLost();
        if (view != null) view.close();
        if (hwnd != 0) Hud.setApi(0);
        session.detach(this);
    }
}
