package org.freekey;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.media.AudioManager;
import android.os.Build;
import android.util.SparseArray;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Draws the suggestion strip and the keys, and turns touches into keys. */
@SuppressLint("ViewConstructor")
final class KeyboardView extends View {
    interface Listener {
        void onKey(Key key, float x, float y);
        void onText(String text);
        void onSwipe(List<float[]> path); // a word drawn over the letters
        void onDeleteWord();
        void onSuggestion(int index, boolean longPress);
        void onCursor(int direction);
        void onSwitchKeyboard();
        void onTool(int tool); // one of the TOOL_ constants
    }

    static final int TOOL_PASTE = 0, TOOL_THEME = 1, TOOL_SETTINGS = 2;
    private static final int[] TOOL_ICONS = {R.drawable.ic_paste, R.drawable.ic_look, R.drawable.ic_settings};
    // ms; the other keys wait as long as the settings say
    private static final int HOLD_SUGGESTION = 600, HOLD_DELETE = 400;

    private static final class Press {
        int id;
        float x, y;       // where the finger landed: the only point used to choose the key
        float lastX;      // sliding on the space bar or on delete: where the last step was made
        Key key;
        boolean done;     // already emitted (rollover, delete)
        boolean cursor;   // sliding on the space bar
        List<float[]> path; // drawing a word over the letters
        String alts;      // open long-press picker
        int alt;
        int repeats;      // of delete, held
        Runnable held;    // what happens if the finger stays
    }

    private final Listener listener;
    private final TouchModel touchModel;
    private final AudioManager audio;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final String[] toolNames = getResources().getStringArray(R.array.tools);
    private final SparseArray<Drawable> icons = new SparseArray<>();
    private final float dp = getResources().getDisplayMetrics().density;
    private final float stripH = 44 * dp, fullKeyH = 54 * dp; // less where the screen is low

    private Prefs prefs;
    private List<List<Key>> rows = new ArrayList<>();
    final List<Key> keys = new ArrayList<>();
    String[] strip = {"", "", ""};
    private boolean tools; // the strip shows the toolbar instead of the suggestions
    private Map<Character, Double> next;
    boolean swipe;        // words can be drawn: set by the service
    private boolean shift, capsLock;
    private String enterLabel = "↵";
    private float keyH;
    int page;

    private int navBar;

    private final ArrayList<Press> presses = new ArrayList<>();
    // Where a finger can land on the strip: on a cell, counted from 0, or on the square button before them
    private static final int TOOLS_BUTTON = -1;
    private int stripPointer = -1, stripCell;
    private final Runnable stripHeld = this::holdSuggestion;

    KeyboardView(Context c, Listener listener, TouchModel touchModel) {
        super(c);
        this.listener = listener;
        this.touchModel = touchModel;
        audio = c.getSystemService(AudioManager.class);
    }

    // ---------------------------------------------------------------- state set by the service

    void setPage(int newPage, Prefs p) {
        // an app that restarts at every key must not lose the next one, already held
        if (newPage != page) cancelPresses();
        page = newPage;
        prefs = p;
        rows = Key.page(page, p.numberRow, p.numbers);
        keys.clear();
        for (List<Key> r : rows) keys.addAll(r);
        layoutKeys();
        if (page == Key.PAGE_LETTERS) touchModel.setKeys(rows);
        requestLayout();
        invalidate();
    }

    void setStrip(String[] s, Map<Character, Double> nextLetters) { strip = s; next = nextLetters; invalidate(); }
    void setTools(boolean on) { tools = on; invalidate(); }
    void setShift(boolean s, boolean caps) { shift = s; capsLock = caps; invalidate(); }
    void setEnterLabel(String l) { enterLabel = l; invalidate(); }

    // ---------------------------------------------------------------- layout

    /** The keyboard never covers more than three quarters of the screen. */
    private void layoutKeys() {
        keyH = Math.min(fullKeyH, (getResources().getDisplayMetrics().heightPixels * 0.75f - stripH) / rows.size());
        Key.layout(rows, 0, getWidth(), stripH, keyH);
    }

    @Override protected void onMeasure(int ws, int hs) {
        setMeasuredDimension(MeasureSpec.getSize(ws), (int) Math.ceil(stripH + rows.size() * keyH) + navBar);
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

    // ---------------------------------------------------------------- strip

    private int cellCount() { return tools ? toolNames.length : strip.length; }
    private float cellW() { return (getWidth() - stripH) / cellCount(); }

    /** The cell under x, or the button that opens the toolbar. */
    private int cell(float x) {
        if (x < stripH) return TOOLS_BUTTON;
        return Math.min(cellCount() - 1, (int) ((x - stripH) / cellW()));
    }

    private void stripDown(int id, float x) {
        removeCallbacks(stripHeld); // of another finger: it would take the cell of this one
        stripPointer = id;
        stripCell = cell(x);
        if (tools || stripCell < 0 || strip[stripCell].isEmpty()) return;
        // A suggestion replaces the word being typed, with the letter that another finger is still holding.
        for (Press p : presses) if (p.key.isLetter()) finish(p);
        postDelayed(stripHeld, HOLD_SUGGESTION);
    }

    private void holdSuggestion() {
        stripPointer = -1;
        listener.onSuggestion(stripCell, true);
    }

    private void stripUp(float x, float y) {
        stripPointer = -1;
        removeCallbacks(stripHeld);
        if (y >= stripH || cell(x) != stripCell) return;
        if (stripCell == TOOLS_BUTTON) {
            setTools(!tools);
        } else if (tools) {
            setTools(false);
            listener.onTool(stripCell);
        } else {
            listener.onSuggestion(stripCell, false);
        }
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
                for (int k = 0; k < e.getPointerCount(); k++) {
                    for (int h = 0; h < e.getHistorySize(); h++)
                        draw(e.getPointerId(k), e.getHistoricalX(k, h), e.getHistoricalY(k, h));
                    draw(e.getPointerId(k), e.getX(k), e.getY(k));
                    move(e.getPointerId(k), e.getX(k));
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
                up(id, e.getX(i), e.getY(i));
                break;
            case MotionEvent.ACTION_CANCEL:
                cancelPresses();
                break;
        }
        invalidate();
        return true;
    }

    private void down(int id, float x, float y) {
        if (y < stripH - 6 * dp) { // aiming at the first row, a finger often lands a little above it
            stripDown(id, x);
            return;
        }
        // Fast typing: a new finger commits the key still held by the previous one, in order.
        emitHeld();
        Key k = Key.keyAt(rows, x, y);
        if (k == null) return;
        Press p = new Press();
        p.id = id; p.x = p.lastX = x; p.y = y; p.key = k;
        presses.add(p);
        feedback(k.code);
        if (k.code == Key.DELETE) {
            emit(p);
            p.held = () -> repeat(p);
            postDelayed(p.held, HOLD_DELETE);
        } else {
            p.held = () -> longPress(p);
            postDelayed(p.held, prefs.longPress);
        }
    }

    private void emitHeld() {
        for (Press p : new ArrayList<>(presses)) if (p.alts == null && !p.cursor) emit(p);
    }

    /**
     * Delete held: whole words, faster the longer it is held, up to a pace the finger can still
     * stop at. A tap is one letter.
     */
    private void repeat(Press p) {
        postDelayed(p.held, (int) Math.max(100, 250 * Math.pow(0.85, ++p.repeats)));
        listener.onDeleteWord();
    }

    private void longPress(Press p) {
        if (p.key.code == ' ') {
            p.done = true;
            listener.onSwitchKeyboard();
        } else if (p.key.alts != null) {
            p.alts = p.key.alts;
            invalidate();
        } else {
            return;
        }
        if (prefs.vibrate) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
    }

    /** Leaving a letter without lifting the finger draws a word. */
    private void draw(int id, float x, float y) {
        Press p = find(id);
        if (p == null || p.done || p.alts != null || !p.key.isLetter()) return;
        if (p.path == null) {
            if (!swipe || presses.size() > 1 || Math.hypot((x - p.x) / p.key.w, (y - p.y) / p.key.h) < 0.9) return;
            removeCallbacks(p.held);
            p.path = new ArrayList<>();
            p.path.add(new float[]{p.x, p.y});
        }
        p.path.add(new float[]{x, y});
    }

    private void move(int id, float x) {
        Press p = find(id);
        if (p == null) return;
        if (p.key.code == Key.DELETE) {
            for (float step = p.key.w * 0.6f; x < p.lastX - step; p.lastX -= step) {
                removeCallbacks(p.held);
                listener.onDeleteWord();
            }
            return;
        }
        if (p.alts != null) {
            // Relative to the landing point, so holding still keeps the first alternative selected.
            int first = (int) Math.floor((p.x - altsLeft(p)) / p.key.w);
            int moved = (int) Math.floor((x - altsLeft(p)) / p.key.w);
            p.alt = Math.max(0, Math.min(p.alts.length() - 1, Math.abs(moved - first)));
        } else if (p.key.code == ' ' && prefs.cursor && !p.done) {
            if (!p.cursor && Math.abs(x - p.x) > 24 * dp) {
                p.cursor = true;
                p.lastX = x;
                removeCallbacks(p.held);
            }
            float step = 10 * dp;
            while (p.cursor && Math.abs(x - p.lastX) >= step) {
                int dir = x > p.lastX ? 1 : -1;
                p.lastX += dir * step;
                listener.onCursor(dir);
            }
        }
    }

    private void up(int id, float x, float y) {
        if (id == stripPointer) {
            stripUp(x, y);
            return;
        }
        Press p = find(id);
        if (p == null) return;
        presses.remove(p);
        removeCallbacks(p.held);
        if (p.done) return;
        if (p.alts != null) listener.onText(alt(p, p.alt));
        else if (!p.cursor) emit(p);
    }

    /** Decides the key (predictive hitbox) and sends it, once. */
    private void emit(Press p) {
        if (p.done) return;
        finish(p);
        if (p.path != null) listener.onSwipe(p.path);
        else listener.onKey(touchModel.pick(keys, p.key, p.x, p.y, next, prefs.hitbox), p.x, p.y);
    }

    /** The key has been typed, or never will be. */
    private void finish(Press p) {
        p.done = true;
        removeCallbacks(p.held);
    }

    void cancelPresses() {
        for (Press p : presses) finish(p);
        presses.clear();
        stripPointer = -1;
        removeCallbacks(stripHeld);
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
        drawStrip(c);
        for (Key k : keys) drawKey(c, k);
        for (Press p : presses) drawPress(c, p);
    }

    private void drawStrip(Canvas c) {
        float cellW = cellW(), middle = stripH / 2;
        icon(c, tools ? R.drawable.ic_close : R.drawable.ic_tools, middle, middle, Look.alpha(prefs.text, 200));
        for (int i = 0; i < cellCount(); i++) {
            float x = stripH + i * cellW, cx = stripH + (i + 0.5f) * cellW;
            if (tools) {
                boolean label = cellW >= 48 * dp; // else there is room for the icons only
                icon(c, TOOL_ICONS[i], cx, label ? 16 * dp : middle, prefs.text);
                if (label) text(c, fit(toolNames[i], cellW - 2 * dp, 10.5f * dp), cx, 35 * dp, prefs.text, 10.5f * dp);
            } else {
                paint.setTypeface(i == 1 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                float room = cellW - 12 * dp, size = 18 * dp;
                paint.setTextSize(size);
                // Smaller rather than cut. Hinted widths do not scale exactly, so shrink until it really fits.
                for (float w; size > 10 * dp && (w = paint.measureText(strip[i])) > room; paint.setTextSize(size))
                    size = Math.max(10 * dp, size * Math.min(0.95f, room / w));
                text(c, fit(strip[i], room, size), cx, middle, prefs.text, size);
                if (i == 0) continue;
                paint.setColor(Look.alpha(prefs.text, 40));
                c.drawRect(x, stripH * 0.25f, x + dp, stripH * 0.75f, paint);
            }
        }
        paint.setTypeface(Typeface.DEFAULT);
    }

    private float bigText() { return keyH * (prefs.largeText ? 0.48f : 0.40f); }

    private void drawKey(Canvas c, Key k) {
        boolean shiftOn = k.code == Key.SHIFT && (shift || capsLock);
        int color = shiftOn ? prefs.accent : k.code < 0 ? prefs.special : prefs.key;
        roundRect(c, k.x, k.y, k.w, k.h, isDown(k) ? Look.mix(color, prefs.text, 0.25f) : color);
        if (prefs.showHitbox && k.isLetter() && next != null) {
            Double p = next.get(Text.fold((char) k.code));
            if (p != null)
                roundRect(c, k.x, k.y, k.w, k.h, Look.alpha(prefs.accent, (int) (220 * Math.sqrt(Math.min(1, p)))));
        }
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

    /** What a finger adds: the long-press picker, the trace of a drawn word, or the key popping up. */
    private void drawPress(Canvas c, Press p) {
        if (p.alts != null) {
            float y = Math.max(0, p.key.y - keyH);
            for (int i = 0; i < p.alts.length(); i++) {
                float x = p.key.x + (altsGoLeft(p) ? -i : i) * p.key.w;
                roundRect(c, x, y, p.key.w, keyH, i == p.alt ? prefs.accent : Look.mix(prefs.key, prefs.text, 0.15f));
                text(c, alt(p, i), x + p.key.w / 2, y + keyH / 2, i == p.alt ? prefs.onAccent : prefs.text, bigText());
            }
        } else if (p.path != null) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(5 * dp);
            paint.setColor(Look.alpha(prefs.accent, 200));
            for (int i = 1; i < p.path.size(); i++) {
                float[] from = p.path.get(i - 1), to = p.path.get(i);
                c.drawLine(from[0], from[1], to[0], to[1], paint);
            }
            paint.setStyle(Paint.Style.FILL);
        } else if (prefs.popup && !p.done && !p.key.isSpecial()) {
            float w = p.key.w * 1.3f, x = Math.max(0, Math.min(p.key.cx() - w / 2, getWidth() - w));
            float y = Math.max(0, p.key.y - keyH * 1.05f);
            roundRect(c, x, y, w, keyH * 1.05f, prefs.accent);
            text(c, shifted(p.key.label), x + w / 2, y + keyH * 0.5f, prefs.onAccent, bigText() * 1.35f);
        }
    }

    private boolean isDown(Key k) {
        for (Press p : presses) if (p.key == k && p.path == null) return true;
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

    private void icon(Canvas c, int res, float cx, float cy, int color) {
        Drawable d = icons.get(res);
        if (d == null) icons.put(res, d = getContext().getDrawable(res).mutate());
        int half = (int) (11 * dp);
        d.setTint(color);
        d.setBounds((int) cx - half, (int) cy - half, (int) cx + half, (int) cy + half);
        d.draw(c);
    }

    private void text(Canvas c, String s, float cx, float cy, int color, float size) {
        paint.setTextSize(size);
        paint.setColor(color);
        c.drawText(s, cx, cy - (paint.ascent() + paint.descent()) / 2, paint);
    }

    /** The string shortened to the given width. */
    private String fit(String s, float width, float size) {
        paint.setTextSize(size);
        if (paint.measureText(s) <= width) return s;
        return s.substring(0, paint.breakText(s, true, width - paint.measureText("…"), null)) + "…";
    }
}
