package org.freekey;

import static org.junit.Assert.*;

import android.os.SystemClock;
import android.text.InputType;
import android.view.MotionEvent;
import android.view.inputmethod.InputMethodManager;

import org.junit.Test;

/** Typing with taps: capitals, spaces and what the app does to the text meanwhile. */
public class KeyboardTest extends KeyboardHarness {
    // ------------------------------------------------------------ capitals

    @Test public void capitalsFieldGetsCapitals() throws Exception {
        open(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS, 0);
        type("hello");
        expect("HELLO");
    }

    @Test public void everyWordOfANameGetsItsCapital() throws Exception {
        open(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS, 0);
        type("anna b");
        expect("Anna B");
    }

    // ------------------------------------------------------------ punctuation

    @Test public void aClosingQuoteGoesBeforeTheSpace() throws Exception {
        openText();
        tap(Key.SYMBOLS);
        type("\"");
        tap(Key.LETTERS);
        type("ok,");
        tap(Key.SYMBOLS);
        type("\"");
        expect("\"Ok,\" ");
        tap(Key.LETTERS);
        type("she said,");
        tap(Key.SYMBOLS);
        type("\"");
        expect("\"Ok,\" she said, \""); // this one opens
    }

    @Test public void aSpaceAlreadyThereIsNotDoubled() throws Exception {
        openText();
        put("hello world");
        instr.runOnMainSync(() -> activity.field.setSelection(5));
        SystemClock.sleep(300); // the keyboard hears of it
        type(",");
        expect("hello, world");
    }

    @Test public void aLineBelowIsNoSpace() throws Exception {
        open(TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE, 0);
        put("milk\nbread");
        instr.runOnMainSync(() -> activity.field.setSelection(4));
        SystemClock.sleep(300);
        type(",");
        expect("milk, \nbread");
    }

    @Test public void anAppThatRestartsTheInputDoesNotDoubleTheSpace() throws Exception {
        openText();
        type("house.");
        restart();
        type(" ");
        expect("House. ");
    }

    @Test public void doubleSpaceTypesPeriod() throws Exception {
        openText();
        type("house  ");
        expect("House. ");
        type("a");
        expect("House. A");
    }

    @Test public void fullStopBringsItsSpace() throws Exception {
        openText();
        type("house.");
        expect("House. ");
        type(" ");
        expect("House. ");             // the usual space is not doubled
        type("a.");
        expect("House. A."); // it may be "a.m."
        type("..");
        expect("House. A...");
        close();
        open(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, 0);
        type("a.b");
        expect("a.b");
    }

    @Test public void anAddressGetsNoSpaces() throws Exception {
        openText();
        type("see www.google.com now ");
        expect("See www.google.com now ");
    }

    @Test public void allPunctuationBringsItsSpace() throws Exception {
        openText();
        type("house,");
        expect("House, ");
        type("how");
        tap(Key.SYMBOLS);
        type("?!");
        expect("House, how?! ");
        tap(Key.LETTERS);
        type("ok");
        tap(Key.SYMBOLS);
        type(":)");
        expect("House, how?! Ok:) ");
        type("1,5 10:30");
        expect("House, how?! Ok:) 1,5 10:30");
    }

    // ------------------------------------------------------------ touches

    @Test public void fastTypingIsNotLost() throws Exception {
        openText();
        for (char c : "this keyboard must keep up with people who type fast ".toCharArray()) {
            Key k = key(c);
            tapAt(k.cx(), k.cy());
        }
        expect("This keyboard must keep up with people who type fast ");
    }

    @Test public void overlappingFingersKeepTheOrder() throws Exception {
        openText();
        Key n = key('n'), o = key('o');
        long t = SystemClock.uptimeMillis();
        inject(t, MotionEvent.ACTION_DOWN, n);
        inject(t, MotionEvent.ACTION_POINTER_DOWN | 1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT, n, o);
        inject(t, MotionEvent.ACTION_POINTER_UP, n, o); // the first finger leaves first
        inject(t, MotionEvent.ACTION_UP, new int[]{1}, o);
        expect("No");
    }

    @Test public void aGreekLetterAmongTheSymbolsIsASymbol() throws Exception {
        openText();
        tap(Key.SYMBOLS);
        tap(Key.SYMBOLS2);
        type("π ");
        expect("π ");
    }

    @Test public void longPressPicksAlternatives() throws Exception {
        openText();
        type("r");
        Key e = key('e');
        touch(MotionEvent.ACTION_DOWN, e.cx(), e.cy());
        SystemClock.sleep(600);
        touch(MotionEvent.ACTION_MOVE, e.cx() + 2 * e.w, e.cy());
        touch(MotionEvent.ACTION_UP, e.cx() + 2 * e.w, e.cy());
        expect("Ré");
    }

    // ------------------------------------------------------------ the app and its text

    @Test public void anotherFieldOfTheSameViewGetsItsOwnCapitals() throws Exception {
        open(TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS, 0);
        instr.runOnMainSync(() -> activity.field.setInputType(TEXT));
        SystemClock.sleep(300);
        type("so");
        expect("So");
    }

    @Test public void shownAgainInTheSameFieldItKnowsWhatWasTyped() throws Exception {
        openText();
        type("hello ");
        shell("input keyevent 4");
        until("keyboard hidden", () -> !keyboard.isShown());
        InputMethodManager m = app.getSystemService(InputMethodManager.class);
        until("keyboard shown", () -> m.showSoftInput(activity.field, 0) && keyboard.isShown());
        SystemClock.sleep(500); // slide-in animation
        type("world");
        expect("Hello world");
    }

    @Test public void anAppThatRestartsTheInputDoesNotLoseTheKeyHeld() throws Exception {
        Prefs.store(app).edit().putString("long_press", "5000").commit(); // a slow phone is not the point here
        openText();
        Key k = key('a');
        touch(MotionEvent.ACTION_DOWN, k.cx(), k.cy());
        instr.runOnMainSync(() -> app.getSystemService(InputMethodManager.class).restartInput(activity.field));
        SystemClock.sleep(200);
        touch(MotionEvent.ACTION_UP, k.cx(), k.cy());
        expect("A");
    }

    @Test public void deletingASelectionKeepsTheTextBefore() throws Exception {
        openText();
        type("hello world ");
        expect("Hello world ");
        instr.runOnMainSync(() -> activity.field.setSelection(6, 12));
        SystemClock.sleep(300);
        tap(Key.DELETE);
        expect("Hello ");
        type("there ");
        expect("Hello there ");
    }

    @Test public void appClearingTheFieldMidWordStartsAfresh() throws Exception {
        openText();
        type("hel");
        expect("Hel");
        instr.runOnMainSync(() -> activity.field.setText(""));
        SystemClock.sleep(300);
        type("no");
        expect("No");
    }

    @Test public void restartingTheInputKeepsThePage() throws Exception {
        openText();
        tap(Key.SYMBOLS);
        instr.runOnMainSync(() -> activity.getSystemService(InputMethodManager.class).restartInput(activity.field));
        SystemClock.sleep(500);
        assertEquals(Key.PAGE_SYMBOLS, keyboard.page);
    }
}
