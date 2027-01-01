package org.freekey;

import static org.junit.Assert.*;

import android.app.UiAutomation;
import android.graphics.Rect;
import android.os.SystemClock;
import android.text.InputType;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;
import android.view.inputmethod.EditorInfo;
import android.widget.ListView;
import android.widget.TextView;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** The emoji panel: typing, searching and what it remembers. */
public class EmojiPanelTest extends KeyboardHarness {
    @Test public void emojiFollowTheWordAndTheLettersComeBack() throws Exception {
        openText();
        type("hello");
        int height = keyboard.getHeight();
        openEmoji();
        assertEquals("same height", height, keyboard.getHeight());
        tapEmoji("😀", true);
        expect("Hello😀");
        tap(Key.LETTERS); // the panel has no space bar: its last row is ABC, the tabs and delete
        type(" world");
        expect("Hello😀 world");
    }

    @Test public void backspaceDeletesWholeEmoji() throws Exception {
        openText();
        openEmoji();
        put("hi 👍👋🏽🇮🇹👩‍👩‍👧‍👦");
        tap(Key.DELETE);
        expect("hi 👍👋🏽🇮🇹");
        tap(Key.DELETE);
        expect("hi 👍👋🏽");
        tap(Key.DELETE);
        expect("hi 👍");
        put("hi 👍👩‍👩‍👧‍👦🇮🇹");
        Key d = key(Key.DELETE);
        touch(MotionEvent.ACTION_DOWN, d.cx(), d.cy());
        SystemClock.sleep(200); // less than what starts the repetition
        touch(MotionEvent.ACTION_MOVE, d.cx() - d.w * 0.7f, d.cy()); // a slide takes words: here, one emoji
        touch(MotionEvent.ACTION_UP, d.cx() - d.w * 0.7f, d.cy());
        expect("hi 👍");
    }

    @Test public void recentEmojiComeFirst() throws Exception {
        openText();
        openEmoji();
        tapEmoji("😀", true);
        tapEmoji("😃", true);
        expect("😀😃");
        tap(Key.LETTERS);
        openEmoji();
        ListView list = listOf(find("😀", true));
        find(app.getString(R.string.emoji_recent), true); // named too
        until("recent first", () -> list.getItemAtPosition(0).equals(Arrays.asList("😃", "😀")));
    }

    @Test public void theChosenSkinToneIsRemembered() throws Exception {
        openText();
        openEmoji();
        chooseTone();
        expect("👋🏽");
        tap(Key.LETTERS);
        openEmoji();
        tapLabelled(group(1));
        tapEmoji("👋🏽", true);
        expect("👋🏽👋🏽");
        assertEquals(Collections.singletonList("👋🏽"), Prefs.emoji(app, Prefs.EMOJI_TONES));
    }

    @Test public void emojiAreNotRememberedInPasswordsOrIncognito() throws Exception {
        int[][] fields = {{InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, 0},
                {TEXT, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING}};
        for (int[] f : fields) {
            open(f[0], f[1]);
            openEmoji();
            tapEmoji("😀", true);
            chooseTone();
            expect("😀👋🏽");
            find("👋", true); // the panel keeps showing the plain one
            assertTrue(Prefs.emoji(app, Prefs.RECENT_EMOJI).isEmpty());
            assertTrue(Prefs.emoji(app, Prefs.EMOJI_TONES).isEmpty());
            close();
        }
    }

    @Test public void anEmojiIsSuggestedForTheWord() throws Exception {
        openText();
        type("pizza");
        until("while it is typed", () -> keyboard.strip[2].equals("🍕"));
        type(" ");
        until("and just after it", () -> keyboard.strip[2].equals("🍕"));
        holdSuggestion(2); // nothing to forget
        assertEquals("🍕", keyboard.strip[2]);
        tapSuggestion(2);
        expect("Pizza 🍕 ");
        until("once", () -> !keyboard.strip[2].equals("🍕"));
        assertEquals(Collections.singletonList("🍕"), Prefs.emoji(app, Prefs.RECENT_EMOJI));
        type("pizza");
        until("again", () -> keyboard.strip[2].equals("🍕"));
        tapSuggestion(2);
        expect("Pizza 🍕 🍕 "); // in place of the word, like any suggestion
        type("pizza");
        until("again", () -> keyboard.strip[2].equals("🍕"));
        holdSuggestion(1);
        until("asks", () -> keyboard.strip[2].equals(app.getString(R.string.delete)));
        tapSuggestion(2);
        until("forgotten", () -> !keyboard.strip[2].equals(app.getString(R.string.delete)));
        assertFalse(activity.field.getText().toString().endsWith("🍕 ")); // the answer, not the emoji
        close();
        open(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, 0);
        type("pizza");
        until("suggestions", () -> keyboard.strip[1].equals("pizza"));
        assertNotEquals("in an address", "🍕", keyboard.strip[2]);
        close();
        Prefs.store(app).edit().putBoolean(Prefs.EMOJI_SUGGESTIONS, false).commit();
        openText();
        type("pizza");
        until("suggestions", () -> keyboard.strip[1].equals("Pizza"));
        assertNotEquals("🍕", keyboard.strip[2]);
    }

    @Test public void emojiAreSearchedByNameInThePanel() throws Exception {
        openText();
        type("cheers ");
        openEmoji();
        find(group(0), true); // each group is named
        tapEmoji(app.getString(R.string.search_emoji), false);
        find(app.getString(R.string.emoji_results), false);
        type("beer");
        find("beer", false); // in the search bar
        until("only those called so", () -> Screen.find(v -> v instanceof TextView && v.isShown()
                && "😀".contentEquals(((TextView) v).getText())) == null);
        tapEmoji("🍺", true);
        tapEmoji("🍺", true); // still searching
        expect("Cheers 🍺🍺");
        tapLabelled(app.getString(R.string.clear));
        find(app.getString(R.string.search_emoji), false); // the query is gone, the search is not
        type("pizza");
        tapEmoji("🍕", true);
        expect("Cheers 🍺🍺🍕");
        tapLabelled(app.getString(R.string.back));
        find("😀", true); // the whole panel again
        tap(Key.LETTERS);
        type(" ok");
        expect("Cheers 🍺🍺🍕 ok");
    }

    @Test public void inLandscapeTheSearchLeavesAllTheKeysInSight() throws Exception {
        UiAutomation phone = instr.getUiAutomation();
        phone.setRotation(UiAutomation.ROTATION_FREEZE_90);
        try {
            openText();
            openEmoji();
            tapEmoji(app.getString(R.string.search_emoji), false);
            type("beer");
            find("🍺", true);
            Rect seen = new Rect();
            until("every key in sight", () -> keyboard.getGlobalVisibleRect(seen)
                    && seen.height() == keyboard.getHeight());
        } finally {
            close(); // before the screen turns back and makes another activity
            phone.setRotation(UiAutomation.ROTATION_UNFREEZE);
        }
    }

    @Test public void pickingDoesNotMoveTheEmojiFound() throws Exception {
        openText();
        openEmoji();
        tapEmoji(app.getString(R.string.search_emoji), false);
        type("heart");
        ListView list = (ListView) Screen.find(v -> v instanceof ListView && v.isShown());
        List<?> row = (List<?>) list.getItemAtPosition(0);
        String third = (String) row.get(2);
        for (int i = 0; i < 3; i++) tapEmoji(third, true);
        expect(third + third + third);
        assertEquals(row, list.getItemAtPosition(0));
    }

    // ------------------------------------------------------------ helpers

    private void openEmoji() throws Exception {
        tapAt(keyboard.getWidth() - 22 * dp, 22 * dp);
        find("😀", true);
    }

    private void chooseTone() throws Exception {
        tapLabelled(group(1));
        float[] at = centre(find("👋", true));
        holdAt(at[0], at[1], 1000);
        tapEmoji("👋🏽", true);
    }

    private void tapEmoji(String s, boolean inList) throws Exception {
        float[] at = centre(find(s, inList));
        tapAt(at[0], at[1]);
        instr.waitForIdleSync();
    }

    /** Waits for an emoji or a name in the list, or for a text outside it. */
    private View find(String s, boolean inList) throws Exception {
        View[] found = {null};
        until(s, () -> (found[0] = Screen.find(v -> v instanceof TextView && v.isShown() && v.getWidth() > 0
                && s.contentEquals(((TextView) v).getText()) && (listOf(v) != null) == inList)) != null);
        return found[0];
    }

    private static ListView listOf(View v) {
        for (Object p = v.getParent(); p instanceof View; p = ((View) p).getParent())
            if (p instanceof ListView) return (ListView) p;
        return null;
    }

    /**
     * Taps what is announced so, like an icon. Only FreeKey's own: the navigation bar drawn in the
     * keyboard's window has a Back button too, which closes it.
     */
    private void tapLabelled(String s) throws Exception {
        View[] found = {null};
        until(s, () -> (found[0] = Screen.find(v -> v.isShown() && v.getWidth() > 0 && inKeyboard(v)
                && s.equals(String.valueOf(v.getContentDescription())))) != null);
        float[] at = centre(found[0]);
        tapAt(at[0], at[1]);
        instr.waitForIdleSync();
    }

    private boolean inKeyboard(View v) {
        for (ViewParent p = v.getParent(); p != null; p = p.getParent()) if (p == keyboard.getParent()) return true;
        return false;
    }

    private String group(int i) { return app.getResources().getStringArray(R.array.emoji_groups)[i]; }

    private float[] centre(View v) {
        int[] at = where(v), origin = where(keyboard);
        return new float[]{at[0] - origin[0] + v.getWidth() / 2f, at[1] - origin[1] + v.getHeight() / 2f};
    }
}
