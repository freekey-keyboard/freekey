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
    boolean continues(Field old) { return old != null && !selected && before(KEEP).equals(old.before(KEEP)); }

    private String ask() {
        CharSequence s = ic == null ? null : ic.getTextBeforeCursor(KEEP, 0);
        return s == null ? "" : s.toString();
    }

    /** At most {@code n} characters before the cursor (up to KEEP). */
    String before(int n) { return left.substring(Math.max(0, left.length() - n)); }

    void commit(String s) {
        replace(0, s);
        if (ic != null) ic.commitText(s, 1);
    }

    private void replace(int n, CharSequence s) {
        selected = false;
        left.setLength(Math.max(0, left.length() - n));
        left.append(s);
        cursor += s.length() - n;
        if (left.length() > 4 * KEEP) left.delete(0, left.length() - KEEP);
    }

    /** Replaces the {@code n} characters before the cursor. */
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
     * the input when its text is all gone would never get what is written after a deletion: there they are marked
     * instead, where the app itself says that they are.
     */
    private void take(int n) {
        if (ic == null) return;
        ExtractedText t = n == left.length() ? ic.getExtractedText(new ExtractedTextRequest(), 0) : null;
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

    /** An arrow key has moved the cursor over {@code passed}: what is before it is known without asking the app. */
    void stepped(int direction, CharSequence passed) {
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
        selected = start != end;
        cursor = Math.min(start, end);
        left.replace(0, left.length(), ask());
        return true;
    }
}
