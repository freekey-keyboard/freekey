package org.freekey;

import static org.junit.Assert.*;

import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;

import org.junit.Test;

import java.util.Arrays;

/** Typing with taps: corrections, capitals, spaces and what the app does to the text meanwhile. */
public class KeyboardTest extends KeyboardHarness {
    // ------------------------------------------------------------ corrections

    @Test public void autocorrectsAndBackspaceUndoes() throws Exception {
        openText();
        type("helko ");
        expect("Hello ");
        tap(Key.DELETE);
        expect("Helko ");
    }

    @Test public void anAppThatRestartsTheInputLetsTheCorrectionBeUndone() throws Exception {
        openText();
        type("helko ");
        restart();
        tap(Key.DELETE);
        expect("Helko ");
    }

    @Test public void aWordGoesOnWhenTheAppRestartsTheInput() throws Exception {
        openText();
        type("helk");
        restart();
        type("o");
        restart();
        type(" ");
        expect("Hello ");
    }

    @Test public void aNumberRowAddedInMidWordDoesNotSpoilIt() throws Exception {
        openText();
        type("hello");
        Prefs.store(app).edit().putBoolean(Prefs.NUMBER_ROW, true).commit();
        restart(); // like the field to try the keyboard
        type(" ");
        expect("Hello ");
    }

    @Test public void anAppThatRestartsTheInputWhenEmptiedKeepsTheWord() throws Exception {
        openText();
        instr.runOnMainSync(() -> activity.field.addTextChangedListener(new TextWatcher() {
            private int before;
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                before = s.length();
            }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) {
                if (before == 0 || s.length() == 0) // another enter key
                    app.getSystemService(InputMethodManager.class).restartInput(activity.field);
            }
        }));
        type("h");
        SystemClock.sleep(300);
        type("elko ");
        expect("Hello ");
    }

    @Test public void anApostropheKeepsTheCapitalOfTheWordBefore() throws Exception {
        openText();
        type("and i");
        tap(Key.SYMBOLS);
        type("'");
        tap(Key.LETTERS);
        type("m ");
        expect("And I'm ");
    }

    @Test public void withoutSuggestionsTheCorrectionStays() throws Exception {
        openText(); // the strip tells when the dictionary is loaded
        close();
        Prefs.store(app).edit().putBoolean(Prefs.SUGGESTIONS, false).commit();
        open(TEXT, 0);
        type("helko");
        assertEquals("", String.join("", keyboard.strip));
        type(" ");
        expect("Hello ");
    }

    @Test public void aSuggestionBeforeACommaAddsNoSpace() throws Exception {
        openText();
        put("I saw hous, then");
        instr.runOnMainSync(() -> activity.field.setSelection(10));
        SystemClock.sleep(300); // the keyboard hears of it
        type("e");
        until("suggestion", () -> keyboard.strip[1].equals("house"));
        tapSuggestion(1);
        expect("I saw house, then");
    }

    @Test public void initialsAndAbbreviationsStayAsTyped() throws Exception {
        openText();
        type("u.s. troops for e.g. this ");
        expect("U.s. troops for e.g. this ");
        type("i can");
        tap(Key.SYMBOLS);
        type("'");
        tap(Key.LETTERS);
        type("t.then ");
        expect("U.s. troops for e.g. this I can't. Then ");
    }

    @Test public void halfAWordIsNotCorrectedByEnter() throws Exception {
        open(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_DONE);
        waitForModel();
        put("i did't know");
        instr.runOnMainSync(() -> activity.field.setSelection(5));
        SystemClock.sleep(300);
        type("n");
        tap(Key.ENTER);
        expect("i didn't know");
    }

    @Test public void capitalsOfOnesOwnAreNotCorrected() throws Exception {
        openText();
        type("send the ");
        doubleTap(Key.SHIFT);
        type("url ");
        tap(Key.SHIFT);
        type("please ");
        expect("Send the URL please ");
        type("vitamins");
        tap(Key.SYMBOLS);
        type(":");
        tap(Key.LETTERS);
        tap(Key.SHIFT);
        type("d and ");
        expect("Send the URL please vitamins: D and ");
    }

    @Test public void lettersAfterADigitOrADotAreNoWord() throws Exception {
        openText();
        type("in the ");
        tap(Key.SYMBOLS);
        type("60");
        tap(Key.LETTERS);
        type("s it was at five a.m. and ");
        expect("In the 60s it was at five a.m. and ");
    }

    @Test public void theNextWordCorrectsTheOneBefore() throws Exception {
        openText();
        type("it was form my "); // "it is form" is corrected at once when the networks have read "it is"
        expect("It was from my ");
        tap(Key.DELETE);
        expect("It was form my ");
    }

    @Test public void aWordTakenBackIsNotCorrectedAgain() throws Exception {
        openText();
        type("helko ");
        expect("Hello ");
        tap(Key.DELETE); // undoes the correction
        expect("Helko ");
        tap(Key.DELETE);
        tap(' ');
        expect("Helko ");
    }

    @Test public void forgottenApostropheIsAdded() throws Exception {
        openText();
        type("dont ");
        expect("Don't ");
    }

    @Test public void aWordAlreadyRightIsOfferedOnce() throws Exception {
        openText();
        type("i");
        until("suggestion", () -> keyboard.strip[1].equals("I"));
        assertNotEquals("I", keyboard.strip[0]);
    }

    @Test public void straySpaceIsRepairedAndBackspaceUndoesIt() throws Exception {
        openText();
        type("in");
        Key c = key('c'), space = key(' ');
        tapAt(c.cx(), space.y + space.h * 0.35f); // aiming at c, too low
        expect("In ");
        type("redible ");
        expect("Incredible ");
        tap(Key.DELETE);
        expect("In redible ");
    }

    @Test public void aNewEndingBelongsToTheWordBeforeIt() throws Exception {
        openText();
        type("my taxi ");
        for (int i = 0; i < 2; i++) tap(Key.DELETE);
        expect("My tax");
        type("i ");
        expect("My taxi "); // alone, it would become "I"
    }

    @Test public void deletingTheSpaceTakesTheWordBack() throws Exception {
        openText();
        type("thank ");
        tap(Key.DELETE);
        expect("Thank");
        until("the word is back", () -> keyboard.strip[1].equals("Thank"));
        type("s ");
        expect("Thanks ");
    }

    @Test public void addressBarsAreCorrectedButNotAddressesNorFieldsAskingForNoSuggestions() throws Exception {
        int uri = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI;
        Object[][] cases = { // field, typed, expected
                {uri, "helko ", "hello "}, // a search in a browser's address bar
                {uri, "www.helko ", "www.helko "}, // an address
                {InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, "helko.so ", "helko.so "},
                {InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, "helko ", "helko "}};
        for (Object[] c : cases) {
            open((int) c[0], 0);
            waitForModel();
            type((String) c[1]);
            expect((String) c[2]);
            close();
        }
    }

    // ------------------------------------------------------------ dictation

    @Test public void aDictatedPhraseIsShownThenWrittenAsASentenceGoesOn() throws Exception {
        openText();
        type("so ");
        instr.runOnMainSync(() -> FreeKeyService.running.onVoicePart("The house"));
        expect("So the house");
        instr.runOnMainSync(() -> FreeKeyService.running.onVoiceText("The house is red."));
        expect("So the house is red. ");
        type("yes");
        expect("So the house is red. Yes");
    }

    @Test public void aDictationThatHearsNothingLeavesTheSelectedText() throws Exception {
        openText();
        put("hello");
        instr.runOnMainSync(() -> {
            activity.field.selectAll();
            FreeKeyService.running.onVoicePart(" ");
            FreeKeyService.running.onVoiceText("");
            FreeKeyService.running.onVoiceText(null);
        });
        instr.waitForIdleSync();
        expect("hello");
    }

    // ------------------------------------------------------------ suggestions

    @Test public void suggestionThenCommaFixesSpacing() throws Exception {
        openText();
        type("hello");
        until("suggestion", () -> keyboard.strip[1].equals("Hello"));
        tapSuggestion(1);
        expect("Hello ");
        type(",");
        expect("Hello, ");
    }

    @Test public void suggestionReplacesTheLetterStillHeld() throws Exception {
        openText();
        type("hell");
        until("suggestion", () -> keyboard.strip[1].startsWith("He"));
        String word = keyboard.strip[1];
        Key o = key('o'), middle = new Key("", 0, null, 1);
        middle.x = keyboard.getWidth() / 2f;
        middle.y = 20;
        long t = SystemClock.uptimeMillis();
        inject(t, MotionEvent.ACTION_DOWN, o);
        inject(t, MotionEvent.ACTION_POINTER_DOWN | 1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT, o, middle);
        inject(t, MotionEvent.ACTION_POINTER_UP | 1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT, o, middle);
        inject(t, MotionEvent.ACTION_UP, o);
        expect(word + " ");
    }

    @Test public void aHeldSuggestionIsForgottenOnlyIfConfirmed() throws Exception {
        openText();
        String word = keyboard.strip[1];
        holdSuggestion(1);
        until("asks", () -> keyboard.strip[2].equals(app.getString(R.string.delete)));
        tapSuggestion(0);
        until("cancelled", () -> keyboard.strip[1].equals(word));
        holdSuggestion(1);
        until("asks again", () -> keyboard.strip[2].equals(app.getString(R.string.delete)));
        tapSuggestion(2);
        until("forgotten", () -> !keyboard.strip[1].isEmpty() && !Arrays.asList(keyboard.strip).contains(word));
        expect("");
    }

    // ------------------------------------------------------------ capitals

    @Test public void shiftChangesTheCaseOfTheWordBeingTyped() throws Exception {
        openText();
        type("hello world");
        tap(Key.SHIFT);
        expect("Hello World");
        tap(Key.SHIFT);
        expect("Hello WORLD");
        tap(Key.SHIFT);
        expect("Hello world");
        tap(Key.SHIFT);
        tap(Key.SHIFT);
        type("s");
        expect("Hello WORLDS"); // all capitals: the letters after it too
    }

    @Test public void aNameOrATagIsLeftAsTyped() throws Exception {
        openText();
        type("hi ");
        tap(Key.SYMBOLS);
        type("@");
        tap(Key.LETTERS);
        type("johnd ");
        tap(Key.SYMBOLS);
        type("#");
        tap(Key.LETTERS);
        type("tbt ");
        expect("Hi @johnd #tbt ");
    }

    @Test public void aDigitAtTheEndIsNoSlip() throws Exception {
        Prefs.store(app).edit().putBoolean(Prefs.NUMBER_ROW, true).commit();
        openText();
        type("the co2 ");
        expect("The co2 ");
    }

    @Test public void capitalsFieldGetsCapitals() throws Exception {
        open(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS, 0);
        waitForModel();
        type("dont ");
        expect("DON'T ");
        close();
        open(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, 0);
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

    @Test public void apostropheSplitsWords() throws Exception {
        openText();
        type("o");
        Key v = key('v'); // the apostrophe is its long press, as preselected
        holdAt(v.cx(), v.cy(), 600);
        type("clock.");
        expect("O'clock. ");
    }

    // ------------------------------------------------------------ touches

    @Test public void hitboxGrowsAtTheEdgeOnly() throws Exception {
        openText();
        type("becaus");
        tap('w', 0.4f); // right edge of W, next to the expected E
        expect("Because");
        tap(Key.DELETE);
        tap('w', 0);    // centre of W
        expect("Becausw");
    }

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
        hideAndShow();
        type("world");
        expect("Hello world");
    }

    @Test public void shownAgainInALongTextItGoesOnWithTheWordAtItsEnd() throws Exception {
        openText();
        String text = "a long text ".repeat(8);
        instr.runOnMainSync(() -> activity.field.append(text + "hel"));
        hideAndShow();
        type("p");
        expect(text + "help");
    }

    private void hideAndShow() throws Exception {
        shell("input keyevent 4");
        until("keyboard hidden", () -> !keyboard.isShown());
        InputMethodManager m = app.getSystemService(InputMethodManager.class);
        until("keyboard shown", () -> m.showSoftInput(activity.field, 0) && keyboard.isShown());
        SystemClock.sleep(500); // slide-in animation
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

    @Test public void textPutByTheAppIsTheContext() throws Exception {
        openText();
        put("see the ");
        assertFalse("mid-sentence", keyboard.strip[1].isEmpty() || Character.isUpperCase(keyboard.strip[1].charAt(0)));
        type("dog ");
        expect("see the dog ");
    }

    /**
     * The system starts the keyboard again after killing it, and tells it where the cursor was
     * when the field was opened.
     */
    @Test public void aKeyboardStartedMidWordKeepsTheWord() {
        instr.runOnMainSync(() -> {
            BaseInputConnection ic = new BaseInputConnection(new View(app), true);
            ic.setComposingText("co", 1);
            EditorInfo old = new EditorInfo();
            old.initialSelStart = old.initialSelEnd = 0;
            Field field = new Field(ic, old, false);
            field.compose("m");
            assertEquals("com", ic.getEditable().toString());
            assertFalse("knows where it is", field.moved(2, 3, 3));
        });
    }

    @Test public void anAppThatRestylesItsTextGetsEachWordOnce() throws Exception {
        open(TEXT, 0, true);
        waitForModel();
        type("hello world ");
        expect("Hello world ");
        tap(Key.DELETE);
        expect("Hello world");
        tap(Key.DELETE);
        expect("Hello worl");
        type("d");
        expect("Hello world");
        tap(Key.DELETE);
        tap(Key.DELETE);
        expect("Hello wor");
    }

    @Test public void restartingTheInputKeepsThePage() throws Exception {
        openText();
        tap(Key.SYMBOLS);
        instr.runOnMainSync(() -> activity.getSystemService(InputMethodManager.class).restartInput(activity.field));
        SystemClock.sleep(500);
        assertEquals(Key.PAGE_SYMBOLS, keyboard.page);
    }
}
