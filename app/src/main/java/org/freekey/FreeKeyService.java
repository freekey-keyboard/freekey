package org.freekey;

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.app.KeyguardManager;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Paint;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.os.SystemClock;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Log;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InlineSuggestionsRequest;
import android.view.inputmethod.InlineSuggestionsResponse;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/** The keyboard: turns keys into text and feeds the language model. */
public final class FreeKeyService extends InputMethodService implements KeyboardView.Listener, Voice.Listener {
    private static final String TAG = "FreeKey"; // never log typed text
    private static final Pattern ADDRESS = Pattern.compile("[./:@]");
    private static final int CAPITALS = InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_FLAG_CAP_WORDS
            | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES;
    private static final int KIND = InputType.TYPE_MASK_CLASS | CAPITALS; // what page and capitals a field gets
    private static final Pattern WEB = Pattern.compile("(?i)(\\bwww|\\bhttps?|\\S@)\\S*\\z"); // up to the cursor
    // what makes a part of something longer of the letters after it: an address, "@name_", "#tag-", "60", "U."
    private static final Pattern GLUE = Pattern.compile("(?i)(\\b(www|https?)|[@#])\\S*\\z|[.\\p{Nd}]\\z");
    private static final String SPACED = ".,;:!?…"; // what may get a space after it
    // two taps this close: caps lock on shift, a full stop on space
    private static final int LOCK_MILLIS = 300, PERIOD_MILLIS = 600;
    // the networks': typing never waits for them
    private static final ExecutorService THINKER = Executors.newSingleThreadExecutor();

    @SuppressLint("StaticFieldLeak") // only until it is destroyed
    static FreeKeyService running;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final TouchModel touch = new TouchModel();
    private Prefs prefs;
    private KeyboardView view;
    private final InlineChips chips = new InlineChips(this);
    private boolean voiceReady;
    private boolean destroyed;
    private Voice voice;
    private String heard = ""; // the phrase being said, as last shown
    private EmojiView emojiView;
    private List<List<List<String>>> emoji = new ArrayList<>(); // see Emojis.parse; empty while loading
    private Map<String, Emojis.Names> emojiNames = new HashMap<>();
    private String offered;    // the emoji in the last cell of the strip, or null
    private String emojiQuery; // the name of the emoji being searched for, as typed so far; null when not searching
    private Field field;      // null until a field is being edited
    private LanguageModel lm; // null while loading; only touched on the main thread

    // Field being edited
    private EditorInfo info = new EditorInfo();
    private boolean plain, predictive, correcting, uri, remember, learning, caps;

    // Word being typed: one touch point per char (null when the char was chosen exactly)
    private final StringBuilder word = new StringBuilder();
    private final List<float[]> touches = new ArrayList<>();
    private List<String> swiped; // the word being typed was drawn: it and its alternatives
    private List<float[]> path;  // and how; null if the keys have moved since
    private String correction;   // what the space bar will insert instead of it, if anything
    private String resumed;      // the word being typed as it was when deleting took it back; null once more is typed
    private String learned;      // the same as it was learned at its end; null if it was not, or once unlearned
    private String asked;        // the word that the strip asks whether to forget, if any
    private boolean joins;       // the correction takes in the last word too
    private boolean locked;      // caps lock was on while typing it

    /**
     * The word before, when only a tap on the space bar separates it from this one: that space may be a mistake. Its
     * touches: the space bar's too.
     */
    private record Last(String typed, String out, String[] prev, List<float[]> touches) { }
    private Last last;

    /** The last autocorrection, reverted by backspace. */
    private record Fix(String typed, String out, String sep, String[] prev, boolean ownCase) { }
    private Fix undo;
    private Fix undone;       // the correction just undone, until settle() tells what the user wanted
    private boolean deleting; // the delete key was used since

    private boolean autoSpaced; // the space before the cursor came with a suggestion or a punctuation mark
    private boolean shift, capsLock;
    private long lastShift, lastSpace;
    private String[] strip = {"", "", ""};

    static String pendingPaste; // chosen in the clipboard history, typed when its field gets the focus back
    private static long pasteTried; // when, if nothing arrived; else 0
    private String pasteInto;
    private long lastClipTime;
    private final ClipboardManager.OnPrimaryClipChangedListener clipListener = this::saveClip;

    /**
     * Saves what the settings changed in {@link UserData#learned}: through the keyboard if it
     * is running, else from here.
     */
    static void save(Context c, LanguageModel m) {
        if (running != null && running.lm == m) running.saveModel();
        else UserData.save(c, m);
    }

    // ---------------------------------------------------------------- lifecycle

    @Override public void onCreate() {
        super.onCreate();
        prefs = new Prefs(this);
        voice = new Voice(this, this);
        running = this;
        followTheFinger();
        loadModel();
        loadEmoji();
        getSystemService(ClipboardManager.class).addPrimaryClipChangedListener(clipListener);
    }

    /**
     * The system squeezes into the window the touches outside it, but the finger that resizes the
     * keyboard runs ahead of its edge.
     */
    private void followTheFinger() {
        Window w = getWindow().getWindow();
        Window.Callback usual = w.getCallback();
        Class<?>[] types = {Window.Callback.class};
        w.setCallback((Window.Callback) Proxy.newProxyInstance(getClassLoader(), types, (p, method, args) -> {
            boolean touch = method.getName().equals("dispatchTouchEvent");
            return touch && view.resizing ? w.superDispatchTouchEvent((MotionEvent) args[0])
                    : call(usual, method, args);
        }));
    }

    private static Object call(Object o, Method m, Object[] args) throws Throwable {
        try { return m.invoke(o, args); } catch (InvocationTargetException e) { throw e.getCause(); }
    }

    @Override public void onDestroy() {
        getSystemService(ClipboardManager.class).removePrimaryClipChangedListener(clipListener);
        running = null;
        destroyed = true;
        voice.release();
        saveModel();
        if (lm != null) lm.thinkOn(THINKER, () -> {});
        super.onDestroy();
    }

    @Override public View onCreateInputView() {
        view = new KeyboardView(this, this, touch);
        emojiView = new EmojiView(this, view, this::onEmoji, this::searchEmoji);
        emojiView.setGroups(emoji);
        FrameLayout both = new FrameLayout(this);
        both.addView(view,
                new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        both.addView(emojiView);
        both.addView(chips.over(view), new FrameLayout.LayoutParams(0, 0));
        showPage(Key.PAGE_LETTERS);
        return both;
    }

    @Override public boolean onEvaluateFullscreenMode() { return false; }

    @Override public void onStartInputView(EditorInfo editor, boolean restarting) {
        super.onStartInputView(editor, restarting);
        reloadPrefs();

        int type = editor.inputType, cls = type & InputType.TYPE_MASK_CLASS,
                variation = type & InputType.TYPE_MASK_VARIATION;
        boolean text = cls == InputType.TYPE_CLASS_TEXT;
        boolean password = password(type);
        // Moving to another field of a web page restarts the input too.
        boolean sameKind = restarting && ((type ^ info.inputType) & KIND) == 0;
        boolean address = text && (variation == InputType.TYPE_TEXT_VARIATION_URI
                || variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                || variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS);
        boolean again = editor == info; // hidden and shown in the same field, with the very info of the first time
        info = editor;
        // Asking for no suggestions means a name or a code: it is left as typed.
        boolean prose = text && !password && !address, asIs = (type & InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0;
        plain = prose && !asIs;
        // The strip stays all the same; address bars ask for none too, and there correcting helps.
        predictive = text && !password;
        uri = text && variation == InputType.TYPE_TEXT_VARIATION_URI;
        correcting = plain || uri;
        boolean remembered = remember;
        remember = prefs.learn && !secret(editor);
        learning = predictive && plain && remember;
        boolean hadCaps = caps;
        caps = prefs.autocaps && (plain || prose && (type & CAPITALS) != 0);

        boolean numeric = cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE
                || cls == InputType.TYPE_CLASS_DATETIME;
        // The start may arrive after what the app did next, or, once the system has killed the
        // keyboard, tell of long ago.
        boolean fresh = field != null && !again && (!restarting || field.reported == editor.initialSelStart);
        dropVoice(); // the new field ends what was shown of a phrase: the next one would write it again
        Field old = field;
        field = new Field(getCurrentInputConnection(), editor, fresh);
        boolean goesOn = sameKind && field.continues(old);
        if (goesOn && predictive) field.adopt(word.length());
        else forget();
        if (!restarting || remember != remembered) emojiQuery = null;
        // some apps restart at every key
        if (!sameKind) capsLock = caps && (type & InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS) != 0;
        if (!restarting) view.cancelPresses();
        if (!sameKind || view.page != Key.PAGE_EMOJI || remember != remembered) // the open panel stays where it is
            showPage(sameKind ? view.page : numeric ? Key.PAGE_SYMBOLS : Key.PAGE_LETTERS);
        // two system calls: not at every key of the apps that restart
        if (!restarting) voiceReady = Voice.installed(this) == Voice.READY;
        view.setVoice(text && !password && voiceReady ? voice.state() : -1);
        view.setTools(false); // after the microphone, which takes room from the chips
        labels();
        Window w = getWindow().getWindow();
        boolean light = prefs.theme.equals(Prefs.LIGHT);
        Look.systemBars(w, light);
        // Before Android 8 the navigation icons are always white.
        w.setNavigationBarColor(light && Build.VERSION.SDK_INT < 26 ? 0xFF000000 : prefs.background);
        if (!goesOn || caps != hadCaps) autoShift(); // or shift, just tapped, would be lost
        refresh();
    }

    private static boolean password(int type) {
        int cls = type & InputType.TYPE_MASK_CLASS, variation = type & InputType.TYPE_MASK_VARIATION;
        return cls == InputType.TYPE_CLASS_TEXT && (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD
                || variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)
                || cls == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD;
    }

    /** A password or incognito: nothing typed or copied here is remembered. */
    private static boolean secret(EditorInfo e) {
        return password(e.inputType) || (e.imeOptions & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0;
    }

    private void showPage(int page) {
        if (page == Key.PAGE_EMOJI) emojiQuery = null;
        view.setPage(page, prefs);
        if (page == Key.PAGE_EMOJI) emojiView.open(prefs, remember);
        else if (emojiQuery == null) emojiView.hide();
        arrangeChips();
    }

    private void reloadPrefs() {
        Prefs old = prefs;
        prefs = new Prefs(this);
        if (prefs.clearStamp != old.clearStamp || !prefs.langs.equals(old.langs)) {
            if (prefs.clearStamp == old.clearStamp) saveModel();
            lm = null;
            loadModel();
        }
        if (prefs.numberRow != old.numberRow || prefs.height != old.height) keysMoved();
    }

    @Override public void onFinishInputView(boolean finishing) {
        super.onFinishInputView(finishing);
        chips.clear();
        dropVoice();
        forget();
        if (emojiQuery != null) {
            emojiQuery = null;
            emojiView.hide(); // or its cursor would blink on
        }
        saveModel();
    }

    // ---------------------------------------------------------------- autofill

    @TargetApi(30)
    @Override public InlineSuggestionsRequest onCreateInlineSuggestionsRequest(Bundle uiExtras) {
        return chips.request();
    }

    @TargetApi(30)
    @Override public boolean onInlineSuggestionsResponse(InlineSuggestionsResponse response) {
        chips.show(response.getInlineSuggestions());
        return true;
    }

    @Override public void onToolsShown() { arrangeChips(); }

    /** The chips lie over the words of the strip: whatever takes the place of the words hides them. */
    private void arrangeChips() {
        chips.arrange(!view.tools() && !view.resizing && view.page != Key.PAGE_EMOJI && emojiQuery == null);
    }

    @Override public void onWindowHidden() {
        super.onWindowHidden();
        voice.release(); // not at every field: the model would load again each time
    }

    @Override public void onUpdateSelection(int os, int oe, int ns, int ne, int cs, int ce) {
        super.onUpdateSelection(os, oe, ns, ne, cs, ce);
        if (field == null) return;
        if (!field.moved(os, ns, ne)) {
            // the next letter starts again from the text; when the input restarts, onStartInputView() decides
            if ((word.length() > 0 || !heard.isEmpty()) && field.dropped(ns, ne, cs) && !field.gone()) {
                dropVoice();
                forget();
                refresh();
            }
            return;
        }
        // The user moved the cursor or the app changed the text (e.g. a chat cleared the field after sending).
        dropVoice();
        forget();
        autoShift();
        refresh();
    }

    private void loadModel() {
        Prefs wanted = prefs;
        UserData.DISK.execute(() -> {
            LanguageModel m = UserData.learned(this, wanted);
            String user = UserData.read(this);
            main.post(() -> {
                // superseded
                if (destroyed || wanted.clearStamp != prefs.clearStamp || !wanted.langs.equals(prefs.langs)) return;
                lm = m;
                m.thinkOn(THINKER, () -> main.post(() -> { if (lm == m && view != null && asked == null) refresh(); }));
                touch.load(user);
                if (view != null) refresh();
            });
        });
    }

    private void loadEmoji() {
        UserData.DISK.execute(() -> {
            try (InputStream raw = getResources().openRawResource(R.raw.emoji);
                 BufferedReader in = new BufferedReader(new InputStreamReader(raw, StandardCharsets.UTF_8))) {
                Map<String, Emojis.Names> names = new HashMap<>();
                List<List<List<String>>> all = Emojis.parse(in, new Paint()::hasGlyph, names);
                main.post(() -> {
                    emoji = all;
                    emojiNames = names;
                    if (emojiView != null) emojiView.setGroups(all);
                });
            } catch (IOException e) {
                Log.e(TAG, "cannot read the emoji", e);
            }
        });
    }

    private void saveModel() {
        // After "clear typing data" the in-memory copy is stale: never write it back.
        if (lm == null || !lm.isDirty() || Prefs.clearStamp(this) != prefs.clearStamp) return;
        String data = lm.snapshot() + touch.snapshot();
        long stamp = prefs.clearStamp;
        LanguageModel m = lm;
        UserData.DISK.execute(() -> UserData.write(this, stamp, data, m));
    }

    // ---------------------------------------------------------------- keys

    @Override public void onKey(Key key, float x, float y) {
        if (field == null || emojiQuery != null && search(key)) return;
        if (voice.state() != Voice.IDLE) {
            if (key.code == Key.DELETE) { voice.cancel(); unsaid(); return; } // the phrase being said is not written
            if (voice.state() == Voice.RECORDING) { voice.stop(); return; } // the key only ends the dictation
            endVoice(); // still being written: the key is typed after what was shown
        }
        if (key.code != Key.SHIFT) lastShift = 0;
        switch (key.code) {
            case Key.SHIFT:
                if (word.length() > 0 && swiped == null) { recase(); return; }
                long now = SystemClock.uptimeMillis();
                if (capsLock) shift = capsLock = false;
                else if (now - lastShift < LOCK_MILLIS) capsLock = true;
                else shift = !shift;
                lastShift = now;
                view.setShift(shift, capsLock);
                refresh();
                return;
            case Key.LETTERS:  showPage(Key.PAGE_LETTERS); return;
            case Key.SYMBOLS:  showPage(Key.PAGE_SYMBOLS); return;
            case Key.SYMBOLS2: showPage(Key.PAGE_SYMBOLS2); return;
            case Key.DELETE:   delete(); break;
            case Key.ENTER:    enter(); break;
            case ' ':          space(new float[]{x, y}); break;
            default:
                String s = key.label;
                if (key.isLetter() && (shift || capsLock)) s = s.toUpperCase(Locale.ROOT);
                type(s, new float[]{x, y});
        }
        refresh();
    }

    @Override public void onText(String text) {
        if (field == null) return;
        endVoice();
        if (emojiQuery != null) {
            emojiQuery += text.toLowerCase(Locale.ROOT);
            refresh();
            return;
        }
        type(text, null);
        refresh();
    }

    /**
     * The search of an emoji by name: "" starts it or clears the query, null goes back to the panel.
     * The letters type the name.
     */
    private void searchEmoji(String query) {
        if (query == null) {
            showPage(Key.PAGE_EMOJI);
            autoShift(); // the search had put it aside
        } else if (emojiQuery == null) {
            emojiQuery = query;
            shift = capsLock = false;
            showPage(Key.PAGE_LETTERS);
            view.setShift(false, false);
            view.setStrip(strip, null); // the letters are no longer those of the app's text
        }
        emojiQuery = query;
        labels();
        refresh();
    }

    /** While an emoji is searched for, space and enter say so: the app's own cursor keeps blinking in its field. */
    private void labels() {
        boolean searching = emojiQuery != null;
        view.setSpaceLabel(searching ? getString(R.string.search_emoji) : null);
        view.setEnterLabel(searching ? getString(R.string.key_done) : enterLabel());
    }

    /** A key while searching an emoji: false if it does what it always does. */
    private boolean search(Key key) {
        switch (key.code) {
            case Key.DELETE:
                if (!emojiQuery.isEmpty())
                    emojiQuery = emojiQuery.substring(0, emojiQuery.offsetByCodePoints(emojiQuery.length(), -1));
                break;
            case Key.ENTER: searchEmoji(null); return true;
            case ' ': emojiQuery += " "; break;
            default:
                if (key.code == Key.SHIFT) return true; // the word being typed in the app is not to change
                if (key.code < 0) return false; // the pages
                emojiQuery += key.label.toLowerCase(Locale.ROOT);
        }
        refresh();
        return true;
    }

    /** Not through {@link #type}: some emoji, like the information sign, count as letters. */
    private void onEmoji(String s) {
        if (field == null) return;
        if (word.length() > 0) commitWord(s, false, null);
        else field.commit(s);
        forget();
        autoShift();
        refresh();
    }

    private void type(String s, float[] point) {
        // a drawn word is complete: a letter or a digit starts another one
        if (swiped != null && Character.isLetterOrDigit(s.charAt(0))) commitWord(" ", false, null);
        // A digit among letters is a slip, a long press or the number row: it stays in the word, to be corrected with
        // it. On the other pages "π" is a symbol like the others.
        boolean letter = Character.isLetter(s.charAt(0)) || word.length() > 0 && Character.isDigit(s.charAt(0));
        if (predictive && letter && view.page == Key.PAGE_LETTERS) {
            settle(true);
            if (word.length() == 0) resume(0);
            takeBack(learned);
            resumed = null;
            word.append(s);
            locked |= capsLock;
            for (int i = 0; i < s.length(); i++) touches.add(point); // "ß" uppercases to two chars
            field.compose(word.toString());
            undo = null;
            autoSpaced = false;
        } else if (word.length() > 0) {
            boolean spaced = spaceFollows(s);
            // in an address a dot ends no word
            commitWord(spaced ? s + " " : s, plain && !initial(s) && ".,!?;:".contains(s), null);
            autoSpaced = spaced;
        } else if (autoSpaced && closes(s) && field.before(1).equals(" ")) {
            // "hello |" + "," -> "hello, |", "ok: |" + ")" -> "ok:) |"
            boolean spaced = plain && !WEB.matcher(field.before(Field.KEEP).trim()).find();
            field.rewrite(1, spaced ? s + " " : s);
            autoSpaced = spaced;
        } else {
            boolean spaced = spaceFollows(s);
            field.commit(spaced ? s + " " : s);
            forget();
            autoSpaced = spaced;
        }
        autoShift();
    }

    /** Whether {@code s} goes before the space that came by itself. */
    private boolean closes(String s) {
        if (!plain) return (SPACED + "@/-_").contains(s);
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

    private void space(float[] point) {
        long now = SystemClock.uptimeMillis();
        boolean doubled = now - lastSpace < PERIOD_MILLIS;
        lastSpace = now;
        if (word.length() > 0) {
            commitWord(" ", true, point);
        } else if (autoSpaced) {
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
            forget();
        }
        autoShift();
    }

    private void enter() {
        // half a word is not corrected: "did|'t"
        if (word.length() > 0 && !after().matches("\\S")) commitWord("", true, null);
        forget();
        InputConnection ic = getCurrentInputConnection();
        if (hasAction() && ic != null) ic.performEditorAction(info.imeOptions & EditorInfo.IME_MASK_ACTION);
        else if (info.inputType == InputType.TYPE_NULL) sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER);
        else field.commit("\n");
        autoShift();
    }

    @Override public void onSwipe(List<float[]> drawing) {
        if (field == null || lm == null || !predictive || emojiQuery != null) return;
        endVoice();
        if (touchesText()) {
            boolean shifted = shift; // by the user: the space must not undo it
            if (word.length() > 0) commitWord(" ", true, null);
            else field.commit(" ");
            autoShift();
            shift |= shifted;
        }
        forget();
        List<String> found = lm.swipe(prev(), touch.trace(drawing), touch.centres());
        if (!found.isEmpty()) {
            List<String> drawn = new ArrayList<>();
            for (String w : found) drawn.add(matchCase(w));
            swiped = drawn;
            path = drawing;
            word.append(drawn.get(0));
            locked = capsLock;
            for (int i = 0; i < word.length(); i++) touches.add(null);
            field.compose(word.toString());
            shift = false;
        }
        view.setShift(shift, capsLock);
        refresh();
    }

    /** True where a new word needs a space before. */
    private boolean touchesText() {
        String b = field.before(1);
        return touches(b) && (plain && !WEB.matcher(field.before(Field.KEEP)).find() || !b.equals(".")); // "www."
    }

    private static boolean touches(String text) {
        String b = text.substring(Math.max(0, text.length() - 1));
        return !b.isEmpty() && !Character.isWhitespace(b.charAt(0)) && "([{«“‘\"'’/@#-–—_".indexOf(b.charAt(0)) < 0;
    }

    @Override public void onDeleteWord() {
        if (field == null) return;
        if (emojiQuery != null) {
            emojiQuery = emojiQuery.replaceFirst("\\S*\\s*$", "");
            refresh();
            return;
        }
        if (info.inputType == InputType.TYPE_NULL) { // its text cannot be read: one char at a time
            deleteOne();
            return;
        }
        deleting = true;
        boolean slip = undone != null; // left as typed, it was not learned yet
        settle(true);
        if (word.length() > 0) {
            takeBack(learned);
            field.compose("");
        } else {
            String b = field.before(Field.KEEP);
            int i = b.length();
            while (i > 0 && !Character.isLetterOrDigit(b.charAt(i - 1)) && !endsEmoji(b.charAt(i - 1))) i--;
            boolean onEmoji = i > 0 && endsEmoji(b.charAt(i - 1)); // one emoji counts as a word
            while (!onEmoji && i > 0
                    && (Character.isLetterOrDigit(b.charAt(i - 1)) || "'’".indexOf(b.charAt(i - 1)) >= 0)) i--;
            if (i < b.length()) field.rewrite(b.length() - i, "");
            if (!slip) takeBack(b.substring(i).replace('’', '\'').replaceAll("[^\\p{L}\\p{N}']+$", ""));
            if (onEmoji) deleteOne();
        }
        forget();
        autoShift();
        refresh();
    }

    private static boolean endsEmoji(char c) {
        return Character.isLowSurrogate(c) || c == '\uFE0F' || c == '\u20E3'
                || Character.getType(c) == Character.OTHER_SYMBOL;
    }

    private void delete() {
        Fix f = undo;
        undo = null;
        deleting = true;
        last = null;
        if (f != null && field.before(f.out.length() + f.sep.length()).equals(f.out + f.sep)) {
            field.rewrite(f.out.length() + f.sep.length(), f.typed + f.sep);
            if (learning) undone = f;
            deleting = false;
            return;
        }
        String gone = field.before(1);
        autoSpaced = false;
        if (swiped != null) {
            field.compose("");
            dropWord();
        } else if (word.length() > 0) {
            takeBack(learned);
            word.setLength(word.length() - 1);
            touches.remove(touches.size() - 1);
            field.compose(word.toString());
        } else if (!predictive || resume(1).isEmpty()) { // in a password shift must not recase what is written
            deleteOne();
        } else if (undone == null && !Character.isDigit(gone.charAt(0))) { // the "mp" of "mp3" was not learned
            learned = apostrophe(gone) ? resumed + "'" : resumed;
            if (Character.isLetter(gone.charAt(0))) takeBack(learned + gone); // the cursor was right after the word
        }
        if (word.length() == 0) autoShift();
    }

    /** What was learned at its end, now that the word changes or goes: a slip repaired by hand is no word. */
    private void takeBack(String w) {
        learned = null;
        if (w != null && !w.isEmpty() && learning && lm != null && !glued()) lm.unlearn(prev(), w);
    }

    /**
     * After an undone correction: the word left as typed is the user's own; one deleted was a slip, and tells nothing.
     * {@code goesOn}: what is being typed changes the word taken back.
     */
    private void settle(boolean goesOn) {
        Fix f = undone;
        undone = null;
        if (f == null || lm == null) return;
        boolean gone = deleting && (goesOn || !word.toString().equals(f.typed));
        if (!apostrophe(f.sep)) { // half a word was not learned
            if (gone) lm.unlearn(f.prev, f.out);
            else lm.refuse(f.prev, f.out, f.typed);
        }
        if (!gone) lm.insist(f.typed, f.out, f.ownCase);
    }

    /**
     * Deletes {@code drop} chars and takes back the word before them: what comes now is not a
     * word of its own. Returns it.
     */
    private String resume(int drop) {
        String back = field.resume(drop);
        word.append(back);
        for (int i = 0; i < back.length(); i++) touches.add(null);
        resumed = back.isEmpty() ? null : back;
        return back;
    }

    /** The editor knows about selections and how long an emoji is; the older Androids would tell us wrong. */
    private void deleteOne() {
        sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL);
        field.deleted();
    }

    @Override public void onCursor(int direction) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null || emojiQuery != null) return;
        // At the edges an arrow key would move the focus out of the field. Only what is after the
        // cursor must be asked for.
        CharSequence side = direction < 0 ? field.before(1) : ic.getTextAfterCursor(1, 0);
        if (side != null && side.length() == 0 && info.inputType != InputType.TYPE_NULL) return;
        endVoice();
        forget();
        sendDownUpKeyEvents(direction < 0 ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_DPAD_RIGHT);
        field.stepped(direction, side);
        autoShift();
        refresh(); // what was suggested was for the place left
    }

    @Override public void onSwitchKeyboard() {
        getSystemService(InputMethodManager.class).showInputMethodPicker();
    }

    /** The text in the clipboard, or null. */
    private CharSequence copied() {
        ClipData clip = getSystemService(ClipboardManager.class).getPrimaryClip();
        return clip == null || clip.getItemCount() == 0 ? null : clip.getItemAt(0).getText();
    }

    @Override public void onTool(int tool) {
        if (tool != KeyboardView.TOOL_VOICE && field != null) endVoice();
        switch (tool) {
            case KeyboardView.TOOL_PASTE:
                InputConnection ic = getCurrentInputConnection();
                if (ic == null) return;
                forget();
                refresh();
                if (info.inputType != InputType.TYPE_NULL) ic.performContextMenuAction(android.R.id.paste);
                else { // a terminal has no menu
                    CharSequence copied = copied();
                    if (copied != null) ic.commitText(copied, 1);
                }
                break;
            case KeyboardView.TOOL_CLIPS:
                pasteInto = name(info);
                open(new Intent(this, ClipsActivity.class).putExtra(ClipsActivity.PASTE, true));
                break;
            case KeyboardView.TOOL_RESIZE:
                view.startResize();
                arrangeChips();
                break;
            case KeyboardView.TOOL_EMOJI:
                showPage(Key.PAGE_EMOJI);
                break;
            case KeyboardView.TOOL_VOICE:
                if (voice.state() == Voice.RECORDING) voice.stop();
                else if (voice.state() == Voice.WRITING) return;
                else if (Voice.installed(this) != Voice.READY) view.setVoice(-1); // removed while the keyboard was open
                else if (!Voice.hearing(this)) Voice.ask(this, false);
                else {
                    forget();
                    voice.start();
                }
                break;
            case KeyboardView.TOOL_THEME:
                open(new Intent(this, SettingsActivity.class).putExtra(SettingsActivity.PAGE, SettingsActivity.LOOK));
                break;
            case KeyboardView.TOOL_SETTINGS:
                open(new Intent(this, SettingsActivity.class));
                break;
        }
    }

    private void open(Intent i) {
        startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
    }

    // ---------------------------------------------------------------- dictation

    @Override public void onVoiceState() {
        if (view == null) return;
        view.setVoice(voice.state());
        refresh();
    }

    /** The phrase being said, so far: underlined in place of the one before, until it is written for good. */
    @Override public void onVoicePart(String text) {
        if (field == null || text.trim().isEmpty()) return;
        heard = text;
        autoSpaced = false;
        field.compose(spoken(text));
    }

    /** A phrase written for good, in place of what was shown of it. Failed or unread, what was shown stays. */
    @Override public void onVoiceText(String text) {
        if (field == null) return;
        if (text == null) Toast.makeText(this, R.string.voice_failed, Toast.LENGTH_SHORT).show();
        String t = spoken(text == null || text.trim().isEmpty() ? heard : text);
        heard = "";
        if (t.isEmpty()) return; // nothing was shown
        boolean spaced = spaceNeeded();
        field.commit(spaced ? t + " " : t);
        forget();
        autoSpaced = spaced;
        autoShift();
    }

    /** Takes away what was shown of a phrase that will not be written. */
    private void unsaid() {
        if (heard.isEmpty()) return; // composing nothing would delete the selected text
        heard = "";
        field.compose("");
        field.finish();
    }

    /** The user has moved on while a phrase is shown: it stays as shown, and nothing more is written. */
    private void endVoice() {
        if (voice.state() == Voice.IDLE) return;
        voice.cancel();
        onVoiceText(heard);
    }

    /** The field has gone or the app has finished the shown phrase itself: nothing more is written. */
    private void dropVoice() {
        voice.cancel();
        heard = "";
    }

    /** Written like a suggestion: spaced from the text before, lowercase where no sentence starts. */
    private String spoken(String text) {
        String t = text.trim(), before = field.beforeWord();
        if (t.isEmpty()) return "";
        // known limit: a name said first mid-sentence loses its capital; the language model's
        // casing could tell names apart.
        if (caps && !capsLock && !sentenceStart(touches(before) ? before + " " : before) && t.length() > 1
                && Character.isUpperCase(t.charAt(0))
                && !Character.isUpperCase(t.charAt(1)))
            t = t.substring(0, 1).toLowerCase(Locale.getDefault()) + t.substring(1);
        return (touches(before) ? " " : "") + t;
    }

    // ---------------------------------------------------------------- clipboard history

    private static String name(EditorInfo e) { return e.packageName + "/" + e.fieldId; }

    @Override public void onStartInput(EditorInfo editor, boolean restarting) {
        super.onStartInput(editor, restarting);
        if (pendingPaste == null) return;
        // On the way back nothing may have the focus for a moment; a terminal has no type either.
        if (editor.inputType == InputType.TYPE_NULL && !name(editor).equals(pasteInto)) return;
        InputConnection ic = getCurrentInputConnection();
        // Only where the user asked for it: in any other field the text is dropped.
        if (ic != null && name(editor).equals(pasteInto)
                && (pasteTried == 0 || SystemClock.uptimeMillis() - pasteTried < 1000)) {
            ic.commitText(pendingPaste, 1);
            // Android 17 starts the field twice: nothing arrives through the first connection, and it answers nothing.
            if (ic.getTextBeforeCursor(1, 0) == null && pasteTried == 0) {
                pasteTried = SystemClock.uptimeMillis();
                return;
            }
        }
        pendingPaste = null;
        pasteTried = 0;
    }

    private void saveClip() {
        if (!Prefs.clips(this) || !getSystemService(KeyguardManager.class).isDeviceSecure()) return;
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        ClipDescription about = clipboard.getPrimaryClipDescription();
        if (about == null) return;
        if (Build.VERSION.SDK_INT >= 26) { // Android announces the same copy again once it has classified the text
            long time = about.getTimestamp();
            if (time == lastClipTime) return;
            lastClipTime = time;
        }
        // after the time is noted: the second announcement may find another field
        EditorInfo e = getCurrentInputEditorInfo();
        if (e != null && secret(e)) return;
        PersistableBundle extras = about.getExtras();
        // ClipDescription.EXTRA_IS_SENSITIVE
        if (extras != null && extras.getBoolean("android.content.extra.IS_SENSITIVE")) return;
        CharSequence s = copied();
        if (s == null || s.toString().trim().isEmpty() || s.length() > ClipStore.MAX_LENGTH) return;
        String text = s.toString();
        UserData.DISK.execute(() -> {
            try {
                ClipStore.add(this, text);
            } catch (GeneralSecurityException | IOException | RuntimeException x) { // the key store throws both kinds
                Log.e(TAG, "cannot save the clipboard history", x);
            }
        });
    }

    @Override public void onResized() {
        reloadPrefs();
        view.setPage(view.page, prefs);
        arrangeChips();
        keysMoved();
        refresh();
    }

    /** The touches mean nothing any more: what was typed is taken as it is. */
    private void keysMoved() {
        Collections.fill(touches, null);
        path = null;
        last = null;
    }

    // ---------------------------------------------------------------- suggestions

    @Override public void onSuggestion(int index, boolean longPress) {
        if (voice.state() != Voice.IDLE) { voice.stop(); return; } // the strip only says what is going on
        String s = strip[index];
        if (field == null || lm == null || s.isEmpty()) return;
        if (index == 2 && offered != null) {
            if (!longPress) takeOffered();
            return;
        }
        if (longPress && asked == null) {
            if (s.contains(" ")) return; // two words: which one to forget?
            asked = s;
            offered = null;
            strip = new String[]{getString(R.string.cancel), getString(R.string.forget_ask, s),
                    getString(R.string.delete)};
            view.setStrip(strip, null);
            // the question takes the strip's place: easy to miss
            if (prefs.vibrate) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            return;
        }
        if (asked != null) {
            if (index == 2) {
                lm.remove(asked);
                Toast.makeText(this, getString(R.string.forgotten, asked), Toast.LENGTH_SHORT).show();
            }
            refresh();
            return;
        }
        settle(!s.equals(word.toString()));
        boolean spaced = correcting && spaceNeeded(); // a name or an e-mail address would not want it
        if (joins && s.equals(correction)) {
            commitWord(spaced ? " " : "", true, null);
        } else {
            if (learning && !glued() && !s.equals(resumed)) {
                takeBack(learned);
                String[] prev = prev();
                String typed = word.toString();
                if (correction != null && s.equals(typed)) {
                    lm.insist(typed, correction, ownCase(field.beforeWord()));
                    lm.learn(prev, s); // twice, as after an undone correction
                } else if (swiped == null) {
                    lm.wrote(typed, s, ownCase(field.beforeWord()));
                }
                if (path != null) touch.learnDrawn(s, path);
                lm.learn(prev, s);
            }
            // replaces the word being typed, if any
            field.commit((word.length() == 0 && touchesText() ? " " : "") + s + (spaced ? " " : ""));
        }
        forget();
        autoSpaced = spaced;
        autoShift();
        refresh();
    }

    /** The suggested emoji takes the place of the word being typed, like any suggestion, or follows the one before. */
    private void takeOffered() {
        settle(true);
        takeBack(learned);
        boolean spaced = spaceNeeded();
        field.commit(offered + (spaced ? " " : ""));
        if (remember) Prefs.saveEmoji(this, Prefs.RECENT_EMOJI,
                Emojis.use(Prefs.emoji(this, Prefs.RECENT_EMOJI), offered));
        forget();
        autoSpaced = spaced;
        autoShift();
        refresh();
    }

    /** The emoji for the word being typed, or for the one just before the cursor; null if it has none. */
    private String emojiToOffer() {
        if (!prefs.emojiSuggestions || !plain || glued() || joins) return null; // joins: it would leave half a word
        String w = correction != null ? correction : word.toString();
        if (w.isEmpty()) {
            String before = field.beforeWord();
            int end = before.length() - 1;
            if (end < 1 || before.charAt(end) != ' ' || !Character.isLetter(before.charAt(end - 1))) return null;
            w = Text.context(before)[2];
        }
        if (w == null || w.length() < 2 || lm.veryCommon(w)) return null; // "the" names one too, but nobody means it
        List<String> recent = remember ? Prefs.emoji(this, Prefs.RECENT_EMOJI) : Collections.emptyList();
        List<String> e = Emojis.called(emoji, emojiNames, w, recent);
        return e == null ? null : Emojis.shown(e, Prefs.emoji(this, Prefs.EMOJI_TONES));
    }

    /**
     * Ends the current word, corrected when allowed, followed by {@code sep}. {@code space}: where the
     * space bar was tapped, or null.
     */
    private void commitWord(String sep, boolean mayCorrect, float[] space) {
        settle(false);
        boolean apostrophe = apostrophe(sep);
        boolean glued = glued() || !sep.isEmpty() && Character.isDigit(sep.charAt(0)); // or the "mp" of "mp3"
        if (apostrophe && lm != null && lm.capitalized(word.toString(), correction)) mayCorrect = true;
        boolean join = mayCorrect && joins;
        String typed = join ? last.out + " " + word : word.toString();
        if (!typed.equals(resumed)) takeBack(learned); // shift has changed its capitals
        String out = mayCorrect && correction != null ? correction : typed;
        String[] prev = join ? last.prev : prev();
        String before = field.beforeWord();
        if (join) before = before.substring(0, before.length() - last.out.length() - 1);
        boolean ownCase = ownCase(before);
        if (join) {
            field.finish();
            field.rewrite(typed.length(), out + sep);
        } else {
            field.commit(out + sep);
        }
        // taken back and left as it was: already learned
        if (learning && lm != null && !glued && !typed.equals(resumed)) {
            if (join) {
                lm.unlearn(prev, last.out);
                if (!last.out.equals(last.typed) && Text.lower(out).startsWith(Text.lower(last.typed) + " "))
                    lm.wrote(last.typed, last.typed, ownCase); // right as it was typed: no slip to remember
            } else {
                touch.learn(out, touches);
            }
            if (path != null) touch.learnDrawn(out, path);
            // a correction shown but not applied has been judged by nobody
            if (mayCorrect || correction == null) lm.wrote(typed, out, ownCase);
            lm.learn(prev, apostrophe ? out + "'" : out); // the word is "l'", not "l"
        }
        undo = out.equals(typed) ? null : new Fix(typed, out, sep, prev, ownCase);
        last = null;
        if (space != null && swiped == null && !join && !glued && !deliberate(ownCase)) {
            List<float[]> all = new ArrayList<>(touches);
            all.add(space);
            last = new Last(typed, out, prev, all);
        }
        dropWord();
    }

    /** Recomputes the strip, the pending correction and the next-letter odds behind the hitboxes. */
    private void refresh() {
        List<String> best = new ArrayList<>();
        Map<Character, Double> next = null;
        correction = null;
        joins = false;
        asked = null;
        offered = null;
        if (emojiQuery != null) {
            List<String> shown = new ArrayList<>(), tones = Prefs.emoji(this, Prefs.EMOJI_TONES);
            List<String> recent = remember ? Prefs.emoji(this, Prefs.RECENT_EMOJI) : Collections.emptyList();
            if (emojiQuery.trim().isEmpty()) shown.addAll(recent);
            else {
                List<List<String>> found = Emojis.find(emoji, emojiNames, emojiQuery, recent);
                for (List<String> e : found) shown.add(Emojis.shown(e, tones));
            }
            emojiView.search(emojiQuery, shown);
            view.swipe = false;
            return;
        }
        if (predictive && lm != null) {
            String[] prev = prev();
            if (swiped != null) {
                best = swiped;
            } else if (word.length() == 0) {
                for (String w : lm.predictNext(prev, 3)) best.add(matchCase(w));
            } else {
                LanguageModel.Result r = lm.suggest(prev, word.toString(), touches, touch);
                // a word taken back was already judged: only a new letter changes it
                if (prefs.autocorrect && correctsHere() && !deliberate(ownCase(field.beforeWord()))
                        && resumed == null) {
                    String auto = r.autocorrect == null ? null : matchCase(r.autocorrect);
                    correction = both(auto == null ? word.toString() : auto);
                    joins = correction != null;
                    if (!joins) correction = auto;
                }
                if (correction != null) best.add(correction);
                if (!word.toString().equals(correction)) best.add(word.toString()); // "I" is the correction of "I"
                for (String w : r.ranked) if (correction == null || !w.equals(r.autocorrect)) best.add(matchCase(w));
            }
            if (swiped == null) next = lm.nextChar(prev, word.toString());
            if (prefs.suggestions) offered = emojiToOffer();
        }
        strip = new String[]{"", "", ""};
        int[] order = {1, 0, 2}; // the best in the middle: it is what the space bar will insert
        for (int i = 0; prefs.suggestions && i < Math.min(3, best.size()); i++) strip[order[i]] = best.get(i);
        if (offered != null) strip[2] = offered;
        if (voice.state() != Voice.IDLE) {
            strip = new String[]{"",
                    getString(voice.state() == Voice.RECORDING ? R.string.voice_listening : R.string.voice_writing),
                    ""};
            next = null;
        }
        view.swipe = predictive && lm != null && prefs.swipe;
        view.setStrip(strip, next);
    }

    /** Whether the letters being typed are no word, but a part of something longer. */
    private boolean glued() { return GLUE.matcher(field.beforeWord()).find(); }

    /** Whether the letters say that the word is meant as it is: "URL", "vitamin D", "www". */
    private boolean deliberate(boolean ownCase) {
        String w = word.toString(), low = Text.lower(w);
        boolean everyLetter = (info.inputType & InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS) != 0; // the field's choice
        boolean capitals = !everyLetter
                && (w.length() > 1 ? w.equals(w.toUpperCase(Locale.ROOT)) : ownCase && !w.equals(low));
        // a digit is a slip only well inside a word: not in "co2", "h2o" or "web3"
        return capitals || low.matches("(.)\\1{2,}") || low.matches(".*\\d.*") && !low.matches("\\D{2,}\\d\\D{2,}");
    }

    private static boolean apostrophe(String s) { return s.equals("'") || s.equals("’"); }

    /** An address bar takes searches too: their words are corrected, an address is not. */
    private boolean correctsHere() {
        return correcting && !glued() && !(uri && ADDRESS.matcher(field.before(Field.KEEP)).find());
    }

    /**
     * The last two words as one if the space between them was a slip, or with the first one corrected in the light of
     * {@code now}, the second; null otherwise.
     */
    private String both(String now) {
        if (last == null) return null;
        String apart = last.out + " " + word;
        if (!field.before(apart.length()).equals(apart)) return null;
        List<float[]> both = new ArrayList<>(last.touches);
        both.addAll(touches);
        String one = lm.join(last.prev, last.typed + " " + word, both, touch);
        boolean upper = Character.isUpperCase(last.typed.charAt(0));
        if (one != null) return withCase(one, upper);
        if (last.out.contains(" ")) return null;
        String first = withCase(lm.again(last.prev, last.typed, last.touches, touch, now.split(" ")[0]), upper);
        return first.equalsIgnoreCase(last.out) ? null : first + " " + now;
    }

    // ---------------------------------------------------------------- helpers

    /** The words before the one being typed. */
    private String[] prev() {
        String before = field.beforeWord();
        if (lm != null) lm.history(before);
        return Text.context(before);
    }

    /** Forgets the word being typed; its text stays. */
    private void dropWord() {
        if (field != null) field.finish();
        word.setLength(0);
        touches.clear();
        swiped = null;
        path = null;
        correction = null;
        joins = false;
        locked = false;
        resumed = learned = null;
    }

    /** Forgets also what was typed before it: what follows has nothing to do with that. */
    private void forget() {
        settle(false);
        dropWord();
        last = null;
        undo = null;
        autoSpaced = false;
    }

    /** Shift on a word being typed turns it Capitalized, then ALL CAPITALS, as the letters after it, then lowercase. */
    private void recase() {
        boolean all = !capsLock && Character.isUpperCase(word.charAt(0)), first = !capsLock && !all;
        for (int i = 0; i < word.length(); i++) { // one char for one char: each keeps its touch
            char c = word.charAt(i);
            word.setCharAt(i, all || first && i == 0 ? Character.toUpperCase(c) : Character.toLowerCase(c));
        }
        shift = capsLock = locked = all;
        lastShift = 0;
        field.compose(word.toString());
        view.setShift(shift, capsLock);
        refresh();
    }

    private void autoShift() {
        if (!capsLock) {
            shift = caps && sentenceStart(field.before(Field.KEEP));
        }
        view.setShift(shift, capsLock);
    }

    /** Whether the next letter starts a sentence, or a word in a field of names. */
    private boolean sentenceStart(String text) {
        // Many fields forget to ask for capitals: the setting decides. Names ask for more.
        int words = info.inputType & InputType.TYPE_TEXT_FLAG_CAP_WORDS;
        int modes = words != 0 ? words : InputType.TYPE_TEXT_FLAG_CAP_SENTENCES; // both would mean the latter
        return TextUtils.getCapsMode(text, text.length(), modes) != 0;
    }

    /**
     * Whether the capitals of the word after {@code before} are the user's choice, not due to its place or caps lock.
     */
    private boolean ownCase(String before) {
        return !locked && !sentenceStart(before);
    }

    /** Gives a dictionary word the capitalisation of what is being typed. */
    private String matchCase(String w) {
        return withCase(w, word.length() == 0 ? shift : Character.isUpperCase(word.charAt(0)));
    }

    private String withCase(String w, boolean upper) {
        if (capsLock) return w.toUpperCase(Locale.ROOT);
        return upper ? w.substring(0, 1).toUpperCase(Locale.ROOT) + w.substring(1) : w;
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
