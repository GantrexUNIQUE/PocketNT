package com.pocketnt.app;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.hardware.input.InputManager;
import android.view.InputDevice;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Standalone test harness for the on-screen controller. No Windows, no kernel:
 * it only shows VirtualGamepad and logs every state change to logcat and the
 * text at the top of the screen.
 */
public class ControllerTestActivity extends Activity {
    private static final String TAG = "ControllerTest";

    private TextView logView;
    private Gamepads gamepads;
    private VirtualGamepad gamepad;
    private GamepadButton gamepadFloat;
    private boolean gamepadShown = true;
    private boolean moveMode = false;
    private int stateCount;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF374151);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.VERTICAL);
        top.setPadding(dp(8), dp(8), dp(8), dp(8));
        top.setBackgroundColor(0x66000000);

        TextView title = new TextView(this);
        title.setText("Controller test — touch the pads. Long-press a pad to move/resize.");
        title.setTextColor(Color.WHITE);
        title.setTextSize(12f);
        top.addView(title);

        logView = new TextView(this);
        logView.setText("waiting for input...");
        logView.setTextColor(0xFF9CA3AF);
        logView.setTextSize(11f);
        logView.setMaxLines(6);
        top.addView(logView);

        FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topLp.gravity = android.view.Gravity.TOP;
        root.addView(top, topLp);

        setContentView(root);

        // Floating gamepad button (same as the main app): tap toggles, long-press opens a small menu.
        gamepadFloat = new GamepadButton(this, this::toggleGamepad, this::showGamepadMenu);
        root.addView(gamepadFloat, new FrameLayout.LayoutParams(dp(46), dp(46)));
        gamepadFloat.post(gamepadFloat::place);
        gamepadFloat.setOn(true);

        SharedPreferences prefs = getSharedPreferences("controller_test", Context.MODE_PRIVATE);
        float density = getResources().getDisplayMetrics().density;

        InputManager im = (InputManager) getSystemService(Context.INPUT_SERVICE);
        Handler main = new Handler(Looper.getMainLooper());
        gamepads = new Gamepads(im, main, line -> {
            stateCount++;
            Log.i(TAG, line);
            final String t = line;
            runOnUiThread(() -> logView.setText("#" + stateCount + "  " + t));
        });

        gamepad = new VirtualGamepad(root, prefs, density, () -> gamepads);
        if (gamepadFloat != null) gamepadFloat.bringToFront();
        // Place and show only after the frame has a size, otherwise every cluster lands at (0,0).
        root.post(() -> {
            gamepad.read();
            gamepad.match(true, false, true);
            gamepad.place();
            gamepad.bringToFront();
            if (gamepadFloat != null) gamepadFloat.bringToFront();
            Log.i(TAG, "placed, frame=" + root.getWidth() + "x" + root.getHeight());
        });
        root.getViewTreeObserver().addOnGlobalLayoutListener(() -> gamepad.place());
    }

    private void toggleGamepad() {
        gamepadShown = !gamepadShown;
        gamepad.match(gamepadShown, moveMode, true);
        if (gamepadFloat != null) gamepadFloat.setOn(gamepadShown);
        Log.i(TAG, "gamepad " + (gamepadShown ? "ON" : "OFF"));
    }

    private void showGamepadMenu() {
        android.util.Log.i(TAG, "long-press fired");
        android.widget.Toast.makeText(this, "long-press", android.widget.Toast.LENGTH_SHORT).show();
        android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(this);
        b.setTitle("Gamepad");
        int[] colors = new int[] {0xFF3B82F6, 0xFFEF4444, 0xFF22C55E, 0xFFA855F7, 0xFFF97316, 0xFFFFFFFF};
        String[] colorNames = new String[] {"Blue", "Red", "Green", "Purple", "Orange", "White"};
        String[] alphaNames = new String[] {"Low", "Medium", "High"};
        SharedPreferences p = getSharedPreferences("controller_test", MODE_PRIVATE);
        int c = p.getInt("gamepad color", 0xFF3B82F6);
        int _ci = 0;
        for (int i = 0; i < colors.length; i++) if (colors[i] == c) _ci = i;
        final int colorIdx = _ci;
        final int alphaIdx0 = p.getInt("gamepad alpha", 2);
        int alphaIdx = alphaIdx0;
        String[] items = new String[] {
                moveMode ? "Exit move/resize mode" : "Enter move/resize mode",
                "Reset layout",
                gamepadShown ? "Hide gamepad" : "Show gamepad",
                "Color: " + colorNames[colorIdx],
                "Opacity: " + alphaNames[Math.max(0, Math.min(alphaNames.length - 1, alphaIdx))],
        };
        b.setItems(items, (d, which) -> {
            switch (which) {
                case 0:
                    moveMode = !moveMode;
                    gamepad.match(gamepadShown, moveMode, true);
                    break;
                case 1:
                    getSharedPreferences("controller_test", MODE_PRIVATE).edit().remove("virtual gamepad layout v2").apply();
                    gamepad.read();
                    break;
                case 2:
                    toggleGamepad();
                    break;
                case 3: {
                    int ni = (colorIdx + 1) % colors.length;
                    p.edit().putInt("gamepad color", colors[ni]).apply();
                    gamepad.read();
                    android.widget.Toast.makeText(this, "Color: " + colorNames[ni], android.widget.Toast.LENGTH_SHORT).show();
                    break;
                }
                case 4: {
                    int ni = (alphaIdx + 1) % alphaNames.length;
                    p.edit().putInt("gamepad alpha", ni).apply();
                    gamepad.read();
                    android.widget.Toast.makeText(this, "Opacity: " + alphaNames[ni], android.widget.Toast.LENGTH_SHORT).show();
                    break;
                }
            }
        });
        b.show();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}