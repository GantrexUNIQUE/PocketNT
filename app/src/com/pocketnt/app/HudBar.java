package com.pocketnt.app;

import android.content.Context;
import android.graphics.Canvas;
import android.view.View;

/**
 * The FPS, CPU and GPU bar, in a small view of its own above the panel and everything on it, so
 * that what draws the desktop or a program's window never covers it. Touches go through it.
 * It redraws itself a few times a second while it is attached, so a sample that the background
 * thread takes late, or a missed invalidation, never leaves the bar blank.
 */
final class HudBar extends View {
    private static final long REDRAW_MS = 250;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!isAttachedToWindow()) return;
            invalidate();
            postDelayed(this, REDRAW_MS);
        }
    };

    HudBar(Context ctx) {
        super(ctx);
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        Hud.draw(canvas, this);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        Hud.watch(this);
        removeCallbacks(tick);
        postDelayed(tick, REDRAW_MS);
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(tick);
        Hud.unwatch(this);
        super.onDetachedFromWindow();
    }
}
