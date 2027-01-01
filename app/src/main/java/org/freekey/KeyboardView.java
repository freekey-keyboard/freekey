package org.freekey;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.media.AudioManager;
import android.os.Build;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Draws the keys and turns touches into keys. */
@SuppressLint("ViewConstructor")
final class KeyboardView extends View {
    interface Listener {
        void onKey(Key key);
        void onText(String text);
    }

    private static final class Press {
        int id;
        float x;          // where the finger landed
        Key key;
        boolean done;     // already emitted (rollover, delete)
        String alts;      // open long-press picker
        int alt;
        Runnable held;    // what happens if the finger stays
    }

    private final Listener listener;
    private final AudioManager audio;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp = getResources().getDisplayMetrics().density;
    private final float fullKeyH = 54 * dp; // less where the screen is low

    private Prefs prefs;
    private List<List<Key>> rows = new ArrayList<>();
    final List<Key> keys = new ArrayList<>();
    private boolean shift, capsLock;
    private String enterLabel = "↵";
    private float keyH;
    int page;

    private int navBar;

    private final ArrayList<Press> presses = new ArrayList<>();

    KeyboardView(Context c, Listener listener) {
        super(c);
        this.listener = listener;
        audio = c.getSystemService(AudioManager.class);
    }

    // ---------------------------------------------------------------- state set by the service

    void setPage(int newPage, Prefs p) {
        // an app that restarts at every key must not lose the next one, already held
        if (newPage != page) cancelPresses();
        page = newPage;
        prefs = p;
        rows = Key.page(page);
        keys.clear();
        for (List<Key> r : rows) keys.addAll(r);
        layoutKeys();
        requestLayout();
        invalidate();
    }

    void setShift(boolean s, boolean caps) { shift = s; capsLock = caps; invalidate(); }
    void setEnterLabel(String l) { enterLabel = l; invalidate(); }

    // ---------------------------------------------------------------- layout

    /** The keyboard never covers more than three quarters of the screen. */
    private void layoutKeys() {
        keyH = Math.min(fullKeyH, getResources().getDisplayMetrics().heightPixels * 0.75f / rows.size());
        Key.layout(rows, 0, getWidth(), 0, keyH);
    }

    @Override protected void onMeasure(int ws, int hs) {
        setMeasuredDimension(MeasureSpec.getSize(ws), (int) Math.ceil(rows.size() * keyH) + navBar);
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { layoutKeys(); }

    /**
     * Android 15 lets the keyboard draw under the navigation bar: leave that area empty. Android 7 tells of it too, but
     * keeps the keyboard above it.
     */
    @SuppressWarnings("deprecation")
    @Override public WindowInsets onApplyWindowInsets(WindowInsets in) {
        int bottom = Build.VERSION.SDK_INT < 35 ? 0 : in.getSystemWindowInsetBottom();
        if (navBar != bottom) {
            navBar = bottom;
            post(this::requestLayout); // the window is being laid out: asked for now, its new height would be forgotten
        }
        return in;
    }

    // ---------------------------------------------------------------- touch

    @SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(MotionEvent e) {
        int i = e.getActionIndex(), id = e.getPointerId(i);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN:
                down(id, e.getX(i), e.getY(i));
                break;
            case MotionEvent.ACTION_MOVE:
                for (int k = 0; k < e.getPointerCount(); k++) move(e.getPointerId(k), e.getX(k));
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
                up(id);
                break;
            case MotionEvent.ACTION_CANCEL:
                cancelPresses();
                break;
        }
        invalidate();
        return true;
    }

    private void down(int id, float x, float y) {
        // Fast typing: a new finger commits the key still held by the previous one, in order.
        emitHeld();
        Key k = Key.keyAt(rows, x, y);
        if (k == null) return;
        Press p = new Press();
        p.id = id; p.x = x; p.key = k;
        presses.add(p);
        feedback(k.code);
        if (k.code == Key.DELETE) {
            emit(p);
        } else {
            p.held = () -> longPress(p);
            postDelayed(p.held, prefs.longPress);
        }
    }

    private void emitHeld() {
        for (Press p : new ArrayList<>(presses)) if (p.alts == null) emit(p);
    }

    private void longPress(Press p) {
        if (p.key.alts == null) return;
        p.alts = p.key.alts;
        invalidate();
        if (prefs.vibrate) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
    }

    private void move(int id, float x) {
        Press p = find(id);
        if (p == null || p.alts == null) return;
        // Relative to the landing point, so holding still keeps the first alternative selected.
        int first = (int) Math.floor((p.x - altsLeft(p)) / p.key.w);
        int moved = (int) Math.floor((x - altsLeft(p)) / p.key.w);
        p.alt = Math.max(0, Math.min(p.alts.length() - 1, Math.abs(moved - first)));
    }

    private void up(int id) {
        Press p = find(id);
        if (p == null) return;
        presses.remove(p);
        removeCallbacks(p.held);
        if (p.done) return;
        if (p.alts != null) listener.onText(alt(p, p.alt));
        else emit(p);
    }

    /** Sends the key, once. */
    private void emit(Press p) {
        if (p.done) return;
        finish(p);
        listener.onKey(p.key);
    }

    /** The key has been typed, or never will be. */
    private void finish(Press p) {
        p.done = true;
        removeCallbacks(p.held);
    }

    void cancelPresses() {
        for (Press p : presses) finish(p);
        presses.clear();
    }

    @Override protected void onDetachedFromWindow() {
        cancelPresses();
        super.onDetachedFromWindow();
    }

    private Press find(int id) {
        for (Press p : presses) if (p.id == id) return p;
        return null;
    }

    private String alt(Press p, int i) { return shifted(p.alts.substring(i, i + 1)); }

    private boolean altsGoLeft(Press p) { return p.key.x + p.alts.length() * p.key.w > getWidth() + 1; }

    /** Left edge of the picker. The first alternative always sits right above the pressed key. */
    private float altsLeft(Press p) {
        return altsGoLeft(p) ? p.key.x - (p.alts.length() - 1) * p.key.w : p.key.x;
    }

    private void feedback(int code) {
        if (prefs.vibrate) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        if (!prefs.sound) return;
        int sound = code == Key.DELETE ? AudioManager.FX_KEYPRESS_DELETE
                : code == ' ' ? AudioManager.FX_KEYPRESS_SPACEBAR
                : code == Key.ENTER ? AudioManager.FX_KEYPRESS_RETURN
                : AudioManager.FX_KEYPRESS_STANDARD;
        audio.playSoundEffect(sound, -1); // with a volume, even where the phone's own touch sounds are off
    }

    // ---------------------------------------------------------------- drawing

    @Override protected void onDraw(Canvas c) {
        c.drawColor(prefs.background);
        paint.setTextAlign(Paint.Align.CENTER);
        for (Key k : keys) drawKey(c, k);
        for (Press p : presses) drawPress(c, p);
    }

    private float bigText() { return keyH * (prefs.largeText ? 0.48f : 0.40f); }

    private void drawKey(Canvas c, Key k) {
        boolean shiftOn = k.code == Key.SHIFT && (shift || capsLock);
        int color = shiftOn ? prefs.accent : k.code < 0 ? prefs.special : prefs.key;
        roundRect(c, k.x, k.y, k.w, k.h, isDown(k) ? Look.mix(color, prefs.text, 0.25f) : color);
        float small = keyH * 0.26f;
        if (k.code == ' ') {
            text(c, getResources().getString(R.string.app_name), k.cx(), k.cy(), Look.alpha(prefs.text, 110), small);
        } else {
            String l = k.code == Key.SHIFT && capsLock ? "⇪"
                    : k.code == Key.ENTER ? enterLabel
                    : k.isLetter() ? shifted(k.label) : k.label;
            text(c, l, k.cx(), k.cy(), shiftOn ? prefs.onAccent : prefs.text, l.length() > 1 ? small : bigText());
        }
        if (prefs.altHints && k.alts != null)
            text(c, shifted(k.alts.substring(0, 1)), k.x + k.w * 0.78f, k.y + k.h * 0.22f, Look.alpha(prefs.text, 150),
                    keyH * 0.2f);
    }

    /** What a finger adds: the long-press picker, or the key popping up. */
    private void drawPress(Canvas c, Press p) {
        if (p.alts != null) {
            float y = Math.max(0, p.key.y - keyH);
            for (int i = 0; i < p.alts.length(); i++) {
                float x = p.key.x + (altsGoLeft(p) ? -i : i) * p.key.w;
                roundRect(c, x, y, p.key.w, keyH, i == p.alt ? prefs.accent : Look.mix(prefs.key, prefs.text, 0.15f));
                text(c, alt(p, i), x + p.key.w / 2, y + keyH / 2, i == p.alt ? prefs.onAccent : prefs.text, bigText());
            }
        } else if (prefs.popup && !p.done && !p.key.isSpecial()) {
            float w = p.key.w * 1.3f, x = Math.max(0, Math.min(p.key.cx() - w / 2, getWidth() - w));
            float y = Math.max(0, p.key.y - keyH * 1.05f);
            roundRect(c, x, y, w, keyH * 1.05f, prefs.accent);
            text(c, shifted(p.key.label), x + w / 2, y + keyH * 0.5f, prefs.onAccent, bigText() * 1.35f);
        }
    }

    private boolean isDown(Key k) {
        for (Press p : presses) if (p.key == k) return true;
        return false;
    }

    private String shifted(String s) {
        return shift || capsLock ? s.toUpperCase(Locale.ROOT) : s;
    }

    private void roundRect(Canvas c, float x, float y, float w, float h, int color) {
        float pad = 2.5f * dp;
        paint.setColor(color);
        c.drawRoundRect(x + pad, y + pad, x + w - pad, y + h - pad, 6 * dp, 6 * dp, paint);
    }

    private void text(Canvas c, String s, float cx, float cy, int color, float size) {
        paint.setTextSize(size);
        paint.setColor(color);
        c.drawText(s, cx, cy - (paint.ascent() + paint.descent()) / 2, paint);
    }
}
