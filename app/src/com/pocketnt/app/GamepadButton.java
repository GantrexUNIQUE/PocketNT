package com.pocketnt.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

/**
 * A small floating button with a gamepad on it, with a red outline like the other floating buttons. A tap switches the
 * gamepad on the screen on or off; a long press opens its settings and the layout editor. Dragging moves it, and it
 * stays where the user put it.
 */
final class GamepadButton extends View {
    private static final int RED = 0xFFE53935;

    private final Runnable onTap, onLong;
    private final SharedPreferences prefs;
    private final int touchSlop;
    private final float density;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int back, ink;
    private boolean on;
    private float placeX, placeY;
    private float downX, downY;
    private long downTime;
    private boolean moved, pressed, longFired;

    GamepadButton(Context ctx, Runnable onTap, Runnable onLong) {
        super(ctx);
        this.onTap = onTap;
        this.onLong = onLong;
        this.longPress = () -> {
            if (!moved && pressed) {
                longFired = true;
                pressed = false;
                invalidate();
                this.onLong.run();
            }
        };
        density = ctx.getResources().getDisplayMetrics().density;
        touchSlop = ViewConfiguration.get(ctx).getScaledTouchSlop();
        prefs = ctx.getSharedPreferences("app", Context.MODE_PRIVATE);
        placeX = prefs.getFloat("gamepad button x", 0.99f);
        placeY = prefs.getFloat("gamepad button y", 0.62f);
        fill.setStyle(Paint.Style.FILL);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        setClickable(true);
        setContentDescription(ctx.getString(R.string.bar_gamepad));
        addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> place());
        color();
    }

    void color() {
        back = getContext().getColor(R.color.dock);
        ink = getContext().getColor(R.color.dock_ink);
        invalidate();
    }

    /** Whether the gamepad on the screen is on, to colour the button. */
    void setOn(boolean on) {
        if (this.on == on) return;
        this.on = on;
        invalidate();
    }

    /** Where the user has put it, also after the phone was turned. */
    void place() {
        View in = (View) getParent();
        if (in == null) return;
        setTranslationX(placeX * Math.max(0, in.getWidth() - getWidth()) - getLeft());
        setTranslationY(placeY * Math.max(0, in.getHeight() - getHeight()) - getTop());
    }

    private static float part(float at, float room) {
        return room <= 0 ? 0 : Math.max(0, Math.min(1, at / room));
    }

    private void moveBy(float dx, float dy) {
        View in = (View) getParent();
        if (in == null) return;
        placeX = part(getX() + dx, in.getWidth() - getWidth());
        placeY = part(getY() + dy, in.getHeight() - getHeight());
        place();
    }

    private final Runnable longPress;

    @Override
    protected void onDraw(Canvas canvas) {
        float r = Math.min(getWidth(), getHeight()) / 2f;
        float x = getWidth() / 2f, y = getHeight() / 2f;
        fill.setColor(on ? RED : back);
        canvas.drawCircle(x, y, r - dp(1.5f), fill);
        line.setColor(RED);
        line.setStrokeWidth(dp(2.5f));
        canvas.drawCircle(x, y, r - dp(1.5f), line);
        // The gamepad: a rounded body, a cross on the left and two buttons on the right.
        int paint = on ? 0xFFFFFFFF : ink;
        line.setColor(paint);
        line.setStrokeWidth(dp(2f));
        float w = dp(11), h = dp(6.5f), round = h * 0.8f;
        canvas.drawRoundRect(x - w, y - h, x + w, y + h, round, round, line);
        float dx = x - w * 0.45f, dy = y;
        float arm = dp(2.6f);
        canvas.drawLine(dx - arm, dy, dx + arm, dy, line);
        canvas.drawLine(dx, dy - arm, dx, dy + arm, line);
        fill.setColor(paint);
        canvas.drawCircle(x + w * 0.42f, y - dp(1.8f), dp(1.5f), fill);
        canvas.drawCircle(x + w * 0.66f, y + dp(1.8f), dp(1.5f), fill);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getRawX();
                downY = e.getRawY();
                downTime = android.os.SystemClock.uptimeMillis();
                moved = false;
                longFired = false;
                pressed = true;
                removeCallbacks(longPress);
                postDelayed(longPress, ViewConfiguration.getLongPressTimeout());
                return true;
            case MotionEvent.ACTION_MOVE: {
                float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                // A small jitter (finger tremor) must not cancel the long press: only a real drag does.
                if (!moved && Math.hypot(dx, dy) < touchSlop * 2) return true;
                if (!moved) removeCallbacks(longPress);
                moved = true;
                moveBy(dx, dy);
                downX = e.getRawX();
                downY = e.getRawY();
                return true;
            }
            case MotionEvent.ACTION_UP:
                removeCallbacks(longPress);
                pressed = false;
                long held = android.os.SystemClock.uptimeMillis() - downTime;
                if (moved) prefs.edit().putFloat("gamepad button x", placeX).putFloat("gamepad button y", placeY).apply();
                else if (longFired) { /* already handled */ }
                else if (held >= 300) { longFired = true; onLong.run(); }
                else onTap.run();
                return true;
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(longPress);
                pressed = false;
                if (moved) prefs.edit().putFloat("gamepad button x", placeX).putFloat("gamepad button y", placeY).apply();
                return true;
            default:
                return true;
        }
    }

    private float dp(float v) {
        return v * density;
    }
}
