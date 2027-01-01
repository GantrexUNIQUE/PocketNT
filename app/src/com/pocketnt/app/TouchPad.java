package com.pocketnt.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The gamepad on the screen, like Winlator's: a stick and a D-pad on the left, another stick, the four buttons, the
 * shoulders and the triggers on the right. It is the first controller of Windows while it is on (Gamepads): a program
 * that finds an Xbox 360 controller, through XInput or as a HID device for DirectInput and raw input, works with it as
 * with a real one. A touch that is not on a control goes through to Windows.
 *
 * There are layouts (Standard, Compact, left-handed, Custom) and an editor: drag a control to move it, pinch it with
 * two fingers to change its size, then tap Done. The editor keeps the positions in the app's preferences.
 */
final class TouchPad extends View {
    static final String ON = "gamepad shown", SIZE = "gamepad size", ALPHA = "gamepad alpha";
    static final String LAYOUT = "gamepad layout", CUSTOM = "gamepad custom";
    static final int LAYOUTS = 4;  // 0 standard, 1 compact, 2 left-handed, 3 custom
    private static final int[] SIZES = {75, 100, 125};      // percent
    private static final int[] ALPHAS = {55, 80, 100};      // percent
    private static final int[] SIZE_NAMES = {R.string.gamepad_small, R.string.gamepad_medium, R.string.gamepad_large};
    private static final int[] ALPHA_NAMES = {R.string.gamepad_low, R.string.gamepad_medium, R.string.gamepad_high};
    private static final int[] LAYOUT_NAMES = {R.string.gamepad_layout_standard, R.string.gamepad_layout_compact,
            R.string.gamepad_layout_lefty, R.string.gamepad_layout_custom};

    private static final int STICK = 0, DPAD = 1, BUTTON = 2;
    private static final int RED = 0xFFE53935;

    // Where each control lies in the Standard layout, and its radius in units of the shorter side of the screen.
    private static final float[] BASE_X = {0.150f, 0.325f, 0.675f, 0.865f, 0.944f, 0.786f, 0.865f, 0.625f, 0.865f, 0.625f, 0.865f, 0.452f, 0.515f};
    private static final float[] BASE_Y = {0.700f, 0.750f, 0.750f, 0.769f, 0.690f, 0.690f, 0.611f, 0.125f, 0.125f, 0.285f, 0.285f, 0.125f, 0.125f};
    private static final float[] BASE_R = {0.095f, 0.087f, 0.095f, 0.060f, 0.060f, 0.060f, 0.060f, 0.060f, 0.060f, 0.060f, 0.060f, 0.051f, 0.051f};

    private static final class Ctl {
        final int kind;
        final String label;
        final int bit;        // XInput's bit of a button
        final int trigger;    // 1 left, 2 right, 0 no trigger
        int axis;             // for a stick: 0 left, 2 right
        float fx, fy, fs = 1; // layout: centre 0..1 and scale
        float cx, cy, r, hit, travel;
        int pointer = -1;
        int pinch = -1;       // the second finger of a pinch on this control
        float pinchDist, pinchScale;
        float lastX, lastY;
        boolean down;
        float tdx, tdy;
        int hat;

        Ctl(int kind, String label, int bit, int trigger) {
            this.kind = kind;
            this.label = label;
            this.bit = bit;
            this.trigger = trigger;
        }
    }

    private final List<Ctl> ctls = new ArrayList<>();
    private final Session session;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG), ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF(), doneRect = new RectF();
    private boolean room;
    private boolean editing;
    private boolean doneDown;
    private boolean layoutLoaded;

    TouchPad(Context ctx, Session session) {
        super(ctx);
        this.session = session;
        setFocusable(false);
        setFocusableInTouchMode(false);
        setContentDescription(ctx.getString(R.string.bar_gamepad));
        fill.setStyle(Paint.Style.FILL);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        ink.setTextAlign(Paint.Align.CENTER);
        ink.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        add(STICK, "", 0, 0).axis = 0;
        add(DPAD, "", 0, 0);
        add(STICK, "", 0, 0).axis = 2;
        add(BUTTON, "A", 0x1000, 0);
        add(BUTTON, "B", 0x2000, 0);
        add(BUTTON, "X", 0x4000, 0);
        add(BUTTON, "Y", 0x8000, 0);
        add(BUTTON, "LT", 0, 1);
        add(BUTTON, "RT", 0, 2);
        add(BUTTON, "LB", 0x100, 0);
        add(BUTTON, "RB", 0x200, 0);
        add(BUTTON, "Select", 0x20, 0);
        add(BUTTON, "Start", 0x10, 0);
        applyPreset(0);
    }

    private Ctl add(int kind, String label, int bit, int trigger) {
        Ctl c = new Ctl(kind, label, bit, trigger);
        ctls.add(c);
        return c;
    }

    private SharedPreferences prefs() {
        return getContext().getSharedPreferences("app", Context.MODE_PRIVATE);
    }

    boolean wanted() {
        return prefs().getBoolean(ON, false);
    }

    boolean editing() {
        return editing;
    }

    /**
     * Whether it is on. While it is on, its view stays there: only the menu bar and a keyboard keep its controls
     * out of the way, and never the editor. So the gamepad stays seen after the editor is closed.
     */
    void match(boolean room) {
        this.room = room;
        boolean on = wanted();
        if (!editing) {
            readLayout();
            place(getWidth(), getHeight());
        }
        setVisibility(on ? View.VISIBLE : View.GONE);
        Gamepads g = pads();
        if (g != null && g.virtualPadOn() != on) g.virtualPad(on);
        if ((!on || !room) && !editing) releaseAll();
        if (on) invalidate();
    }

    private Gamepads pads() {
        return session == null ? null : session.gamepads();
    }

    /** No button stays down when its finger is not seen going up. */
    void releaseAll() {
        boolean any = false;
        for (Ctl c : ctls) {
            if (!c.down && c.pointer < 0 && c.pinch < 0 && c.tdx == 0 && c.tdy == 0 && c.hat == 0) continue;
            any = true;
            clear(c);
        }
        if (any) {
            if (!editing) push();
            invalidate();
        }
    }

    private static void clear(Ctl c) {
        c.pointer = -1;
        c.pinch = -1;
        c.down = false;
        c.tdx = c.tdy = 0;
        c.hat = 0;
    }

    // ---- Layouts and the editor ----

    private void applyPreset(int preset) {
        for (int i = 0; i < ctls.size(); i++) {
            Ctl c = ctls.get(i);
            c.fx = BASE_X[i];
            c.fy = BASE_Y[i];
            c.fs = 1f;
            if (preset == 1) {  // compact: smaller and a little closer to the middle
                c.fx = 0.5f + (c.fx - 0.5f) * 0.90f;
                c.fy = 0.5f + (c.fy - 0.5f) * 0.84f;
                c.fs = 0.82f;
            } else if (preset == 2) {  // left-handed: left and right sides swapped
                c.fx = 1f - c.fx;
            }
        }
    }

    private void readLayout() {
        SharedPreferences p = prefs();
        int preset = Math.max(0, Math.min(LAYOUTS - 1, p.getInt(LAYOUT, 0)));
        applyPreset(preset);
        if (preset == 3) {
            for (String part : p.getString(CUSTOM, "").split(";")) {
                String[] f = part.split(":");
                if (f.length != 4) continue;
                try {
                    int i = Integer.parseInt(f[0]);
                    if (i < 0 || i >= ctls.size()) continue;
                    Ctl c = ctls.get(i);
                    c.fx = clamp(Float.parseFloat(f[1]), 0f, 1f);
                    c.fy = clamp(Float.parseFloat(f[2]), 0f, 1f);
                    c.fs = clamp(Float.parseFloat(f[3]), 0.35f, 2.5f);
                } catch (NumberFormatException e) {
                    // not one of ours
                }
            }
        }
        layoutLoaded = true;
    }

    private void keepCustom() {
        StringBuilder all = new StringBuilder();
        for (int i = 0; i < ctls.size(); i++) {
            Ctl c = ctls.get(i);
            all.append(i).append(':').append(String.format(Locale.US, "%.4f", c.fx)).append(':')
                    .append(String.format(Locale.US, "%.4f", c.fy)).append(':')
                    .append(String.format(Locale.US, "%.4f", c.fs)).append(';');
        }
        prefs().edit().putString(CUSTOM, all.toString()).putInt(LAYOUT, 3).apply();
    }

    /** Enters or leaves the editor. Leaving it keeps the layout as the user left it. */
    void setEditing(boolean on) {
        if (editing == on) return;
        editing = on;
        doneDown = false;
        if (on) {
            readLayout();
            for (Ctl c : ctls) clear(c);
            push();
        } else {
            keepCustom();
        }
        place(getWidth(), getHeight());
        invalidate();
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        if (!editing) readLayout();
        place(w, h);
    }

    /** Where each control is, for the size of the screen, the layout and the size chosen. */
    private void place(int w, int h) {
        if (w <= 0 || h <= 0) return;
        SharedPreferences p = prefs();
        float scale = SIZES[Math.max(0, Math.min(SIZES.length - 1, p.getInt(SIZE, 1)))] / 100f;
        float unit = Math.min(w, h) * scale;
        for (int i = 0; i < ctls.size(); i++) {
            Ctl c = ctls.get(i);
            c.cx = c.fx * w;
            c.cy = c.fy * h;
            c.r = BASE_R[i] * unit * c.fs;
            c.hit = c.r * (c.kind == STICK ? 1.4f : 1.25f);
            c.travel = c.kind == STICK ? c.r * 0.9f : 0f;
        }
    }

    // ---- Drawing ----

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!wanted() || ctls.isEmpty()) return;
        if (!room && !editing) return;  // the menu bar or a keyboard is in front
        SharedPreferences p = prefs();
        int alpha = (int) (255 * ALPHAS[Math.max(0, Math.min(ALPHAS.length - 1, p.getInt(ALPHA, 2)))] / 100f);
        int back = (int) (alpha * 0.46f), pressed = (int) (alpha * 0.78f), edge = (int) (alpha * 0.96f), pale = alpha;
        float d = getResources().getDisplayMetrics().density;
        line.setStrokeWidth(Math.max(2f, (editing ? 2.6f : 2f) * d));
        for (Ctl c : ctls) {
            int rim = editing ? RED : (c.down ? RED : w(edge));
            if (c.kind == STICK) {
                fill.setColor(w(back));
                canvas.drawCircle(c.cx, c.cy, c.r, fill);
                line.setColor(rim);
                canvas.drawCircle(c.cx, c.cy, c.r, line);
                float kx = c.cx + c.tdx, ky = c.cy + c.tdy, kr = c.r * 0.42f;
                fill.setColor(w(c.down ? pressed : (int) (alpha * 0.72f)));
                canvas.drawCircle(kx, ky, kr, fill);
                line.setColor(w(edge));
                canvas.drawCircle(kx, ky, kr, line);
            } else if (c.kind == DPAD) {
                int arm = (c.down && c.hat != 0) ? pressed : (int) (alpha * 0.72f);
                drawDpad(canvas, c, back, arm, rim, edge);
            } else {
                fill.setColor(w(c.down ? pressed : back));
                canvas.drawCircle(c.cx, c.cy, c.r, fill);
                line.setColor(rim);
                canvas.drawCircle(c.cx, c.cy, c.r, line);
                ink.setColor(w(pale));
                ink.setTextSize(c.label.length() > 2 ? c.r * 0.50f : c.r * 0.82f);
                canvas.drawText(c.label, c.cx, c.cy - (ink.descent() + ink.ascent()) / 2f, ink);
            }
        }
        if (editing) drawDone(canvas, d);
    }

    private void drawDone(Canvas canvas, float d) {
        float w = Math.min(getWidth() * 0.45f, 170 * d), h = 44 * d;
        float left = (getWidth() - w) / 2f, top = 18 * d;
        doneRect.set(left, top, left + w, top + h);
        fill.setColor(Color.argb(235, 229, 57, 53));
        canvas.drawRoundRect(doneRect, h / 2f, h / 2f, fill);
        line.setColor(Color.WHITE);
        line.setStrokeWidth(2 * d);
        canvas.drawRoundRect(doneRect, h / 2f, h / 2f, line);
        ink.setColor(Color.WHITE);
        ink.setTextSize(15 * d);
        canvas.drawText(getContext().getString(R.string.gamepad_done), doneRect.centerX(),
                doneRect.centerY() - (ink.descent() + ink.ascent()) / 2f, ink);
    }

    private static int w(int alpha) {
        return Color.argb(alpha, 255, 255, 255);
    }

    private void drawDpad(Canvas canvas, Ctl c, int back, int arm, int rim, int edge) {
        float r = c.r, hw = r * 0.30f;
        fill.setColor(w(back));
        canvas.drawCircle(c.cx, c.cy, r, fill);
        line.setColor(w(rim));
        canvas.drawCircle(c.cx, c.cy, r, line);
        rounded(canvas, c.cx - r * 0.92f, c.cy - hw, c.cx + r * 0.92f, c.cy + hw, hw, arm);
        rounded(canvas, c.cx - hw, c.cy - r * 0.92f, c.cx + hw, c.cy + r * 0.92f, hw, arm);
        line.setColor(w(edge));
        line.setStrokeWidth(Math.max(1.4f, 1.4f * getResources().getDisplayMetrics().density));
        rect.set(c.cx - r * 0.92f, c.cy - hw, c.cx + r * 0.92f, c.cy + hw);
        canvas.drawRoundRect(rect, hw, hw, line);
        rect.set(c.cx - hw, c.cy - r * 0.92f, c.cx + hw, c.cy + r * 0.92f);
        canvas.drawRoundRect(rect, hw, hw, line);
        fill.setColor(w(arm));
        if (c.hat == 1) canvas.drawRect(c.cx - hw, c.cy - r * 0.92f, c.cx + hw, c.cy, fill);
        else if (c.hat == 2) canvas.drawRect(c.cx - hw, c.cy, c.cx + hw, c.cy + r * 0.92f, fill);
        else if (c.hat == 4) canvas.drawRect(c.cx - r * 0.92f, c.cy - hw, c.cx, c.cy + hw, fill);
        else if (c.hat == 8) canvas.drawRect(c.cx, c.cy - hw, c.cx + r * 0.92f, c.cy + hw, fill);
    }

    private void rounded(Canvas canvas, float l, float t, float r, float b, float rad, int alpha) {
        fill.setColor(w(alpha));
        rect.set(l, t, r, b);
        canvas.drawRoundRect(rect, rad, rad, fill);
    }

    // ---- Touches ----

    private Ctl hit(float x, float y) {
        for (Ctl c : ctls) {
            if (Math.hypot(x - c.cx, y - c.cy) <= c.hit) return c;
        }
        return null;
    }

    private Ctl byPointer(int id) {
        for (Ctl c : ctls) if (c.pointer == id) return c;
        return null;
    }

    private Ctl byPinch(int id) {
        for (Ctl c : ctls) if (c.pinch == id) return c;
        return null;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!wanted() || !(room || editing)) return false;
        if (editing) return editTouch(e);
        Gamepads g = pads();
        if (g != null && !g.virtualPadOn()) g.virtualPad(true);
        boolean handled = false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                int at = e.getActionIndex();
                Ctl c = hit(e.getX(at), e.getY(at));
                if (c != null) {
                    clear(c);
                    c.pointer = e.getPointerId(at);
                    c.down = true;
                    handled = true;
                }
                break;
            }
            case MotionEvent.ACTION_MOVE: {
                for (int i = 0; i < e.getPointerCount(); i++) {
                    Ctl c = byPointer(e.getPointerId(i));
                    if (c == null) continue;
                    float x = e.getX(i), y = e.getY(i);
                    if (c.kind == STICK) {
                        float dx = x - c.cx, dy = y - c.cy;
                        float d = (float) Math.hypot(dx, dy);
                        if (d > c.travel) {
                            dx *= c.travel / d;
                            dy *= c.travel / d;
                        }
                        c.tdx = dx;
                        c.tdy = dy;
                    } else if (c.kind == DPAD) {
                        float dx = x - c.cx, dy = y - c.cy;
                        int hat = 0;
                        if (Math.hypot(dx, dy) > c.r * 0.28f) {
                            if (Math.abs(dx) > Math.abs(dy)) hat = dx < 0 ? 4 : 8;
                            else hat = dy < 0 ? 1 : 2;
                        }
                        c.hat = hat;
                    }
                    handled = true;
                }
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP: {
                Ctl c = byPointer(e.getPointerId(e.getActionIndex()));
                if (c != null) {
                    clear(c);
                    handled = true;
                }
                break;
            }
            case MotionEvent.ACTION_CANCEL: {
                for (Ctl c : ctls) if (c.pointer >= 0) clear(c);
                handled = true;
                break;
            }
        }
        if (handled) {
            push();
            invalidate();
        }
        return handled;
    }

    /** Editing: drag a control to move it, two fingers on one to resize it, Done saves. */
    private boolean editTouch(MotionEvent e) {
        int w = getWidth(), h = getHeight();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                int at = e.getActionIndex();
                int id = e.getPointerId(at);
                float x = e.getX(at), y = e.getY(at);
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN && doneRect.contains(x, y)) {
                    doneDown = true;
                    invalidate();
                    return true;
                }
                Ctl c = hit(x, y);
                if (c == null) return true;
                if (c.pointer < 0) {
                    c.pointer = id;
                    c.down = true;
                    c.lastX = x;
                    c.lastY = y;
                } else if (c.pinch < 0) {
                    int first = e.findPointerIndex(c.pointer);
                    if (first >= 0) {
                        c.pinch = id;
                        c.pinchDist = (float) Math.hypot(x - e.getX(first), y - e.getY(first));
                        c.pinchScale = c.fs;
                    }
                }
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                boolean any = false;
                for (int i = 0; i < e.getPointerCount(); i++) {
                    int id = e.getPointerId(i);
                    float x = e.getX(i), y = e.getY(i);
                    Ctl c = byPinch(id);
                    if (c == null) c = byPointer(id);
                    if (c == null) continue;
                    any = true;
                    int first = c.pinch >= 0 ? e.findPointerIndex(c.pinch) : -1;
                    if (c.pinch >= 0 && first >= 0 && c.pinchDist > 1) {
                        float d = (float) Math.hypot(x - e.getX(first), y - e.getY(first));
                        c.fs = clamp(c.pinchScale * d / c.pinchDist, 0.35f, 2.5f);
                    } else if (w > 0 && h > 0) {
                        c.fx = clamp(c.fx + (x - c.lastX) / w, 0f, 1f);
                        c.fy = clamp(c.fy + (y - c.lastY) / h, 0f, 1f);
                        c.lastX = x;
                        c.lastY = y;
                    }
                }
                if (any) {
                    place(w, h);
                    invalidate();
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP: {
                int id = e.getPointerId(e.getActionIndex());
                if (e.getActionMasked() == MotionEvent.ACTION_UP && doneDown) {
                    doneDown = false;
                    setEditing(false);
                    return true;
                }
                Ctl pinch = byPinch(id);
                if (pinch != null) pinch.pinch = -1;
                Ctl c = byPointer(id);
                if (c != null) {
                    c.pointer = -1;
                    c.pinch = -1;
                    c.down = false;
                    c.lastX = c.lastY = 0;
                }
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_CANCEL: {
                doneDown = false;
                for (Ctl c : ctls) clear(c);
                invalidate();
                return true;
            }
        }
        return true;
    }

    /** Hands the whole state to Gamepads, which tells Windows when something has changed. */
    private void push() {
        Gamepads g = pads();
        if (g == null) return;
        int keys = 0, hat = 0, lt = 0, rt = 0;
        int[] sticks = new int[4];
        for (Ctl c : ctls) {
            if (c.kind == STICK) {
                float nx = c.travel <= 0 || editing ? 0 : c.tdx / c.travel, ny = c.travel <= 0 || editing ? 0 : c.tdy / c.travel;
                if (Math.hypot(nx, ny) < 0.10f) nx = ny = 0;
                sticks[c.axis] = Math.round(nx * 32767);
                sticks[c.axis + 1] = Math.round(-ny * 32767);
                continue;
            }
            if (!c.down || editing) continue;
            if (c.trigger == 1) lt = 255;
            else if (c.trigger == 2) rt = 255;
            else if (c.kind == DPAD) hat |= c.hat;
            else keys |= c.bit;
        }
        g.setVirtualState(keys | hat, lt, rt, sticks[0], sticks[1], sticks[2], sticks[3]);
    }

    @Override
    protected void onDetachedFromWindow() {
        if (editing) setEditing(false);
        releaseAll();
        Gamepads g = pads();
        if (g != null && g.virtualPadOn()) g.virtualPad(false);
        super.onDetachedFromWindow();
    }

    // ---- What the user chose ----

    static void choose(Activity a, Runnable changed, Runnable onEdit) {
        SharedPreferences p = a.getSharedPreferences("app", Context.MODE_PRIVATE);
        float d = a.getResources().getDisplayMetrics().density;
        int pad = Math.round(16 * d);
        ScrollView scroll = new ScrollView(a);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);

        CheckBox on = new CheckBox(a);
        on.setText(R.string.bar_gamepad);
        on.setChecked(p.getBoolean(ON, false));
        box.addView(on);

        // The layout, size and visibility of the controls are in the editor now (drag to move, pinch to resize).
        final int[] layout = {Math.max(0, Math.min(LAYOUTS - 1, p.getInt(LAYOUT, 0)))};
        final int[] size = {Math.max(0, Math.min(SIZES.length - 1, p.getInt(SIZE, 1)))};
        final int[] alpha = {Math.max(0, Math.min(ALPHAS.length - 1, p.getInt(ALPHA, 2)))};
        final int[] COLORS = {0xFF3B82F6, 0xFFEF4444, 0xFF22C55E, 0xFFA855F7, 0xFFF97316, 0xFFFFFFFF};
        final String[] COLOR_NAMES = {"Blue", "Red", "Green", "Purple", "Orange", "White"};
        int colorVal = p.getInt("gamepad color", 0xFF3B82F6);
        int colorIdx = 0;
        for (int i = 0; i < COLORS.length; i++) if (COLORS[i] == colorVal) colorIdx = i;
        final int[] color = {colorIdx};

        TextView note = new TextView(a);
        note.setText(R.string.gamepad_about);
        note.setTextSize(12);
        note.setAlpha(0.75f);
        note.setPadding(0, pad / 2, 0, 0);
        box.addView(note);

        TextView editNote = new TextView(a);
        editNote.setText(R.string.gamepad_edit_about);
        editNote.setTextSize(12);
        editNote.setAlpha(0.75f);
        editNote.setPadding(0, pad / 4, 0, 0);
        box.addView(editNote);

        // Color of the gamepad (applies to the on-screen VirtualGamepad).
        TextView colorLabel = new TextView(a);
        colorLabel.setText("Color: " + COLOR_NAMES[color[0]]);
        colorLabel.setTextSize(14);
        colorLabel.setPadding(0, pad / 2, 0, 0);
        colorLabel.setOnClickListener(v -> {
            color[0] = (color[0] + 1) % COLOR_NAMES.length;
            colorLabel.setText("Color: " + COLOR_NAMES[color[0]]);
        });
        box.addView(colorLabel);

        scroll.addView(box);

        AlertDialog.Builder b = new AlertDialog.Builder(a).setTitle(R.string.bar_gamepad).setView(scroll)
                .setPositiveButton(R.string.display_apply, (dialog, which) -> {
                    p.edit().putBoolean(ON, on.isChecked()).putInt(SIZE, size[0]).putInt(ALPHA, alpha[0])
                            .putInt(LAYOUT, layout[0]).putInt("gamepad color", COLORS[color[0]]).apply();
                    if (changed != null) changed.run();
                })
                .setNegativeButton(R.string.cancel, null);
        if (onEdit != null) b.setNeutralButton(R.string.gamepad_edit, (dialog, which) -> {
            p.edit().putBoolean(ON, true).putInt(SIZE, size[0]).putInt(ALPHA, alpha[0]).putInt(LAYOUT, layout[0]).putInt("gamepad color", COLORS[color[0]]).apply();
            if (changed != null) changed.run();
            onEdit.run();
        });
        b.show();
    }

    private static void choices(Activity a, LinearLayout box, int title, int[] names, final int[] chosen, int pad) {
        TextView label = new TextView(a);
        label.setText(title);
        label.setTextSize(13);
        label.setPadding(0, pad / 2, 0, 0);
        box.addView(label);
        RadioGroup group = new RadioGroup(a);
        for (int i = 0; i < names.length; i++) {
            RadioButton b = new RadioButton(a);
            b.setId(i + 1);
            b.setText(names[i]);
            if (i == chosen[0]) group.check(i + 1);
            group.addView(b);
        }
        group.setOnCheckedChangeListener((g, id) -> {
            if (id > 0 && id <= names.length) chosen[0] = id - 1;
        });
        box.addView(group);
    }
}
