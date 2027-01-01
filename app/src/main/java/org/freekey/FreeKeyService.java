package org.freekey;

import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.os.SystemClock;
import android.text.InputType;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;

import java.util.Locale;
import java.util.regex.Pattern;

/** The keyboard: turns keys into text. */
public final class FreeKeyService extends InputMethodService implements KeyboardView.Listener {
    private static final int CAPITALS = InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_FLAG_CAP_WORDS
            | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES;
    private static final int KIND = InputType.TYPE_MASK_CLASS | CAPITALS; // what page and capitals a field gets
    private static final Pattern WEB = Pattern.compile("(?i)(\\bwww|\\bhttps?|\\S@)\\S*\\z"); // up to the cursor
    private static final String SPACED = ".,;:!?…"; // what may get a space after it
    // two taps this close: caps lock on shift, a full stop on space
    private static final int LOCK_MILLIS = 300, PERIOD_MILLIS = 600;

    private Prefs prefs;
    private KeyboardView view;
    private Field field; // null until a field is being edited

    // Field being edited
    private EditorInfo info = new EditorInfo();
    private boolean plain, caps;

    private boolean autoSpaced; // the space before the cursor came from a punctuation mark
    private boolean shift, capsLock;
    private long lastShift, lastSpace;

    // ---------------------------------------------------------------- lifecycle

    @Override public void onCreate() {
        super.onCreate();
        prefs = new Prefs(this);
    }

    @Override public View onCreateInputView() {
        view = new KeyboardView(this, this);
        showPage(Key.PAGE_LETTERS);
        return view;
    }

    @Override public boolean onEvaluateFullscreenMode() { return false; }

    @Override public void onStartInputView(EditorInfo editor, boolean restarting) {
        super.onStartInputView(editor, restarting);
        prefs = new Prefs(this);

        int type = editor.inputType, cls = type & InputType.TYPE_MASK_CLASS,
                variation = type & InputType.TYPE_MASK_VARIATION;
        boolean text = cls == InputType.TYPE_CLASS_TEXT;
        // Moving to another field of a web page restarts the input too.
        boolean sameKind = restarting && ((type ^ info.inputType) & KIND) == 0;
        boolean password = variation == InputType.TYPE_TEXT_VARIATION_PASSWORD
                || variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD;
        boolean address = variation == InputType.TYPE_TEXT_VARIATION_URI
                || variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                || variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS;
        boolean again = editor == info; // hidden and shown in the same field, with the very info of the first time
        info = editor;
        // Asking for no suggestions means a name or a code: it is left as typed.
        boolean prose = text && !password && !address, asIs = (type & InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0;
        plain = prose && !asIs;
        caps = prefs.autocaps && (plain || prose && (type & CAPITALS) != 0);

        boolean numeric = cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE
                || cls == InputType.TYPE_CLASS_DATETIME;
        // The start may arrive after what the app did next, or, once the system has killed the
        // keyboard, tell of long ago.
        boolean fresh = field != null && !again && (!restarting || field.reported == editor.initialSelStart);
        Field old = field;
        field = new Field(getCurrentInputConnection(), editor, fresh);
        if (!sameKind || !field.continues(old)) autoSpaced = false;
        // some apps restart at every key
        if (!sameKind) capsLock = caps && (type & InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS) != 0;
        if (!restarting) view.cancelPresses();
        showPage(sameKind ? view.page : numeric ? Key.PAGE_SYMBOLS : Key.PAGE_LETTERS);
        view.setEnterLabel(enterLabel());
        Window w = getWindow().getWindow();
        boolean light = prefs.theme.equals(Prefs.LIGHT);
        Look.systemBars(w, light);
        // Before Android 8 the navigation icons are always white.
        w.setNavigationBarColor(light && Build.VERSION.SDK_INT < 26 ? 0xFF000000 : prefs.background);
        autoShift();
    }

    private void showPage(int page) {
        view.setPage(page, prefs);
    }

    @Override public void onUpdateSelection(int os, int oe, int ns, int ne, int cs, int ce) {
        super.onUpdateSelection(os, oe, ns, ne, cs, ce);
        if (field == null || !field.moved(os, ns, ne)) return;
        // The user moved the cursor or the app changed the text (e.g. a chat cleared the field after sending).
        autoSpaced = false;
        autoShift();
    }

    // ---------------------------------------------------------------- keys

    @Override public void onKey(Key key) {
        if (field == null) return;
        if (key.code != Key.SHIFT) lastShift = 0;
        switch (key.code) {
            case Key.SHIFT:
                long now = SystemClock.uptimeMillis();
                if (capsLock) shift = capsLock = false;
                else if (now - lastShift < LOCK_MILLIS) capsLock = true;
                else shift = !shift;
                lastShift = now;
                view.setShift(shift, capsLock);
                break;
            case Key.LETTERS:  showPage(Key.PAGE_LETTERS); break;
            case Key.SYMBOLS:  showPage(Key.PAGE_SYMBOLS); break;
            case Key.SYMBOLS2: showPage(Key.PAGE_SYMBOLS2); break;
            case Key.DELETE:   delete(); break;
            case Key.ENTER:    enter(); break;
            case ' ':          space(); break;
            default:
                String s = key.label;
                if (key.isLetter() && (shift || capsLock)) s = s.toUpperCase(Locale.ROOT);
                type(s);
        }
    }

    @Override public void onText(String text) {
        if (field != null) type(text);
    }

    private void type(String s) {
        if (autoSpaced && closes(s) && field.before(1).equals(" ")) {
            field.rewrite(1, s + " "); // "hello, |" + ")" -> "hello,) |"
        } else {
            autoSpaced = spaceFollows(s);
            field.commit(autoSpaced ? s + " " : s);
        }
        autoShift();
    }

    /** Whether {@code s} goes before the space that came by itself. */
    private boolean closes(String s) {
        // the last one opened something: at the start, after a space, a bracket, "l'" or a dash
        if (s.equals("\"")) return field.before(Field.KEEP).matches("(?s)(.*[\\s(\\[{'’/—–-])?\"(?![\\s.,;:!?])[^\"]*");
        return (SPACED + ")]}»”").contains(s);
    }

    /** Only after a letter: not in "3.14", "1,5" or "10:30". */
    private boolean spaceFollows(String s) {
        String b = field.before(1);
        return prefs.spaceAfterPunctuation && plain && SPACED.contains(s) && !b.isEmpty()
                && Character.isLetter(b.charAt(0)) && !initial(s) && spaceNeeded()
                && !WEB.matcher(field.before(Field.KEEP)).find();
    }

    /** Whether {@code s} is the full stop after a single letter: "U.S.", "e.g.", but not "c'è.". */
    private boolean initial(String s) {
        return s.equals(".") && field.before(2).matches("[^\\p{L}'’]?\\p{L}");
    }

    /** Whether a space added here would part two words: not when one, or a comma, is already there. */
    private boolean spaceNeeded() {
        String after = after();
        return after.isEmpty() || after.equals("\n") || Character.isLetterOrDigit(after.charAt(0));
    }

    /** The character after the cursor, or nothing. */
    private String after() {
        InputConnection ic = getCurrentInputConnection();
        CharSequence after = ic == null ? null : ic.getTextAfterCursor(1, 0);
        return after == null ? "" : after.toString();
    }

    private void space() {
        long now = SystemClock.uptimeMillis();
        boolean doubled = now - lastSpace < PERIOD_MILLIS;
        lastSpace = now;
        if (autoSpaced) {
            autoSpaced = false; // it is already there
        } else {
            String b = field.before(2);
            if (doubled && prefs.quickPeriod && plain && b.length() == 2 && Character.isLetterOrDigit(b.charAt(0))
                    && b.charAt(1) == ' ') {
                field.rewrite(1, ". ");
                lastSpace = 0;
            } else {
                field.commit(" ");
            }
        }
        autoShift();
    }

    private void enter() {
        autoSpaced = false;
        InputConnection ic = getCurrentInputConnection();
        if (hasAction() && ic != null) ic.performEditorAction(info.imeOptions & EditorInfo.IME_MASK_ACTION);
        else if (info.inputType == InputType.TYPE_NULL) sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER);
        else field.commit("\n");
        autoShift();
    }

    @Override public void onDeleteWord() {
        if (field == null) return;
        if (info.inputType == InputType.TYPE_NULL) { // its text cannot be read: one char at a time
            deleteOne();
            return;
        }
        String b = field.before(Field.KEEP);
        int i = b.length();
        while (i > 0 && !Character.isLetterOrDigit(b.charAt(i - 1))) i--;
        while (i > 0 && (Character.isLetterOrDigit(b.charAt(i - 1)) || "'’".indexOf(b.charAt(i - 1)) >= 0)) i--;
        if (i < b.length()) field.rewrite(b.length() - i, "");
        autoSpaced = false;
        autoShift();
    }

    private void delete() {
        autoSpaced = false;
        deleteOne();
        autoShift();
    }

    /** The editor knows about selections and how long an emoji is; the older Androids would tell us wrong. */
    private void deleteOne() {
        sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL);
        field.deleted();
    }

    @Override public void onCursor(int direction) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        // At the edges an arrow key would move the focus out of the field. Only what is after the
        // cursor must be asked for.
        CharSequence side = direction < 0 ? field.before(1) : ic.getTextAfterCursor(1, 0);
        if (side != null && side.length() == 0 && info.inputType != InputType.TYPE_NULL) return;
        autoSpaced = false;
        sendDownUpKeyEvents(direction < 0 ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_DPAD_RIGHT);
        field.stepped(direction, side);
        autoShift();
    }

    @Override public void onSwitchKeyboard() {
        getSystemService(InputMethodManager.class).showInputMethodPicker();
    }

    // ---------------------------------------------------------------- helpers

    private void autoShift() {
        if (!capsLock) {
            String b = field.before(Field.KEEP);
            // Many fields forget to ask for capitals: the setting decides. Names ask for more.
            int words = info.inputType & InputType.TYPE_TEXT_FLAG_CAP_WORDS;
            int modes = words != 0 ? words : InputType.TYPE_TEXT_FLAG_CAP_SENTENCES; // both would mean the latter
            shift = caps && TextUtils.getCapsMode(b, b.length(), modes) != 0;
        }
        view.setShift(shift, capsLock);
    }

    private boolean hasAction() {
        int a = info.imeOptions & EditorInfo.IME_MASK_ACTION;
        return a != EditorInfo.IME_ACTION_NONE && a != EditorInfo.IME_ACTION_UNSPECIFIED
                && (info.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) == 0;
    }

    private String enterLabel() {
        if (!hasAction()) return "↵";
        switch (info.imeOptions & EditorInfo.IME_MASK_ACTION) {
            case EditorInfo.IME_ACTION_GO: return getString(R.string.key_go);
            case EditorInfo.IME_ACTION_SEARCH: return getString(R.string.key_search);
            case EditorInfo.IME_ACTION_SEND: return getString(R.string.key_send);
            case EditorInfo.IME_ACTION_NEXT: return getString(R.string.key_next);
            case EditorInfo.IME_ACTION_DONE: return getString(R.string.key_done);
            default: return "↵";
        }
    }
}
