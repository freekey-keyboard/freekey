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
        boolean deletes = true;
        int changes;   // how many times it was written in
        int asked;     // how many times it was asked for its text
        final InputConnection connection = (InputConnection) Proxy.newProxyInstance(
                App.class.getClassLoader(), new Class<?>[]{InputConnection.class}, (p, method, args) -> {
                    switch (method.getName()) {
                        case "commitText": write((CharSequence) args[0]); composing = 0; return true;
                        case "setComposingText": write((CharSequence) args[0]);
                                composing = ((CharSequence) args[0]).length(); return true;
                        case "finishComposingText": composing = 0; return true;
                        case "setComposingRegion":
                                assertEquals(text.length(), args[1]);
                                composing = (int) args[1] - (int) args[0]; return true;
                        case "deleteSurroundingText":
                                assertTrue("some apps restart the input", deletes && text.length() > (int) args[0]);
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

        private void write(CharSequence s) {
            text.setLength(text.length() - composing);
            text.append(s);
            changes++;
        }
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
        f.compose("t");
        f.compose("teh");
        assertEquals("so teh", f.before(64));
        assertEquals("so ", f.beforeWord());
        f.commit("the ");
        f.rewrite(1, ", ");
        assertEquals("so the, ", f.before(64));
        assertEquals("so the, ", f.beforeWord());
        assertEquals("so the, ", app.text.toString());
        assertEquals(asked, app.asked);
    }

    @Test public void aStartThatTellsOfLongAgoSpoilsNothing() {
        App app = new App("a word ".repeat(20));
        Field f = open(app, 0, 0);
        assertEquals("word", f.resume(1));
        f.commit("world");
        assertEquals("a word ".repeat(19) + "a world", app.text.toString());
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
        f.compose("t");
        f.compose("th");
        f.compose("the");
        assertFalse("late", f.moved(3, 4, 4));
        assertFalse("some at once", f.moved(4, 6, 6));
        assertEquals("so ", f.beforeWord());
    }

    @Test public void aMovedCursorEndsTheWordAndAsksAgain() {
        App app = new App("one two");
        Field f = open(app);
        f.compose("s");
        app.text.setLength(3); // what is before the cursor now
        assertTrue(f.moved(8, 3, 3));
        assertEquals(0, app.composing);
        assertEquals("one", f.before(64));
        assertEquals("one", f.beforeWord());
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

    @Test public void aWordGoesOnWhenTheAppRestartsTheInput() {
        App app = new App("");
        Field f = open(app);
        f.compose("helko");
        Field again = open(app);
        assertTrue(again.continues(f));
        again.adopt(5);
        assertEquals("", again.beforeWord());
        assertEquals("helko", app.text.toString()); // nothing written yet: it might restart once more
        again.commit("hello ");
        assertEquals("hello ", app.text.toString());
    }

    @Test public void anAppThatRestartsTheInputGetsAWordInOneChange() {
        App app = new App("a word ".repeat(20));
        Field f = open(app);
        f.compose("helko");
        Field again = open(app);
        assertTrue(again.continues(f));
        again.adopt(5);
        app.deletes = false; // it would restart once more, and never get the rest
        again.commit("hello ");
        assertEquals("a word ".repeat(20) + "hello ", app.text.toString());
    }

    @Test public void aWordThatIsRightIsNotWrittenTwice() {
        App app = new App("");
        open(app).compose("hello");
        Field f = open(app);
        f.adopt(5);
        f.commit("hello");
        assertEquals("hello", f.beforeWord());
        assertEquals("hello", app.text.toString());
        assertEquals(1, app.changes);
    }

    @Test public void deletingTheSpaceTakesTheWordBack() {
        App app = new App("so perché ");
        Field f = open(app);
        assertEquals("perché", f.resume(1));
        assertEquals("so perché", app.text.toString());
        assertEquals(6, app.composing);
        assertEquals("so ", f.beforeWord());
        assertFalse(f.moved(10, 9, 9));
    }

    @Test public void aWordIsNotTakenBackWhereItIsUncertain() {
        assertEquals("no letters", "", open(new App("so 12 ")).resume(1));
        assertEquals("nothing to delete", "", open(new App("")).resume(1));
        assertEquals("a selection goes first", "", open(new App("so"), 0, 2).resume(0));
        assertEquals("half an emoji", "", open(new App("so😀")).resume(1));
        App changed = new App("so the ");
        Field f = open(changed);
        changed.text.replace(3, 6, "THE");
        assertEquals("the app has changed it", "", f.resume(1));
        assertEquals("so THE ", changed.text.toString());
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

    @Test public void aDroppedWordIsNoticedOnlyInAppsThatReportIt() {
        Field f = open(new App(""));
        f.compose("hi");
        f.moved(0, 2, 2);
        assertFalse("never reported any", f.dropped(2, 2, -1));
        assertFalse("still there", f.dropped(2, 2, 0));
        assertTrue(f.dropped(2, 2, -1));
        assertFalse("not caught up yet", f.dropped(1, 1, -1));
        f.finish();
        assertFalse("no word", f.dropped(2, 2, -1));
    }
}
