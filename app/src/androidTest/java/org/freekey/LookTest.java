package org.freekey;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.res.Configuration;
import android.os.SystemClock;
import android.view.MotionEvent;

import androidx.test.filters.SdkSuppress;

import org.junit.Test;

/** The theme and the size of the keyboard. */
public class LookTest extends KeyboardHarness {
    @Test public void automaticThemeFollowsTheSystem() {
        assertEquals("white by day", 0xFFFFFFFF, new Prefs(withNight(Configuration.UI_MODE_NIGHT_NO)).key);
        assertEquals("black by night", 0xFF000000, new Prefs(withNight(Configuration.UI_MODE_NIGHT_YES)).background);
        Prefs.store(app).edit().putString("theme", "violet").commit();
        assertEquals("a chosen theme wins", new Prefs(withNight(Configuration.UI_MODE_NIGHT_YES)).background,
                new Prefs(withNight(Configuration.UI_MODE_NIGHT_NO)).background);
    }

    @Test public void aStoredAccentThatIsNoColourGivesTheDefault() {
        Prefs.store(app).edit().putString("accent", "#12").commit();
        assertEquals(Prefs.DEFAULT_ACCENT, new Prefs(app).accent);
    }

    @Test public void resizesInPlaceAndKeepsTyping() throws Exception {
        openText();
        int height = keyboard.getHeight(), width = keyboard.getWidth();
        openTool(KeyboardView.TOOL_RESIZE);
        until("resizing", () -> keyboard.resizing);
        drag(width / 2f, 6 * dp, 0, -60 * dp);                     // top edge up
        until("taller", () -> Math.abs(keyboard.getHeight() - height - 60 * dp) < 3);
        drag(width - 6 * dp, keyboard.getHeight() * 0.3f, -width * 0.2f, 0); // right edge in
        Key p = key('p');
        assertEquals("narrower", width * 0.8f, p.x + p.w, 3);
        tapOk();
        until("saved", () -> !keyboard.resizing && Math.abs(new Prefs(app).right - 0.2f) < 0.01f);
        assertTrue(new Prefs(app).height > 1.2f);
        type("hello ");
        expect("Hello ");
        tapAt(width - 6 * dp, p.cy());     // the empty side types nothing
        expect("Hello ");
    }

    @Test public void centreMovesTheKeyboardAndClosingDiscards() throws Exception {
        openText();
        int height = keyboard.getHeight();
        Key f = key('f');
        float keyHeight = f.h;
        openTool(KeyboardView.TOOL_RESIZE);
        until("resizing", () -> keyboard.resizing);
        drag(f.x - f.w / 2, f.cy(), 0, -50 * dp);
        until("lifted", () -> Math.abs(keyboard.getHeight() - height - 50 * dp) < 3);
        assertEquals("same keys", keyHeight, key('f').h, 0.5f);
        close();
        assertEquals("not confirmed, not stored", 0, new Prefs(app).lift, 0);
    }

    @SdkSuppress(minSdkVersion = 29) // no gestures to exclude before
    @Test public void closingWhileResizingGivesTheBackGestureBack() throws Exception {
        openText();
        openTool(KeyboardView.TOOL_RESIZE);
        until("resizing", () -> !keyboard.getSystemGestureExclusionRects().isEmpty());
        close();
        openText();
        assertTrue(keyboard.getSystemGestureExclusionRects().isEmpty());
    }

    // ------------------------------------------------------------ helpers

    private Context withNight(int night) {
        Configuration c = new Configuration(app.getResources().getConfiguration());
        c.uiMode = c.uiMode & ~Configuration.UI_MODE_NIGHT_MASK | night;
        return app.createConfigurationContext(c);
    }

    private void tapOk() {
        Key top = key('q'), bottom = key(' ');
        float x = (top.x + key('p').x + key('p').w) / 2, y = (top.y + bottom.y + bottom.h) / 2 + 28 * dp;
        tapAt(x, y);
    }

    /** One finger, in screen coordinates: the keyboard moves under it. */
    private void drag(float x, float y, float dx, float dy) {
        int[] o = where(keyboard);
        long down = SystemClock.uptimeMillis();
        for (int i = 0; i <= 12; i++) {
            // It trembles before it leaves, or the older Androids let go where they expected it next.
            float part = Math.min(i, 10) / 10f, tremble = i == 11 ? 1 : 0;
            send(MotionEvent.obtain(down, SystemClock.uptimeMillis(),
                    i == 0 ? MotionEvent.ACTION_DOWN : MotionEvent.ACTION_MOVE,
                    o[0] + x + dx * part + tremble, o[1] + y + dy * part + tremble, 0));
        }
        send(MotionEvent.obtain(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, o[0] + x + dx, o[1] + y + dy,
                0));
        instr.waitForIdleSync();
    }
}
