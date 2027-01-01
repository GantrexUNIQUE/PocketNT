package com.pocketnt.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

/**
 * A small button that floats over the desktop and a program's window. A tap opens or closes the
 * menu, with the keyboard, display settings and the rest; dragging it moves it, and it stays where
 * the user put it.
 */
final class MenuButton extends View {
    private final Runnable onTap;
    private final SharedPreferences prefs;
    private final int touchSlop;
    private final float density;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int back, edge, ink;
    private float placeX, placeY;
    private float downX, downY;
    private boolean moved;

    MenuButton(Context ctx, Runnable onTap) {
        super(ctx);
        this.onTap = onTap;
        density = ctx.getResources().getDisplayMetrics().density;
        touchSlop = ViewConfiguration.get(ctx).getScaledTouchSlop();
        prefs = ctx.getSharedPreferences("app", Context.MODE_PRIVATE);
        placeX = prefs.getFloat("menu x", 0.99f);
        placeY = prefs.getFloat("menu y", 0.45f);
        fill.setStyle(Paint.Style.FILL);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        setClickable(true);
        setContentDescription(ctx.getString(R.string.bar_handle));
        addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> place());
        color();
    }

    void color() {
        back = getContext().getColor(R.color.dock);
        edge = 0xFFE53935;
        ink = getContext().getColor(R.color.dock_ink);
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

    @Override
    protected void onDraw(Canvas canvas) {
        float r = Math.min(getWidth(), getHeight()) / 2f;
        float x = getWidth() / 2f, y = getHeight() / 2f;
        fill.setColor(back);
        canvas.drawCircle(x, y, r - dp(1.5f), fill);
        line.setColor(edge);
        line.setStrokeWidth(dp(2.5f));
        canvas.drawCircle(x, y, r - dp(1.5f), line);
        // Three lines: the menu.
        line.setColor(ink);
        line.setStrokeWidth(dp(2));
        float w = dp(8), gap = dp(4.5f);
        for (int i = -1; i <= 1; i++) canvas.drawLine(x - w, y + i * gap, x + w, y + i * gap, line);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getRawX();
                downY = e.getRawY();
                moved = false;
                return true;
            case MotionEvent.ACTION_MOVE: {
                float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                if (!moved && Math.hypot(dx, dy) < touchSlop) return true;
                moved = true;
                moveBy(dx, dy);
                downX = e.getRawX();
                downY = e.getRawY();
                return true;
            }
            case MotionEvent.ACTION_UP:
                if (!moved) onTap.run();
                else prefs.edit().putFloat("menu x", placeX).putFloat("menu y", placeY).apply();
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (moved) prefs.edit().putFloat("menu x", placeX).putFloat("menu y", placeY).apply();
                return true;
            default:
                return true;
        }
    }

    private float dp(float v) {
        return v * density;
    }
}
