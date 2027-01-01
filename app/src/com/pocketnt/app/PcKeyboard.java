package com.pocketnt.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.util.SparseArray;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

/**
 * A full PC keyboard on the screen, like the one of DroidDeck: rows of keys that send Windows keys
 * straight to the session, without Android's input method. Ctrl, Alt, Shift and Win are sticky:
 * a tap holds one for the next key, a second tap locks it, a third lets it go. Any other key goes
 * down when the finger touches it and up when the finger leaves it, and repeats while it is held,
 * as a keyboard's key does; a finger that slides to another key lets the first go and presses that.
 */
final class PcKeyboard extends View {
    private static final int NORMAL = 0, MODIFIER = 1, CAPS = 2;
    private static final int SHIFT_BIT = 1, CTRL_BIT = 2, ALT_BIT = 4, WIN_BIT = 8;
    private static final int VK_CAPITAL = 0x14;
    private static final int REPEAT_AFTER_MS = 500, REPEAT_MS = 40;

    private static final class Key {
        final String label;
        final int vk, kind;
        final float width;

        Key(String label, int vk, float width, int kind) {
            this.label = label;
            this.vk = vk;
            this.width = width;
            this.kind = kind;
        }
    }

    private static Key k(String label, int vk) {
        return new Key(label, vk, 1, NORMAL);
    }

    private static Key k(String label, int vk, float width) {
        return new Key(label, vk, width, NORMAL);
    }

    private static Key mod(String label, int vk, float width) {
        return new Key(label, vk, width, MODIFIER);
    }

    private static final Key[][] ROWS = {
        {
            k("Esc", 0x1B, 1.2f),
            k("1", '1'), k("2", '2'), k("3", '3'), k("4", '4'), k("5", '5'),
            k("6", '6'), k("7", '7'), k("8", '8'), k("9", '9'), k("0", '0'),
            k("-", 0xBD), k("=", 0xBB), k("\u232b", 0x08, 1.8f),
        },
        {
            k("Tab", 0x09, 1.5f),
            k("Q", 'Q'), k("W", 'W'), k("E", 'E'), k("R", 'R'), k("T", 'T'),
            k("Y", 'Y'), k("U", 'U'), k("I", 'I'), k("O", 'O'), k("P", 'P'),
            k("[", 0xDB), k("]", 0xDD), k("\\", 0xDC, 1.5f),
        },
        {
            new Key("Caps", VK_CAPITAL, 1.7f, CAPS),
            k("A", 'A'), k("S", 'S'), k("D", 'D'), k("F", 'F'), k("G", 'G'),
            k("H", 'H'), k("J", 'J'), k("K", 'K'), k("L", 'L'), k(";", 0xBA), k("'", 0xDE),
            k("Enter", 0x0D, 2.3f),
        },
        {
            mod("Shift", 0x10, 2.2f),
            k("Z", 'Z'), k("X", 'X'), k("C", 'C'), k("V", 'V'), k("B", 'B'),
            k("N", 'N'), k("M", 'M'), k(",", 0xBC), k(".", 0xBE), k("/", 0xBF),
            mod("Shift", 0x10, 2.8f),
        },
        {
            mod("Ctrl", 0x11, 1.2f), mod("Win", 0x5B, 1.2f), mod("Alt", 0x12, 1.2f),
            k("Space", 0x20, 6.6f), mod("Alt", 0x12, 1.2f),
            k("\u2190", 0x25, 0.75f), k("\u2191", 0x26, 0.75f),
            k("\u2193", 0x28, 0.75f), k("\u2192", 0x27, 0.75f),
            k("Del", 0x2E, 1.2f),
        },
    };
    // Where each modifier's state lives: Shift, Ctrl, Alt, Win.
    private static final int[] MOD_VKS = {0x10, 0x11, 0x12, 0x5B};
    private static final int[] MOD_BITS = {SHIFT_BIT, CTRL_BIT, ALT_BIT, WIN_BIT};

    private final PanelView panel;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int[] mods = new int[4];  // 0 off, 1 for the next key, 2 locked
    private boolean capsOn;
    private final SparseArray<int[]> pressed = new SparseArray<>();  // pointer -> {key index, modifiers given}
    private int[] holdCount = new int[0];  // fingers on each key
    private long[] repeatAt = new long[0];  // when the key comes again
    private boolean repeating;
    private int keyRectCount = 0;
    private RectF[] rects;
    private int[] rowOf, indexOf;
    private final float density;

    private int back, edge, ink, keyFill, wheel, accent, onAccent;

    PcKeyboard(Context ctx, PanelView panel) {
        super(ctx);
        this.panel = panel;
        density = ctx.getResources().getDisplayMetrics().density;
        fill.setStyle(Paint.Style.FILL);
        line.setStyle(Paint.Style.STROKE);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(11 * ctx.getResources().getDisplayMetrics().scaledDensity);
        setFocusable(false);
        setFocusableInTouchMode(false);
        setClickable(true);
        setContentDescription("PC keyboard");
        color();
    }

    void color() {
        back = getContext().getColor(R.color.keys);
        edge = getContext().getColor(R.color.dock_line);
        ink = getContext().getColor(R.color.dock_ink);
        keyFill = getContext().getColor(R.color.dock_key);
        wheel = getContext().getColor(R.color.dock_wheel);
        accent = getContext().getColor(R.color.accent);
        onAccent = getContext().getColor(R.color.on_accent);
        invalidate();
    }

    private float dp(float v) {
        return v * density;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int h = Math.round(dp(5 * 32 + 8));
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), resolveSize(h, heightSpec));
    }

    private void layoutKeys() {
        float pad = dp(3), gap = dp(2), top = pad;
        float w = getWidth() - 2 * pad;
        float rowH = (getHeight() - 2 * pad) / ROWS.length;
        int total = 0;
        for (Key[] row : ROWS) total += row.length;
        if (rects == null || rects.length != total) {
            rects = new RectF[total];
            rowOf = new int[total];
            indexOf = new int[total];
            holdCount = new int[total];
            repeatAt = new long[total];
            for (int i = 0; i < total; i++) rects[i] = new RectF();
        }
        int n = 0;
        for (int r = 0; r < ROWS.length; r++) {
            float sum = 0;
            for (Key key : ROWS[r]) sum += key.width;
            float unit = (w - gap * (ROWS[r].length - 1)) / sum;
            float x = pad;
            float y = top + r * rowH;
            for (int i = 0; i < ROWS[r].length; i++) {
                Key key = ROWS[r][i];
                float kw = key.width * unit;
                rects[n].set(x, y + gap / 2, x + kw, y + rowH - gap / 2);
                rowOf[n] = r;
                indexOf[n] = i;
                n++;
                x += kw + gap;
            }
        }
        keyRectCount = n;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        layoutKeys();
        canvas.drawColor(back);
        for (int i = 0; i < keyRectCount; i++) {
            Key key = ROWS[rowOf[i]][indexOf[i]];
            RectF r = rects[i];
            int state = stateOf(key);
            boolean held = i < holdCount.length && holdCount[i] > 0;
            boolean lit = state == 2 || (key.kind == CAPS && capsOn) || held;
            boolean once = state == 1;
            fill.setColor(lit ? accent : keyFill);
            line.setColor(lit || once ? accent : edge);
            line.setStrokeWidth(dp(lit ? 1.4f : 1));
            float round = dp(6);
            canvas.drawRoundRect(r, round, round, fill);
            canvas.drawRoundRect(r, round, round, line);
            boolean space = key.vk == 0x20 && key.kind == NORMAL;
            text.setColor(lit ? onAccent : ink);
            text.setTextSize((space ? 10 : 11) * getResources().getDisplayMetrics().scaledDensity);
            Paint.FontMetrics fm = text.getFontMetrics();
            canvas.drawText(key.label, r.centerX(), r.centerY() - (fm.ascent + fm.descent) / 2f, text);
        }
    }

    private int stateOf(Key key) {
        if (key.kind != MODIFIER) return 0;
        for (int m = 0; m < MOD_VKS.length; m++) if (MOD_VKS[m] == key.vk) return mods[m];
        return 0;
    }

    private int keyAt(float x, float y) {
        for (int i = 0; i < keyRectCount; i++) if (rects[i].contains(x, y)) return i;
        return -1;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        layoutKeys();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                int idx = e.getActionIndex();
                down(e.getPointerId(idx), e.getX(idx), e.getY(idx));
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                for (int i = 0; i < e.getPointerCount(); i++) {
                    int id = e.getPointerId(i);
                    if (pressed.get(id) != null) moveTo(id, e.getX(i), e.getY(i));
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP: {
                int id = e.getPointerId(e.getActionIndex());
                release(id);
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                releaseAll();
                return true;
            default:
                return true;
        }
    }

    /** A finger comes down: a modifier changes its state, any other key goes down. */
    private void down(int id, float x, float y) {
        int at = keyAt(x, y);
        pressed.put(id, new int[] {-1, 0});
        if (at < 0) return;
        Key key = ROWS[rowOf[at]][indexOf[at]];
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        if (key.kind != NORMAL) {
            trigger(key);
            return;
        }
        pressAt(id, at);
    }

    /** A finger slides from one key to another, or onto none. */
    private void moveTo(int id, float x, float y) {
        int[] state = pressed.get(id);
        if (state == null) return;
        int at = keyAt(x, y);
        if (state[0] == at) return;
        releaseHeld(state);
        if (at >= 0 && ROWS[rowOf[at]][indexOf[at]].kind == NORMAL) pressAt(id, at);
    }

    private void pressAt(int id, int at) {
        int[] state = pressed.get(id);
        if (state == null) return;
        state[0] = at;
        state[1] = activeMods();
        if (holdCount[at]++ == 0) {
            panel.pcKeyDown(ROWS[rowOf[at]][indexOf[at]].vk, state[1]);
            repeatAt[at] = SystemClock.uptimeMillis() + REPEAT_AFTER_MS;
        }
        if (!repeating) {
            repeating = true;
            postDelayed(repeatHeld, REPEAT_AFTER_MS);
        }
        invalidate();
    }

    private void release(int id) {
        int[] state = pressed.get(id);
        if (state != null) releaseHeld(state);
        pressed.remove(id);
    }

    private void releaseHeld(int[] state) {
        int at = state[0];
        state[0] = -1;
        if (at >= 0 && at < holdCount.length && --holdCount[at] <= 0) {
            holdCount[at] = 0;
            panel.pcKeyUp(ROWS[rowOf[at]][indexOf[at]].vk, state[1]);
        }
        state[1] = 0;
        invalidate();
    }

    /** No key stays down when its finger is not seen going up. */
    private void releaseAll() {
        removeCallbacks(repeatHeld);
        repeating = false;
        for (int i = 0; i < pressed.size(); i++) releaseHeld(pressed.valueAt(i));
        pressed.clear();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        if (visibility != VISIBLE) releaseAll();
        super.onWindowVisibilityChanged(visibility);
    }

    @Override
    protected void onDetachedFromWindow() {
        releaseAll();
        super.onDetachedFromWindow();
    }

    /** A key that is held comes again and again, as a keyboard's key does. */
    private final Runnable repeatHeld = new Runnable() {
        @Override
        public void run() {
            repeating = false;
            long now = SystemClock.uptimeMillis();
            long soonest = Long.MAX_VALUE;
            for (int i = 0; i < pressed.size(); i++) {
                int[] state = pressed.valueAt(i);
                int at = state[0];
                if (at < 0) continue;
                if (now >= repeatAt[at]) {
                    panel.pcKeyRepeat(ROWS[rowOf[at]][indexOf[at]].vk);
                    repeatAt[at] = now + REPEAT_MS;
                }
                if (repeatAt[at] < soonest) soonest = repeatAt[at];
            }
            if (soonest != Long.MAX_VALUE) {
                repeating = true;
                postDelayed(this, Math.max(1, soonest - now));
            }
        }
    };

    /** The modifiers that are on, for the key that goes down now. A one-shot one is used up. */
    private int activeMods() {
        int bits = 0;
        boolean changed = false;
        for (int m = 0; m < mods.length; m++) {
            if (mods[m] != 0) bits |= MOD_BITS[m];
            if (mods[m] == 1) {
                mods[m] = 0;
                changed = true;
            }
        }
        if (changed) invalidate();
        return bits;
    }

    private void trigger(Key key) {
        if (key.kind == MODIFIER) {
            for (int m = 0; m < MOD_VKS.length; m++) {
                if (MOD_VKS[m] != key.vk) continue;
                mods[m] = (mods[m] + 1) % 3;
                invalidate();
                return;
            }
        }
        if (key.kind == CAPS) {
            capsOn = !capsOn;
            panel.pcKey(VK_CAPITAL, 0);
            invalidate();
        }
    }
}
