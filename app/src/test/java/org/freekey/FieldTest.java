package org.freekey;

import static org.junit.Assert.*;

import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.ExtractedText;
import android.view.inputmethod.InputConnection;

import java.lang.reflect.Proxy;

import org.junit.Test;

/** Field must always tell what the app's text really holds before the cursor. */
public class FieldTest {
    /** An app's text field, with the cursor at the end of its text. */
    private static final class App {
        final StringBuilder text = new StringBuilder();
        int composing; // length of the composing text, at the end
        int asked;     // how many times it was asked for its text
        final InputConnection connection = (InputConnection) Proxy.newProxyInstance(
                App.class.getClassLoader(), new Class<?>[]{InputConnection.class}, (p, method, args) -> {
                    switch (method.getName()) {
                        case "commitText": text.setLength(text.length() - composing); composing = 0;
                                text.append((CharSequence) args[0]); return true;
                        case "finishComposingText": composing = 0; return true;
                        case "setComposingRegion":
                                assertEquals(text.length(), args[1]);
                                composing = (int) args[1] - (int) args[0]; return true;
                        case "deleteSurroundingText":
                                assertTrue("some apps restart the input when emptied", text.length() > (int) args[0]);
                                text.setLength(text.length() - (int) args[0]); return true;
                        case "getTextBeforeCursor": asked++;
                                return text.substring(Math.max(0, text.length() - (int) args[0]));
                        case "getExtractedText":
                                ExtractedText all = new ExtractedText();
                                all.text = text.toString();
                                all.selectionStart = all.selectionEnd = text.length();
                                return all;
                        case "beginBatchEdit": case "endBatchEdit": return true;
                        default: throw new UnsupportedOperationException(method.getName());
                    }
                });

        App(String start) { text.append(start); }
    }

    private static Field open(App app) { return open(app, app.text.length(), app.text.length()); }

    private static Field open(App app, int start, int end) {
        EditorInfo info = new EditorInfo();
        info.initialSelStart = start;
        info.initialSelEnd = end;
        return new Field(app.connection, info, false);
    }

    @Test public void typingIsKnownWithoutAskingTheApp() {
        App app = new App("so ");
        Field f = open(app);
        int asked = app.asked;
        f.commit("the ");
        f.rewrite(1, ", ");
        assertEquals("so the, ", f.before(64));
        assertEquals("so the, ", app.text.toString());
        assertEquals(asked, app.asked);
    }

    @Test public void aStartThatTellsOfLongAgoSpoilsNothing() {
        App app = new App("a word ".repeat(20));
        Field f = open(app, 0, 0);
        f.rewrite(1, ". ");
        assertEquals("a word ".repeat(19) + "a word. ", app.text.toString());
    }

    @Test public void longTextKeepsItsEnd() {
        App app = new App("");
        Field f = open(app);
        for (int i = 0; i < 200; i++) f.commit(i + " ");
        String end = app.text.substring(app.text.length() - Field.KEEP);
        assertEquals(end, f.before(Field.KEEP));
    }

    @Test public void reportsOfItsOwnTypingAreNotMoves() {
        Field f = open(new App("so "));
        for (String s : "the".split("")) f.commit(s);
        assertFalse("late", f.moved(3, 4, 4));
        assertFalse("some at once", f.moved(4, 6, 6));
        assertEquals("so the", f.before(64));
    }

    @Test public void aMovedCursorAsksAgain() {
        App app = new App("one two");
        Field f = open(app);
        f.commit("s");
        app.text.setLength(3); // what is before the cursor now
        assertTrue(f.moved(8, 3, 3));
        assertEquals("one", f.before(64));
    }

    @Test public void aFieldClearedByTheAppIsEmpty() {
        App app = new App("");
        Field f = open(app);
        f.commit("hello");
        assertFalse(f.moved(0, 5, 5));
        app.text.setLength(0);
        assertTrue(f.moved(5, 0, 0));
        assertEquals("", f.before(64));
    }

    @Test public void backspaceTakesAWholeEmojiOrOnlyTheSelection() {
        Field f = open(new App("a😀"));
        f.deleted();
        assertEquals("a", f.before(64));
        f.deleted();
        f.deleted();
        assertEquals("", f.before(64));
        Field selected = open(new App("ab"), 2, 5);
        selected.deleted();
        assertEquals("ab", selected.before(64));
    }

    @Test public void arrowsMoveOverWhatIsKnown() {
        App app = new App("a😀");
        Field f = open(app);
        int asked = app.asked;
        f.stepped(-1, "😀");
        assertEquals("a", f.before(64));
        assertFalse(f.moved(3, 1, 1));
        f.stepped(1, "😀");
        assertEquals("a😀", f.before(64));
        assertFalse(f.moved(1, 3, 3));
        assertEquals(asked, app.asked);
    }

    @Test public void anArrowIntoTheUnknownBelievesTheNextReport() {
        App app = new App("ab");
        Field f = open(app);
        f.stepped(1, null);
        app.text.append("c");
        assertTrue(f.moved(2, 3, 3));
        assertEquals("abc", f.before(64));
    }
}
