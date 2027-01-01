package org.freekey;

import static org.junit.Assert.*;
import static org.junit.Assume.*;

import android.app.Instrumentation;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.text.InputType;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.InputMethodManager;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Scanner;
import java.util.concurrent.Callable;

/** Types on the real keyboard with injected touches and reads the result from a real text field. */
@RunWith(AndroidJUnit4.class)
abstract class KeyboardHarness {
    static final int TEXT = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES;
    static final String PIN = "1379"; // of the screen lock some tests set and remove

    final Instrumentation instr = InstrumentationRegistry.getInstrumentation();
    final Context app = instr.getTargetContext();
    final float dp = app.getResources().getDisplayMetrics().density;
    TestActivity activity;
    KeyboardView keyboard;

    @Before public void setUp() throws Exception {
        String ime = app.getPackageName() + "/" + FreeKeyService.class.getName();
        shell("ime enable " + ime);
        shell("ime set " + ime);
        // Default settings and an empty personal model for every test.
        Prefs.store(app).edit().clear().putString("langs", "en").commit();
        UserData.clear(app); // a save of the last test may be under way
    }

    @After public void tearDown() { close(); }

    // ------------------------------------------------------------ field

    void openText() throws Exception {
        open(TEXT, 0);
        waitForModel();
    }

    void open(int inputType, int imeOptions) throws Exception { open(inputType, imeOptions, false); }

    void open(int inputType, int imeOptions, boolean quirky) throws Exception {
        activity = (TestActivity) instr.startActivitySync(new Intent(app, TestActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(TestActivity.INPUT_TYPE, inputType)
                .putExtra(TestActivity.IME_OPTIONS, imeOptions)
                .putExtra(TestActivity.QUIRKY, quirky));
        until("keyboard shown", () -> {
            keyboard = (KeyboardView) Screen.find(v -> v instanceof KeyboardView);
            if (keyboard != null && keyboard.isShown() && keyboard.getWidth() > 0) return true;
            // Right after installation the system may still be binding the keyboard: ask again.
            app.getSystemService(InputMethodManager.class).showSoftInput(activity.field, 0);
            return false;
        });
        SystemClock.sleep(500); // slide-in animation
    }

    void waitForModel() throws Exception {
        until("dictionary loaded", () -> !keyboard.strip[1].isEmpty());
    }

    void close() {
        if (activity == null) return;
        instr.runOnMainSync(activity::finish);
        instr.waitForIdleSync();
        activity = null;
    }

    void put(String text) {
        instr.runOnMainSync(() -> {
            activity.field.setText(text);
            activity.field.setSelection(activity.field.length());
        });
        SystemClock.sleep(300);
    }

    void restart() {
        instr.runOnMainSync(() -> app.getSystemService(InputMethodManager.class).restartInput(activity.field));
        SystemClock.sleep(300);
    }

    void expect(String text) throws Exception {
        try {
            until("text", () -> text.contentEquals(activity.field.getText()));
        } catch (AssertionError e) {
            assertEquals(text, activity.field.getText().toString());
        }
    }

    /** Polls a condition on the main thread for up to 15 seconds: a phone takes 3–4 s to load the dictionary. */
    void until(String what, Callable<Boolean> condition) throws Exception {
        long end = SystemClock.uptimeMillis() + 15000;
        boolean[] ok = {false};
        Exception[] error = {null};
        while (SystemClock.uptimeMillis() < end) {
            instr.runOnMainSync(() -> {
                try { ok[0] = condition.call(); } catch (Exception e) { error[0] = e; }
            });
            if (error[0] != null) throw error[0];
            if (ok[0]) return;
            SystemClock.sleep(50);
        }
        throw new AssertionError("timeout: " + what);
    }

    // ------------------------------------------------------------ keys and strip

    Key key(int code) {
        for (Key k : keyboard.keys) if (k.code == code) return k;
        throw new AssertionError("no key " + code);
    }

    void type(String s) { for (char c : s.toCharArray()) tap(c); }

    void tap(int code) { tap(code, 0); }

    void doubleTap(int code) {
        Key k = key(code);
        tapAt(k.cx(), k.cy());
        tapAt(k.cx(), k.cy());
        instr.waitForIdleSync();
    }

    /** Taps a key, {@code dx} key widths away from its centre. */
    void tap(int code, float dx) {
        Key k = key(code);
        tapAt(k.cx() + dx * k.w, k.cy());
        instr.waitForIdleSync();
    }

    void swipe(String letters) {
        Key from = key(letters.charAt(0));
        touch(MotionEvent.ACTION_DOWN, from.cx(), from.cy());
        for (int i = 1; i < letters.length(); i++) {
            Key to = key(letters.charAt(i));
            for (int k = 1; k <= 4; k++) {
                touch(MotionEvent.ACTION_MOVE, from.cx() + (to.cx() - from.cx()) * k / 4,
                        from.cy() + (to.cy() - from.cy()) * k / 4);
                // as a screen samples a finger: moves in the same millisecond are resampled into wild points
                SystemClock.sleep(8);
            }
            from = to;
        }
        touch(MotionEvent.ACTION_UP, from.cx(), from.cy());
        instr.waitForIdleSync();
    }

    void tapSuggestion(int i) { tapAt(suggestionX(i), 20); }

    void holdSuggestion(int i) { holdAt(suggestionX(i), 20, 800); }

    /** The middle of a suggestion. */
    private float suggestionX(int i) { return 44 * dp + (i + 0.5f) * (keyboard.getWidth() - 88 * dp) / 3; }

    /** Opens the toolbar and taps one of its five buttons. */
    void openTool(int tool) throws Exception {
        float button = 44 * dp, cell = (keyboard.getWidth() - button) / 5;
        for (float x : new float[]{button / 2, button + (tool + 0.5f) * cell}) {
            tapAt(x, button / 2);
            instr.waitForIdleSync();
        }
    }

    // ------------------------------------------------------------ touches

    /** Coordinates of the keyboard view, in pixels. */
    void tapAt(float x, float y) {
        touch(MotionEvent.ACTION_DOWN, x, y);
        touch(MotionEvent.ACTION_UP, x, y);
    }

    void holdAt(float x, float y, long ms) {
        touch(MotionEvent.ACTION_DOWN, x, y);
        SystemClock.sleep(ms);
        touch(MotionEvent.ACTION_UP, x, y);
    }

    private long downTime;

    void touch(int action, float x, float y) {
        if (action == MotionEvent.ACTION_DOWN) {
            settle();
            downTime = SystemClock.uptimeMillis();
        }
        // Where the keyboard was when the finger went down: the finger stays put on the screen, and a busy keyboard
        // must not make the test's tap last longer than the finger's.
        send(MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x + seen[0], y + seen[1], 0));
    }

    void inject(long down, int action, Key... at) {
        int[] ids = new int[at.length];
        for (int i = 0; i < ids.length; i++) ids[i] = i;
        inject(down, action, ids, at);
    }

    void inject(long down, int action, int[] ids, Key... at) {
        if (action == MotionEvent.ACTION_DOWN) settle();
        int[] o = seen; // as for one finger
        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[at.length];
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[at.length];
        for (int i = 0; i < at.length; i++) {
            props[i] = new MotionEvent.PointerProperties();
            props[i].id = ids[i];
            props[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            coords[i] = new MotionEvent.PointerCoords();
            coords[i].x = at[i].cx() + o[0];
            coords[i].y = at[i].cy() + o[1];
            coords[i].pressure = coords[i].size = 1;
        }
        send(MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, at.length, props, coords, 0, 0, 1, 1, 0, 0,
                InputDevice.SOURCE_TOUCHSCREEN, 0));
    }

    void send(MotionEvent e) {
        e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        assertTrue("touch injected", instr.getUiAutomation().injectInputEvent(e, true));
        e.recycle();
    }

    private int[] seen; // where the keyboard was, and how tall
    private volatile long seenAt; // when that, or the layout of its window, last changed
    private View watched;

    /**
     * Until the keyboard has stopped moving: when it grows or shrinks its window follows some frames later, and a touch
     * sent at once, faster than a finger could, lands where the window was. A keyboard at rest is touched at once.
     */
    private void settle() {
        long end = SystemClock.uptimeMillis() + 3000;
        for (;;) {
            int[] now = new int[3];
            instr.runOnMainSync(() -> {
                View root = keyboard.getRootView();
                if (watched != root) {
                    watched = root;
                    root.addOnLayoutChangeListener(
                            (v, l, t, r, b, ol, ot, or, ob) -> seenAt = SystemClock.uptimeMillis());
                }
                keyboard.getLocationOnScreen(now);
                now[2] = ((View) keyboard.getParent()).getHeight();
            });
            if (!Arrays.equals(now, seen)) {
                seen = now;
                seenAt = SystemClock.uptimeMillis();
            }
            if (SystemClock.uptimeMillis() - seenAt >= 150 || SystemClock.uptimeMillis() > end) return;
            SystemClock.sleep(16);
        }
    }

    /** On the main thread: from another one, a view moved by a layout under way can be seen half way. */
    int[] where(View v) {
        int[] o = new int[2];
        instr.runOnMainSync(() -> v.getLocationOnScreen(o));
        return o;
    }

    // ------------------------------------------------------------ phone

    void assumeLockCanBeSet() {
        assumeTrue("needs a way to set a screen lock", new File("/system/bin/locksettings").exists());
        assumeFalse("needs a device without a screen lock",
                app.getSystemService(KeyguardManager.class).isDeviceSecure());
    }

    void setLock() throws Exception { shell("locksettings set-pin " + PIN); }

    void clearLock() throws Exception { shell("locksettings clear --old " + PIN); }

    void shell(String command) throws Exception {
        try (ParcelFileDescriptor fd = instr.getUiAutomation().executeShellCommand(command);
             InputStream in = new FileInputStream(fd.getFileDescriptor())) {
            while (in.read() != -1) { /* wait for the command to finish */ }
        }
    }

    static String read(File f) throws Exception {
        try (Scanner in = new Scanner(f, "UTF-8").useDelimiter("\\A")) { return in.hasNext() ? in.next() : ""; }
    }
}
