package org.freekey;

import static org.junit.Assert.*;

import android.os.SystemClock;
import android.text.InputType;
import android.view.MotionEvent;

import org.junit.Test;

/** Drawing words, and sliding on or holding the space bar and the delete key. */
public class GestureTest extends KeyboardHarness {
    // ------------------------------------------------------------ drawn words

    @Test public void drawingAWordTypesIt() throws Exception {
        openText();
        swipe("hello");
        expect("Hello");
        swipe("people");               // the space comes by itself
        expect("Hello people");
        type(".");
        expect("Hello people. ");
        swipe("thanks");
        expect("Hello people. Thanks");
        type("a");                     // tapping after a drawn word starts another one
        expect("Hello people. Thanks a");
    }

    @Test public void drawnWordCanBeReplacedOrDeleted() throws Exception {
        openText();
        swipe("hello");
        expect("Hello");
        String other = keyboard.strip[0];
        assertFalse(other.isEmpty());
        tapSuggestion(0);
        expect(other + " ");
        swipe("people");
        expect(other + " people");
        tap(Key.DELETE);
        expect(other + " ");
    }

    @Test public void aDigitAfterADrawnWordIsANumber() throws Exception {
        openText();
        swipe("house");
        tap(Key.SYMBOLS);
        type("3 ");
        expect("House 3 ");
    }

    @Test public void aDrawnWordIsCompleteAlsoWhenTheAppRestartsTheInput() throws Exception {
        openText();
        swipe("house");
        restart();
        type("a ");
        expect("House a ");
    }

    @Test public void shiftBeforeADrawnWordIsKept() throws Exception {
        openText();
        swipe("visit");
        tap(Key.SHIFT);
        swipe("house");
        expect("Visit House");
    }

    @Test public void swipingCanBeTurnedOffAndIsOffInPasswords() throws Exception {
        Prefs.store(app).edit().putString("long_press", "5000").commit(); // a slow finger is not the point here
        openText(); // with the dictionaries still loading no field would swipe
        close();
        open(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, 0);
        swipe("hello");
        expect("h");
        close();
        Prefs.store(app).edit().putBoolean("swipe", false).commit();
        openText();
        swipe("hello");
        expect("H");
    }

    // ------------------------------------------------------------ space bar

    @Test public void slidingOnSpaceMovesTheCursor() throws Exception {
        openText();
        type("home");
        slide(key(' '), -0.4f, 10);
        until("cursor moved", () -> activity.field.getSelectionStart() < 4);
        expect("Home");
    }

    @Test public void slidingOnSpaceAtTheEndKeepsTheWord() throws Exception {
        openText();
        type("hello");
        slide(key(' '), 0.4f, 10);
        tapSuggestion(1);
        expect("Hello ");
    }

    @Test public void aSentenceStartedFromItsFirstWordHasACapital() throws Exception {
        openText();
        type("home");
        slide(key(' '), -0.8f, 20);
        until("cursor at the start", () -> activity.field.getSelectionStart() == 0);
        type("a");
        expect("AHome");
    }

    // ------------------------------------------------------------ delete key

    @Test public void slidingLeftFromBackspaceDeletesWords() throws Exception {
        openText();
        type("one two three ");
        expect("One two three ");
        slide(key(Key.DELETE), -0.8f, 8);
        expect("One two ");
    }

    @Test public void wordsFarBackCanBeDeleted() throws Exception {
        openText();
        put("one two " + "seven ".repeat(30));
        Key d = key(Key.DELETE);
        for (int slide = 0; slide < 6; slide++) { // five words each
            slide(d, -3.1f, 31);
            SystemClock.sleep(100);
        }
        expect("one two ");
    }

    @Test public void holdingBackspaceDeletesWholeWords() throws Exception {
        openText();
        String all = "One two three four five six seven eight nine thirteen ";
        type("one two three four five six seven eight nine thirteen ");
        expect(all);
        tap(Key.DELETE);
        expect("One two three four five six seven eight nine thirteen"); // a tap: one letter
        Key d = key(Key.DELETE);
        touch(MotionEvent.ACTION_DOWN, d.cx(), d.cy());
        until("one word", () -> activity.field.getText().toString().endsWith("nine "));
        touch(MotionEvent.ACTION_UP, d.cx(), d.cy());
        expect("One two three four five six seven eight nine "); // held: the rest of the word, then whole words
        touch(MotionEvent.ACTION_DOWN, d.cx(), d.cy());
        until("more words", () -> activity.field.getText().length() < all.length() - 25);
        touch(MotionEvent.ACTION_UP, d.cx(), d.cy());
        SystemClock.sleep(300); // what was on its way
        until("whole words deleted last", () -> {
            String left = activity.field.getText().toString();
            return all.startsWith(left) && (left.isEmpty() || left.endsWith(" "));
        });
    }

    @Test public void holdingBackspaceLongerDeletesWordsFaster() throws Exception {
        openText();
        put("word ".repeat(40));
        Key d = key(Key.DELETE);
        holdAt(d.cx(), d.cy(), 3000);
        SystemClock.sleep(300); // what was on its way
        int gone = 40 - activity.field.getText().toString().split(" ", -1).length + 1;
        assertTrue(gone + " words in 3 s", gone > 12); // at one word every 250 ms it would be 10
    }

    // ------------------------------------------------------------ helpers

    /** Slides sideways from the centre of a key, by this many of its widths. */
    private void slide(Key k, float widths, int steps) {
        touch(MotionEvent.ACTION_DOWN, k.cx(), k.cy());
        for (int i = 1; i <= steps; i++) touch(MotionEvent.ACTION_MOVE, k.cx() + widths * k.w * i / steps, k.cy());
        touch(MotionEvent.ACTION_UP, k.cx() + widths * k.w, k.cy());
    }
}
