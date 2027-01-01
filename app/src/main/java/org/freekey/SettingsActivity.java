package org.freekey;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import android.app.Dialog;
import android.app.KeyguardManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The menus: a short home and its pages, drawn by {@link Kit}. */
public final class SettingsActivity extends MenuActivity {
    static final String PAGE = "page";
    static final int HOME = 0, LOOK = 1, TYPING = 2, HITBOX = 3, DATA = 4, SIZE = 5, WORDS = 6, VOICE = 7, BACKUP = 8;
    private static final int EXPORT = UNLOCK + 1, IMPORT = UNLOCK + 2;

    private static final int TO_ENABLE = 0, TO_CHOOSE = 1, IN_USE = 2;

    // Stored values, in the order of their names in the resource arrays.
    private static final String[] THEMES = {Prefs.AUTO, Prefs.LIGHT, Prefs.AMOLED, Prefs.GRAY, Prefs.VIOLET};
    private static final int[] ACCENTS =
            {Prefs.DEFAULT_ACCENT, 0xFF9B80F2, 0xFF2A9D8F, 0xFF4F9E4A, 0xFFC28A1E, 0xFFE8685F, 0xFFD868A6};
    private static final String[] LONG_PRESS = {"250", "350", "500"};
    private static final String[] HITBOXES = {"0", "40", "70", "100", "130"};
    private static final String[] LANGS = {"it", "en", "it,en"};

    private static final int MAX_FILE = 16 << 20; // a backup is a few MB at most

    private int page;
    private KeyboardView preview;
    private int activation; // as shown on the home page
    private boolean unlocked; // the personal dictionary, until the menus are left
    private EditText trial; // while open: kept across rebuilds, so the keyboard shows each change as it is made

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        // the trial field stays above the keyboard
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        int wanted = state != null ? state.getInt(PAGE) : getIntent().getIntExtra(PAGE, HOME);
        page = wanted >= HOME && wanted <= BACKUP ? wanted : HOME; // any app can send the intent
        unlocked = state != null && state.getBoolean("unlocked");
        build();
        if (page == WORDS && !unlocked && state == null) askUnlock();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt(PAGE, page);
        state.putBoolean("unlocked", unlocked && isChangingConfigurations()); // drawn again, not brought back later
    }

    /** Left, even for a moment, the dictionary asks for the screen lock again. */
    @Override protected void onStop() {
        super.onStop();
        if (!unlocked || isChangingConfigurations()) return;
        if (!getSystemService(KeyguardManager.class).isDeviceSecure()) return; // nothing to ask, as in askUnlock()
        unlocked = false;
        if (page != WORDS) return;
        if (asking != null) asking.dismiss(); // it names a word
        build();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK) return;
        if (request == EXPORT && data != null) new BackupDialog(this, data.getData(), null).show();
        else if (request == IMPORT && data != null) readBackup(data.getData());
        else if (request == UNLOCK && page == BACKUP) pickBackup(Intent.ACTION_CREATE_DOCUMENT, EXPORT);
        else if (request == UNLOCK) {
            unlocked = true;
            if (page == WORDS) build();
        }
    }

    /** The clipboard history may have been turned on or off. */
    @Override protected void onRestart() {
        super.onRestart();
        if (page == HOME) build();
    }

    /** A turned screen keeps the open dialog, and with it the password being typed and the file it is for. */
    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        build();
    }

    /** Covers both coming back from the system settings and closing the keyboard picker, which is only a dialog. */
    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused && page == HOME && activation != activation()) build();
        // Back from FreeKey Dictation's question for the microphone, or from removing it.
        if (focused && page == VOICE) {
            if (Voice.installed(this) != Voice.READY) page = HOME;
            build();
        }
    }

    @SuppressWarnings("deprecation") // the replacement needs Android 13
    @Override public void onBackPressed() {
        if (page == HOME) super.onBackPressed();
        else open(parent());
    }

    private int parent() { return page == SIZE ? LOOK : HOME; }

    private void open(int newPage) {
        page = newPage;
        scroll = null;
        build();
        if (page == WORDS && !unlocked) askUnlock();
    }

    /** A phone without a screen lock has nothing to ask. */
    private void askUnlock() {
        unlocked = !unlock(title(WORDS), getString(R.string.words_unlock_reason));
        if (unlocked) build();
    }

    // ---------------------------------------------------------------- pages

    @Override String title() { return title(page); }
    @Override Runnable back() { return page == HOME ? null : () -> open(parent()); }

    private String title(int page) { return names(R.array.pages)[page]; }

    @Override void content(LinearLayout root) {
        preview = null;
        int secret = WindowManager.LayoutParams.FLAG_SECURE; // no screenshots
        getWindow().setFlags(page == WORDS ? secret : 0, secret);
        switch (page) {
            case LOOK:   look(); break;
            case TYPING: typing(); break;
            case HITBOX: hitbox(); break;
            case DATA:   data(); break;
            case BACKUP: backup(); break;
            case SIZE:   size(root); break;
            case VOICE:  if (Voice.installed(this) == Voice.READY) voicePage(); break; // any app can ask for this page
            case WORDS:
                if (unlocked) words(root);
                else message(R.string.words_locked, getString(R.string.locked_help), R.string.unlock, this::askUnlock);
                break;
            default:     home();
        }
        if (page != SIZE && page != WORDS) trial(root);
    }

    /** A button in the corner that opens a field at the bottom, to try the real keyboard while changing it. */
    private void trial(LinearLayout root) {
        InputMethodManager ime = getSystemService(InputMethodManager.class);
        if (trial == null) {
            ImageView b = kit.icon(stage, R.drawable.ic_typing, 56, 24, Look.on(kit.look.accent));
            b.setBackground(kit.shape(kit.look.accent, 28));
            b.setContentDescription(getString(R.string.try_keyboard));
            // the end of the page stays clear of it
            box.setPaddingRelative(kit.dp(16), kit.dp(12), kit.dp(16), kit.dp(88));
            FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(kit.dp(56), kit.dp(56),
                    Gravity.BOTTOM | Gravity.END);
            p.setMargins(0, 0, kit.dp(20), kit.dp(20));
            b.setLayoutParams(p);
            kit.tap(b, 28, () -> {
                trial = new EditText(this);
                trial.setHint(R.string.try_keyboard);
                trial.setTextSize(18);
                trial.setMinHeight(kit.dp(52));
                trial.setPadding(kit.dp(16), 0, kit.dp(16), 0);
                build();
            });
            return;
        }
        if (trial.getParent() != null) ((ViewGroup) trial.getParent()).removeView(trial);
        trial.setTextColor(kit.look.text); // the theme may have changed
        trial.setHintTextColor(kit.look.sub);
        trial.setBackground(kit.shape(kit.look.faint, 18));
        LinearLayout bar = kit.flow(root, false, 8, 8, 8, 16);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.addView(trial, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1));
        View close = kit.icon(bar, R.drawable.ic_close, 48, 24, kit.look.text);
        close.setContentDescription(getString(R.string.close));
        kit.tap(close, 24, () -> {
            ime.hideSoftInputFromWindow(trial.getWindowToken(), 0);
            trial = null;
            build();
        });
        trial.requestFocus();
        EditText t = trial;
        t.post(() -> ime.showSoftInput(t, 0));
    }

    private void home() {
        activation = activation();
        if (activation == IN_USE)
            kit.chevron(kit.step(kit.card(box), null, R.string.in_use, R.string.tap_to_switch, this::pickKeyboard));
        else activationSteps(activation == TO_CHOOSE);

        int accent = accentIndex();
        String color = accent == ACCENTS.length ? hex(prefs.accent)
                : names(R.array.accents)[accent].toLowerCase(Locale.ROOT);
        kit.label(box, R.string.looks);
        link(kit.card(box), R.drawable.ic_look, LOOK, getString(R.string.looks_summary,
                names(R.array.themes)[index(THEMES, prefs.chosenTheme)], color, percent(prefs.height)));

        kit.label(box, R.string.types);
        LinearLayout c = kit.card(box);
        link(c, R.drawable.ic_typing, TYPING,
                getString(R.string.types_summary, yes(prefs.suggestions), yes(prefs.autocorrect)));
        link(c, R.drawable.ic_hitbox, HITBOX, names(R.array.hitbox)[hitboxIndex()]);

        kit.label(box, R.string.dictation);
        voice(kit.card(box));

        kit.label(box, R.string.your_data);
        c = kit.card(box);
        link(c, R.drawable.ic_privacy, DATA,
                getString(R.string.data_summary, names(R.array.languages)[index(LANGS, prefs.langs)],
                        yes(prefs.learn)));
        link(c, R.drawable.ic_words, WORDS, getString(R.string.words_summary));
        link(c, R.drawable.ic_backup, BACKUP, getString(R.string.backup_summary));
        kit.link(c, R.drawable.ic_clips, getString(R.string.clipboard),
                getString(Prefs.clips(this) ? R.string.clips_on : R.string.clips_off),
                () -> startActivity(new Intent(this, ClipsActivity.class)));
        kit.row(c, R.drawable.ic_info, getString(R.string.app_name) + " " + version() + " · GPL-3.0",
                getString(R.string.about), kit.look.text, null);
    }

    /** FreeKey Dictation: to download, to set up, to remove. Its page asks for the microphone and shows its credits. */
    private void voice(LinearLayout c) {
        int state = Voice.installed(this);
        if (state == Voice.MISSING) {
            kit.link(c, R.drawable.ic_mic, getString(R.string.voice_name), getString(R.string.voice_get), () -> {
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(Voice.DOWNLOAD))); }
                catch (ActivityNotFoundException ignored) { } // no browser
            });
            return;
        }
        if (state == Voice.READY) {
            kit.link(c, R.drawable.ic_mic, getString(R.string.voice_name),
                    getString(Voice.hearing(this) ? R.string.voice_ready : R.string.voice_allow), () -> open(VOICE));
            return;
        }
        kit.row(c, R.drawable.ic_mic, getString(R.string.voice_name), getString(R.string.voice_foreign), kit.look.bad,
                null);
        // An app signed by another key is not asked to remove itself: the system's page for it does.
        kit.row(c, R.drawable.ic_trash, getString(R.string.voice_uninstall), null, kit.look.bad,
                () -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + Voice.PACKAGE))));
    }

    /** FreeKey Dictation draws nothing: its microphone, its licences and its removal are here. */
    private void voicePage() {
        boolean hearing = Voice.hearing(this);
        LinearLayout c = kit.card(box);
        kit.row(c, R.drawable.ic_mic, getString(R.string.voice_name),
                getString(hearing ? R.string.voice_ready : R.string.voice_allow),
                kit.look.text, hearing ? null : () -> Voice.ask(this, false));
        kit.row(c, R.drawable.ic_trash, getString(R.string.voice_uninstall), null, kit.look.bad,
                () -> Voice.ask(this, true));
        kit.label(box, R.string.licences);
        c = kit.card(box);
        kit.note(c, R.string.voice_licences);
        // Names and texts come from FreeKey Dictation, which ships them: the keyboard holds none.
        for (String line : voiceAsset("credits.txt").split("\n")) {
            String[] part = line.split("\t");
            if (part.length == 2) kit.link(c, 0, part[0], null, () -> licence(part[0], voiceAsset(part[1] + ".txt")));
        }
    }

    private void licence(String name, String text) {
        Dialog d = dialog(R.string.licences);
        LinearLayout sheet = d.findViewById(android.R.id.custom);
        kit.text(sheet, name, 16, kit.look.text, true);
        ScrollView scroll = new ScrollView(this);
        kit.text(kit.flow(scroll, true, 8, 0, 8, 0), text, 12, kit.look.sub, false);
        // less on a turned screen
        sheet.addView(scroll,
                new LinearLayout.LayoutParams(MATCH_PARENT, getResources().getDisplayMetrics().heightPixels / 2, 1));
        d.show();
    }

    private String voiceAsset(String name) {
        try (InputStream in = createPackageContext(Voice.PACKAGE, 0).getAssets().open("licenses/" + name)) {
            return new String(read(in), StandardCharsets.UTF_8);
        } catch (IOException | PackageManager.NameNotFoundException e) {
            return ""; // removed meanwhile
        }
    }

    private void activationSteps(boolean enabled) {
        Look look = kit.look;
        LinearLayout c = kit.card(box);
        GradientDrawable d = kit.shape(look.card, 24);
        d.setStroke(kit.dp(2), look.accent);
        c.setBackground(d);
        TextView t = kit.text(kit.flow(c, true, 14, 20, 2, 20), getString(R.string.activate), 20, look.text, true);
        if (Build.VERSION.SDK_INT >= 28) t.setAccessibilityHeading(true);
        kit.chevron(kit.step(c, enabled ? null : "1", R.string.step_enable, R.string.step_enable_where,
                this::enableKeyboard));
        kit.step(c, "2", R.string.step_choose, 0, enabled ? this::pickKeyboard : null);
        kit.pill(kit.flow(c, true, 4, 16, 12, 16), enabled ? R.string.choose_keyboard : R.string.enable_in_settings,
                look.accent, Look.on(look.accent), 52, enabled ? this::pickKeyboard : this::enableKeyboard);
    }

    /** A row that opens another page. */
    private LinearLayout link(ViewGroup card, int icon, int page, String summary) {
        return kit.link(card, icon, title(page), summary, () -> open(page));
    }

    private void look() {
        LinearLayout c = kit.card(box);
        c.setPadding(kit.dp(8), kit.dp(8), kit.dp(8), kit.dp(8));
        addPreview(c);
        preview.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), kit.dp(16));
            }
        });
        preview.setClipToOutline(true);
        ScrollView s = scroll;
        // Keep the control under the finger still when the preview above it grows or shrinks.
        preview.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int grown = (b - t) - (ob - ot);
            if (ob > ot && grown != 0) s.post(() -> s.scrollBy(0, grown));
        });

        kit.label(box, R.string.colors);
        c = kit.card(box);
        kit.heading(c, R.string.theme);
        kit.tiles(c, names(R.array.themes), 5, index(THEMES, prefs.chosenTheme),
                i -> new ThemePicture(this, kit, THEMES[i], prefs.accent), i -> choose(Prefs.THEME, THEMES[i]));
        kit.heading(c, R.string.accent);
        kit.tiles(c, names(R.array.accents), 4, accentIndex(), this::swatch, i -> {
            if (i == ACCENTS.length) askAccent();
            else choose(Prefs.ACCENT, hex(ACCENTS[i]));
        });

        kit.label(box, R.string.keys);
        c = kit.card(box);
        link(c, 0, SIZE, getString(R.string.size_summary, percent(prefs.height), percent(1 - prefs.left - prefs.right)))
                .setAccessibilityDelegate(heightActions);
        flag(c, Prefs.NUMBER_ROW, R.string.number_row, 0, prefs.numberRow);
        kit.heading(c, R.string.numbers);
        kit.tiles(c, names(R.array.numbers), 3, prefs.numbers, null, i -> choose(Prefs.NUMBERS, String.valueOf(i)));
        flag(c, Prefs.ALT_HINTS, R.string.alt_hints, 0, prefs.altHints);
        flag(c, Prefs.LARGE_TEXT, R.string.large_text, 0, prefs.largeText);
        flag(c, Prefs.POPUP, R.string.popup, 0, prefs.popup);
    }

    /** Resizing means dragging, so screen readers get the height as two actions on the row instead. */
    private final View.AccessibilityDelegate heightActions = new View.AccessibilityDelegate() {
        @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(host, info);
            info.addAction(new AccessibilityNodeInfo.AccessibilityAction(android.R.id.button1,
                    getString(R.string.taller)));
            info.addAction(new AccessibilityNodeInfo.AccessibilityAction(android.R.id.button2,
                    getString(R.string.shorter)));
        }

        @Override public boolean performAccessibilityAction(View host, int action, Bundle args) {
            if (action != android.R.id.button1 && action != android.R.id.button2)
                return super.performAccessibilityAction(host, action, args);
            float h = prefs.height + (action == android.R.id.button1 ? 0.1f : -0.1f);
            Prefs.saveSize(SettingsActivity.this, Math.max(Prefs.MIN_HEIGHT, Math.min(Prefs.MAX_HEIGHT, h)),
                    prefs.left, prefs.right, prefs.lift);
            build();
            getWindow().getDecorView().announceForAccessibility(getString(R.string.height, percent(prefs.height)));
            return true;
        }
    };

    /** The keyboard at its real size, at the bottom of the screen, ready to be dragged. */
    private void size(LinearLayout root) {
        kit.note(kit.card(box), R.string.size_help);
        addPreview(root);
        preview.startResize();
    }

    private void typing() {
        kit.label(box, R.string.while_typing);
        LinearLayout c = kit.card(box);
        flag(c, Prefs.SUGGESTIONS, R.string.suggestions, 0, prefs.suggestions);
        flag(c, Prefs.EMOJI_SUGGESTIONS, R.string.emoji_suggestions, 0, prefs.emojiSuggestions);
        flag(c, Prefs.AUTOCORRECT, R.string.autocorrect, R.string.autocorrect_help, prefs.autocorrect);
        flag(c, Prefs.SWIPE, R.string.swipe, R.string.swipe_help, prefs.swipe);
        flag(c, Prefs.AUTOCAPS, R.string.autocaps, 0, prefs.autocaps);
        flag(c, Prefs.QUICK_PERIOD, R.string.quick_period, 0, prefs.quickPeriod);
        flag(c, Prefs.SPACE_AFTER_PUNCTUATION, R.string.space_after_punctuation, R.string.space_after_punctuation_help,
                prefs.spaceAfterPunctuation);
        flag(c, Prefs.CURSOR, R.string.cursor, 0, prefs.cursor);
        kit.label(box, R.string.on_touch);
        c = kit.card(box);
        kit.heading(c, R.string.long_press_time);
        kit.tiles(c, names(R.array.long_press), 3, index(LONG_PRESS, String.valueOf(prefs.longPress)), null,
                i -> choose(Prefs.LONG_PRESS, LONG_PRESS[i]));
        flag(c, Prefs.VIBRATE, R.string.vibration, 0, prefs.vibrate);
        flag(c, Prefs.SOUND, R.string.sound, 0, prefs.sound);
    }

    private void hitbox() {
        kit.label(box, R.string.strength);
        LinearLayout c = kit.card(box);
        kit.note(c, R.string.hitbox_help);
        kit.radios(c, names(R.array.hitbox), hitboxIndex(), i -> choose(Prefs.HITBOX, HITBOXES[i]));
        kit.label(box, R.string.check);
        flag(kit.card(box), Prefs.SHOW_HITBOX, R.string.show_hitbox, R.string.show_hitbox_help, prefs.showHitbox);
    }

    private void data() {
        kit.label(box, R.string.dictionary);
        kit.radios(kit.card(box), names(R.array.languages), index(LANGS, prefs.langs),
                i -> choose(Prefs.LANGS, LANGS[i]));
        kit.label(box, R.string.privacy);
        LinearLayout c = kit.card(box);
        flag(c, Prefs.LEARN, R.string.learn, R.string.learn_help, prefs.learn);
        kit.row(c, R.drawable.ic_trash, getString(R.string.clear_learned), null, kit.look.bad,
                () -> confirm(R.string.clear_learned, getString(R.string.clear_learned_ask), R.string.delete,
                        this::clearTypingData));
    }

    private void backup() {
        LinearLayout b = kit.card(box);
        kit.row(b, 0, getString(R.string.backup_save), getString(R.string.backup_save_summary), kit.look.text, () -> {
            if (!unlock(title(BACKUP), getString(R.string.backup_unlock_reason)))
                pickBackup(Intent.ACTION_CREATE_DOCUMENT, EXPORT);
        });
        kit.row(b, 0, getString(R.string.backup_restore), getString(R.string.backup_restore_summary), kit.look.text,
                () -> pickBackup(Intent.ACTION_OPEN_DOCUMENT, IMPORT));
    }

    /** The system's file picker: no permission, and the file may be anywhere, even in the cloud. */
    private void pickBackup(String action, int request) {
        Intent i = new Intent(action).addCategory(Intent.CATEGORY_OPENABLE);
        if (request == EXPORT) i.setType("application/octet-stream")
                .putExtra(Intent.EXTRA_TITLE,
                        "FreeKey-" + new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date()) + ".backup");
        else i.setType("*/*"); // the type a cloud gives a file is anybody's guess
        try {
            startActivityForResult(i, request);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.failed, Toast.LENGTH_SHORT).show();
        }
    }

    private void readBackup(Uri uri) {
        new Thread(() -> {
            byte[] file;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("no stream for the backup");
                file = read(in);
            } catch (IOException | RuntimeException e) {
                Log.e("FreeKey", "cannot read the backup", e);
                file = null;
            }
            byte[] read = file;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (read == null) Toast.makeText(this, R.string.failed, Toast.LENGTH_SHORT).show();
                else if (!Backup.isBackup(read)) Toast.makeText(this, R.string.backup_not, Toast.LENGTH_LONG).show();
                else new BackupDialog(this, uri, read).show();
            });
        }).start();
    }

    /** All of a stream. The user may choose any file as a backup, however large. */
    private static byte[] read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int n; (n = in.read(buf)) > 0; ) {
            out.write(buf, 0, n);
            if (out.size() > MAX_FILE) throw new IOException("too large");
        }
        return out.toByteArray();
    }

    /** Thousands of words are possible: only the rows on screen are made. */
    private void words(LinearLayout root) {
        kit.note(kit.card(box), R.string.words_help);
        Prefs p = prefs;
        LinearLayout asked = box;
        new Thread(() -> {
            LanguageModel lm = UserData.learned(getApplicationContext(), p);
            runOnUiThread(() -> { if (box == asked) words(root, lm); }); // else the page was drawn again, or left
        }).start();
    }

    private void words(LinearLayout root, LanguageModel lm) {
        Map<String, Integer> own = lm.ownWords();
        List<String> words = new ArrayList<>(own.keySet());
        Collections.reverse(words); // the last used first
        words.addAll(lm.removedWords());
        if (words.isEmpty()) {
            kit.note(kit.card(box), R.string.no_words);
            return;
        }
        stage.setVisibility(View.GONE); // the list takes its place, and its share of the height
        ListView list = new ListView(this);
        list.setDivider(null);
        LinearLayout header = kit.flow(null, true, 0, 0, 0, 0);
        kit.note(header, R.string.words_help);
        list.addHeaderView(header, null, false);
        WordsAdapter adapter = new WordsAdapter(this, lm, own, words);
        list.setAdapter(adapter);
        root.addView(list, new LinearLayout.LayoutParams(MATCH_PARENT, 0, 1));
        root.addView(adapter.bar);
    }

    // ---------------------------------------------------------------- settings

    private SharedPreferences.Editor edit() { return Prefs.store(this).edit(); }

    /** A switch. No summary: 0. */
    private void flag(ViewGroup card, String key, int title, int summary, boolean on) {
        kit.toggle(card, title, summary, on, v -> {
            edit().putBoolean(key, v).apply();
            prefs = new Prefs(this);
            if (preview != null) refreshPreview();
            restartTrial();
        });
    }

    /** The keyboard reads the settings when it starts on a field. */
    private void restartTrial() { if (trial != null) getSystemService(InputMethodManager.class).restartInput(trial); }

    /** All the settings have been replaced. */
    void reload() {
        build();
        restartTrial();
    }

    private void choose(String key, String value) {
        edit().putString(key, value).apply();
        build();
    }

    private void addPreview(LinearLayout parent) {
        preview = new KeyboardView(this, new NoTyping(), new TouchModel());
        preview.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        parent.addView(preview, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        refreshPreview();
    }

    private void refreshPreview() {
        preview.setPage(Key.PAGE_LETTERS, prefs);
        preview.setStrip(names(R.array.preview_words), null);
    }

    private void askAccent() {
        Dialog d = dialog(R.string.accent);
        LinearLayout sheet = d.findViewById(android.R.id.custom);
        EditText field = field(sheet, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, 0);
        field.setText(hex(prefs.accent));
        field.setSelection(field.length());
        TextView hint = kit.text(sheet, getString(R.string.hex_hint), 14, kit.look.sub, false);
        hint.setPadding(0, kit.dp(12), 0, 0);
        buttons(d, sheet, android.R.string.ok, kit.look.accent, () -> {
            Integer color = Prefs.parseColor(field.getText().toString());
            if (color == null) {
                hint.setText(R.string.hex_wrong);
                hint.setTextColor(kit.look.bad);
                return;
            }
            d.dismiss();
            choose(Prefs.ACCENT, hex(color));
        });
        showTyping(d, field);
    }

    private void clearTypingData() {
        boolean gone = UserData.clear(this);
        Toast.makeText(this, gone ? R.string.deleted : R.string.delete_failed, Toast.LENGTH_SHORT).show();
    }

    // ---------------------------------------------------------------- activation

    private int activation() {
        String current = Settings.Secure.getString(getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        if (current != null && current.startsWith(getPackageName() + "/")) return IN_USE;
        for (InputMethodInfo i : getSystemService(InputMethodManager.class).getEnabledInputMethodList())
            if (i.getPackageName().equals(getPackageName())) return TO_CHOOSE;
        return TO_ENABLE;
    }

    private void enableKeyboard() { startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)); }

    private void pickKeyboard() { getSystemService(InputMethodManager.class).showInputMethodPicker(); }

    // ---------------------------------------------------------------- helpers

    private String[] names(int array) { return getResources().getStringArray(array); }

    private static int index(String[] values, String v) { return Math.max(0, Arrays.asList(values).indexOf(v)); }

    private static int percent(float v) { return Math.round(v * 100); }

    private String version() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            throw new IllegalStateException(e); // this very app
        }
    }

    private String yes(boolean b) { return getString(b ? R.string.yes : R.string.no); }

    private static String hex(int color) { return String.format(Locale.ROOT, "#%06X", color & 0xFFFFFF); }

    private int hitboxIndex() { return index(HITBOXES, String.valueOf(percent(prefs.hitbox))); }

    /** Position of the current accent in ACCENTS, or ACCENTS.length for a custom colour. */
    private int accentIndex() {
        for (int i = 0; i < ACCENTS.length; i++) if (ACCENTS[i] == prefs.accent) return i;
        return ACCENTS.length;
    }

    private View swatch(int i) {
        boolean custom = i == ACCENTS.length, chosen = i == accentIndex();
        TextView v = new TextView(this);
        GradientDrawable d = kit.shape(!custom ? ACCENTS[i] : chosen ? prefs.accent : 0, 18);
        d.setStroke(kit.dp(custom ? 1.5f : 1), custom ? kit.look.thumb : kit.look.line);
        v.setBackground(d);
        if (custom) {
            v.setText("#");
            v.setTextSize(18);
            v.setGravity(Gravity.CENTER);
            v.setTextColor(chosen ? Look.on(prefs.accent) : kit.look.text);
            v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        v.setLayoutParams(new LinearLayout.LayoutParams(kit.dp(36), kit.dp(36)));
        return v;
    }

    /** The preview reacts to touches, so key pop-ups can be tried, but types nowhere. */
    private final class NoTyping implements KeyboardView.Listener {
        @Override public void onKey(Key key, float x, float y) { }
        @Override public void onText(String text) { }
        @Override public void onSwipe(List<float[]> path) { }
        @Override public void onDeleteWord() { }
        @Override public void onSuggestion(int index, boolean longPress) { }
        @Override public void onCursor(int direction) { }
        @Override public void onSwitchKeyboard() { }
        @Override public void onToolsShown() { }
        @Override public void onTool(int tool) { if (tool == KeyboardView.TOOL_RESIZE) open(SIZE); }
        @Override public void onResized() { open(LOOK); }
    }
}
