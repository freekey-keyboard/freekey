package org.freekey;

import android.os.Build;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.ExtractedText;
import android.view.inputmethod.ExtractedTextRequest;
import android.view.inputmethod.InputConnection;

/**
 * The text before the cursor, as the keyboard knows it. Asking the app means waiting for it, and a busy app would
 * freeze the typing: so the keyboard writes down what it types and asks only when the cursor moves for another reason.
 * It writes first and types after: in a field of this very app the answer may arrive before the call returns.
 */
final class Field {
    static final int KEEP = 64;

    private final InputConnection ic;
    private final StringBuilder left = new StringBuilder();
    private int cursor;      // where the cursor will be once the app has carried out everything asked so far
    int reported;            // where the app has last said it is
    private boolean selected; // some text is selected: the next edit replaces it
    private int composing;   // length of the word being typed, at the end of left
    private boolean loose;    // the app holds it as plain text since it restarted the input
    private boolean restarts; // the app has restarted the input while it was being typed in
    private boolean composes; // the app has reported a composing region: it can be trusted to tell when it drops ours
    private boolean lost;     // where the cursor went is unknown: the next report is believed

    /** {@code fresh}: nothing suggests that the app has changed the text after it wrote {@code info}. */
    Field(InputConnection ic, EditorInfo info, boolean fresh) {
        this.ic = ic;
        if (ic != null) ic.finishComposingText(); // of a keyboard that is gone: ours would replace it
        cursor = Math.min(info.initialSelStart, info.initialSelEnd);
        selected = info.initialSelStart != info.initialSelEnd;
        reported = info.initialSelStart;
        CharSequence s = fresh && Build.VERSION.SDK_INT >= 30 ? info.getInitialTextBeforeCursor(KEEP, 0) : null;
        left.append(s == null ? ask() : s);
        cursor = Math.max(cursor, left.length());
    }

    /** Whether nothing has changed since {@code old}: some apps restart the input at every key. */
    boolean continues(Field old) {
        if (old == null || selected) return false;
        String now = before(KEEP), then = old.before(KEEP);
        // after a deletion the old one knows less
        return now.equals(then) || then.length() >= KEEP / 2 && now.endsWith(then);
    }

    private String ask() {
        CharSequence s = ic == null ? null : ic.getTextBeforeCursor(KEEP, 0);
        return s == null ? "" : s.toString();
    }

    /** At most {@code n} characters before the cursor (up to KEEP). */
    String before(int n) { return left.substring(Math.max(0, left.length() - n)); }

    /** The same, without the word being typed. */
    String beforeWord() {
        int end = Math.max(0, left.length() - composing);
        return left.substring(Math.max(0, end - KEEP), end);
    }

    /**
     * The last {@code n} chars are the word being typed, started before the app restarted the input. The app hears of
     * it at the next change: if every change makes it restart, writing now would never end.
     */
    void adopt(int n) {
        composing = n;
        loose = n > 0;
        restarts = true;
    }

    /** Replaces the word being typed, if any. */
    void commit(String s) {
        if (loose && s.equals(before(composing))) finish(); // written already: once more would only restart the input
        else write(s, false);
    }

    void compose(CharSequence word) { write(word, true); }

    private void write(CharSequence s, boolean goesOn) {
        if (ic != null) ic.beginBatchEdit();
        if (loose) take(composing);
        loose = false;
        replace(composing, s);
        composing = goesOn ? s.length() : 0;
        if (ic == null) return;
        if (goesOn) ic.setComposingText(s, 1);
        else ic.commitText(s, 1);
        ic.endBatchEdit();
    }

    /**
     * Deletes the last {@code drop} chars, 0 or 1, and makes the letters before them the word being typed again.
     * Returns them, or "" having done nothing. Rewritten, not only marked: some apps restyle their text after a
     * deletion and lose the mark, so the next letter would write the word a second time.
     */
    String resume(int drop) {
        int end = left.length() - drop, n = 0;
        if (selected || ic == null || end < 0 || drop > 0 && Character.isSurrogate(left.charAt(end))) return "";
        while (n < end && Character.isLetter(left.charAt(end - 1 - n))) n++;
        if (n == 0 || n == end && end >= KEEP) return "";
        CharSequence real = ic.getTextBeforeCursor(n + drop, 0);
        String word = left.substring(end - n, end);
        if (real == null || !real.toString().equals(left.substring(end - n))) return ""; // the app has changed it
        ic.beginBatchEdit();
        take(n + drop);
        replace(n + drop, word);
        composing = n;
        ic.setComposingText(word, 1);
        ic.endBatchEdit();
        return word;
    }

    private void replace(int n, CharSequence s) {
        selected = false;
        left.setLength(Math.max(0, left.length() - n));
        left.append(s);
        cursor += s.length() - n;
        if (left.length() > 4 * KEEP) left.delete(0, left.length() - KEEP);
    }

    /** The word being typed becomes plain text. */
    void finish() {
        if (composing > 0 && ic != null) ic.finishComposingText();
        composing = 0;
        loose = false;
    }

    /** Replaces the {@code n} characters before the cursor; there must be no word being typed. */
    void rewrite(int n, String s) {
        if (ic != null) ic.beginBatchEdit();
        take(n);
        replace(n, s);
        if (ic == null) return;
        ic.commitText(s, 1);
        ic.endBatchEdit();
    }

    /**
     * Makes the next write replace the last {@code n} chars, which the app holds as plain text. An app that restarts
     * the input when its text changes, or when it is all gone, would never get what is written after a deletion: there
     * they are marked instead, where the app itself says that they are.
     */
    private void take(int n) {
        if (ic == null) return;
        ExtractedText t = restarts || n == left.length() ? ic.getExtractedText(new ExtractedTextRequest(), 0) : null;
        int end = t == null || t.text == null || t.selectionStart != t.selectionEnd ? -1 : t.selectionEnd;
        if (end >= n && end <= t.text.length() && t.text.subSequence(end - n, end).toString().equals(before(n)))
            ic.setComposingRegion(t.startOffset + end - n, t.startOffset + end);
        else ic.deleteSurroundingText(n, 0);
    }

    /**
     * Notes that a backspace key was sent. An emoji of many characters may go at once: then
     * {@link #moved} puts things right.
     */
    void deleted() {
        if (selected) { selected = false; return; } // only the selection goes
        if (left.length() == 0) return;
        int n = Character.charCount(left.codePointBefore(left.length()));
        left.setLength(left.length() - n);
        cursor -= n;
    }

    /**
     * True when the app has made the word being typed plain text on its own, as some do with mentions or
     * shortcodes: composing the next letter would then write the word a second time. Only in apps that have shown
     * they report composing text.
     */
    boolean dropped(int start, int end, int composingStart) {
        if (composingStart >= 0) { composes = true; return false; }
        return composes && !loose && composing > 0 && start == end && start == cursor;
    }

    /** The app no longer answers: it is restarting the input. */
    boolean gone() { return ic != null && ic.getTextBeforeCursor(1, 0) == null; }

    /** An arrow key has moved the cursor over {@code passed}: what is before it is known without asking the app. */
    void stepped(int direction, CharSequence passed) {
        finish();
        // moved() asks
        if (selected || direction < 0 && left.length() == 0 || direction > 0 && passed == null) { lost = true; return; }
        if (direction < 0) {
            int n = Character.charCount(left.codePointBefore(left.length()));
            left.setLength(left.length() - n);
            cursor -= n;
        } else {
            left.append(passed);
            cursor += passed.length();
        }
    }

    /** Called with the position the app reports. True when somebody else moved the cursor or changed the text. */
    boolean moved(int oldStart, int start, int end) {
        boolean followed = oldStart == reported; // or the app has changed the text while this field was being opened
        reported = start;
        if (start == end && !lost) {
            if (start == cursor) {
                // Deleting may have used up the text we knew. Only now has the app deleted it too, and
                // can tell what comes before.
                if (left.length() < Math.min(KEEP / 2, cursor)) {
                    String s = ask();
                    if (s.length() > left.length()) left.replace(0, left.length(), s);
                }
                return false;
            }
            // The app is only catching up with fast typing: it moves towards the place we expect.
            if (followed && (long) (start - oldStart) * (cursor - start) >= 0) return false;
        }
        lost = false;
        finish();
        selected = start != end;
        cursor = Math.min(start, end);
        left.replace(0, left.length(), ask());
        return true;
    }
}
