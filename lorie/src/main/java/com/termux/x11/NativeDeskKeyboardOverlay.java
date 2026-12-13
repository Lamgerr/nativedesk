package com.termux.x11;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;

/**
 * Optional, app-owned keyboard. It never creates an Android InputConnection and
 * never asks the system IME to appear; every tap is sent straight to X.
 */
public final class NativeDeskKeyboardOverlay extends LinearLayout {
    public static final String[][] ROWS = {
        {"Esc", "Tab", "Ctrl", "Alt", "Shift", "←", "↑", "↓", "→", "⌫"},
        {"`", "1", "2", "3", "4", "5", "6", "7", "8", "9", "0", "-", "=", "⌫"},
        {"q", "w", "e", "r", "t", "y", "u", "i", "o", "p", "[", "]", "\\"},
        {"a", "s", "d", "f", "g", "h", "j", "k", "l", ";", "'", "Enter"},
        {"z", "x", "c", "v", "b", "n", "m", ",", ".", "/", "Space"}
    };

    private final LorieView target;
    private boolean ctrl;
    private boolean alt;
    private boolean shift;

    public NativeDeskKeyboardOverlay(Context context, LorieView target) {
        super(context);
        this.target = target;
        setOrientation(VERTICAL);
        setBackgroundColor(Color.argb(232, 16, 24, 34));
        setPadding(dp(8), dp(6), dp(8), dp(8));
        setGravity(Gravity.BOTTOM);
        for (String[] row : ROWS) addRow(row);
    }

    public void setVisible(boolean visible) {
        setVisibility(visible ? VISIBLE : GONE);
    }

    private void addRow(String[] labels) {
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        for (String label : labels) {
            Button button = new Button(getContext());
            button.setText(label);
            button.setAllCaps(false);
            button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            button.setTypeface(Typeface.MONOSPACE);
            button.setMinWidth(0);
            button.setMinimumWidth(0);
            button.setPadding(0, 0, 0, 0);
            button.setOnClickListener(v -> onKey(label));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(38), label.equals("Space") ? 4f : 1f);
            params.setMargins(dp(1), dp(1), dp(1), dp(1));
            row.addView(button, params);
        }
        addView(row, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    private void onKey(String label) {
        switch (label) {
            case "Ctrl": ctrl = !ctrl; return;
            case "Alt": alt = !alt; return;
            case "Shift": shift = !shift; return;
            default: break;
        }
        int keyCode = keyCodeFor(label);
        if (keyCode == KeyEvent.KEYCODE_UNKNOWN) return;
        int[] modifiers = {
            ctrl ? KeyEvent.KEYCODE_CTRL_LEFT : 0,
            alt ? KeyEvent.KEYCODE_ALT_LEFT : 0,
            shift ? KeyEvent.KEYCODE_SHIFT_LEFT : 0
        };
        for (int modifier : modifiers) if (modifier != 0) target.sendKeyEvent(0, modifier, true);
        target.sendKeyEvent(0, keyCode, true);
        target.sendKeyEvent(0, keyCode, false);
        for (int i = modifiers.length - 1; i >= 0; i--)
            if (modifiers[i] != 0) target.sendKeyEvent(0, modifiers[i], false);
        if (label.length() == 1 && !ctrl && !alt) shift = false;
    }

    public static int keyCodeFor(String label) {
        switch (label) {
            case "Esc": return KeyEvent.KEYCODE_ESCAPE;
            case "Tab": return KeyEvent.KEYCODE_TAB;
            case "Enter": return KeyEvent.KEYCODE_ENTER;
            case "Space": return KeyEvent.KEYCODE_SPACE;
            case "⌫": return KeyEvent.KEYCODE_DEL;
            case "←": return KeyEvent.KEYCODE_DPAD_LEFT;
            case "→": return KeyEvent.KEYCODE_DPAD_RIGHT;
            case "↑": return KeyEvent.KEYCODE_DPAD_UP;
            case "↓": return KeyEvent.KEYCODE_DPAD_DOWN;
            case "`": return KeyEvent.KEYCODE_GRAVE;
            case "-": return KeyEvent.KEYCODE_MINUS;
            case "=": return KeyEvent.KEYCODE_EQUALS;
            case "[": return KeyEvent.KEYCODE_LEFT_BRACKET;
            case "]": return KeyEvent.KEYCODE_RIGHT_BRACKET;
            case "\\": return KeyEvent.KEYCODE_BACKSLASH;
            case ";": return KeyEvent.KEYCODE_SEMICOLON;
            case "'": return KeyEvent.KEYCODE_APOSTROPHE;
            case ",": return KeyEvent.KEYCODE_COMMA;
            case ".": return KeyEvent.KEYCODE_PERIOD;
            case "/": return KeyEvent.KEYCODE_SLASH;
            default: break;
        }
        if (label.length() == 1) {
            char c = Character.toLowerCase(label.charAt(0));
            if (c >= 'a' && c <= 'z') return KeyEvent.KEYCODE_A + (c - 'a');
            if (c >= '0' && c <= '9') return KeyEvent.KEYCODE_0 + (c - '0');
        }
        return KeyEvent.KEYCODE_UNKNOWN;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
