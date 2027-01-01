package org.freekey;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Arrays;

/** The menus: a short home and its pages, drawn by {@link Kit}. */
public final class SettingsActivity extends MenuActivity {
    static final String PAGE = "page";
    static final int HOME = 0, LOOK = 1, TYPING = 2;

    private static final int TO_ENABLE = 0, TO_CHOOSE = 1, IN_USE = 2;

    // Stored values, in the order of their names in the resource arrays.
    private static final String[] LONG_PRESS = {"250", "350", "500"};

    private int page;
    private KeyboardView preview;
    private int activation; // as shown on the home page

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        int wanted = state != null ? state.getInt(PAGE) : getIntent().getIntExtra(PAGE, HOME);
        page = wanted >= HOME && wanted <= TYPING ? wanted : HOME; // any app can send the intent
        build();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt(PAGE, page);
    }

    /** Covers both coming back from the system settings and closing the keyboard picker, which is only a dialog. */
    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused && page == HOME && activation != activation()) build();
    }

    @SuppressWarnings("deprecation") // the replacement needs Android 13
    @Override public void onBackPressed() {
        if (page == HOME) super.onBackPressed();
        else open(HOME);
    }

    private void open(int newPage) {
        page = newPage;
        scroll = null;
        build();
    }

    // ---------------------------------------------------------------- pages

    @Override String title() { return title(page); }
    @Override Runnable back() { return page == HOME ? null : () -> open(HOME); }

    private String title(int page) { return names(R.array.pages)[page]; }

    @Override void content() {
        preview = null;
        switch (page) {
            case LOOK:   look(); break;
            case TYPING: typing(); break;
            default:     home();
        }
    }

    private void home() {
        activation = activation();
        if (activation == IN_USE)
            kit.chevron(kit.step(kit.card(box), null, R.string.in_use, R.string.tap_to_switch, this::pickKeyboard));
        else activationSteps(activation == TO_CHOOSE);

        kit.label(box, R.string.looks);
        link(kit.card(box), R.drawable.ic_look, LOOK, null);

        kit.label(box, R.string.types);
        link(kit.card(box), R.drawable.ic_typing, TYPING, null);

        kit.row(kit.card(box), R.drawable.ic_info, getString(R.string.app_name) + " " + version() + " · GPL-3.0",
                getString(R.string.about), kit.look.text, null);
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

        kit.label(box, R.string.keys);
        c = kit.card(box);
        flag(c, Prefs.ALT_HINTS, R.string.alt_hints, 0, prefs.altHints);
        flag(c, Prefs.LARGE_TEXT, R.string.large_text, 0, prefs.largeText);
        flag(c, Prefs.POPUP, R.string.popup, 0, prefs.popup);
    }

    private void typing() {
        kit.label(box, R.string.while_typing);
        LinearLayout c = kit.card(box);
        flag(c, Prefs.AUTOCAPS, R.string.autocaps, 0, prefs.autocaps);
        flag(c, Prefs.QUICK_PERIOD, R.string.quick_period, 0, prefs.quickPeriod);
        flag(c, Prefs.SPACE_AFTER_PUNCTUATION, R.string.space_after_punctuation, R.string.space_after_punctuation_help,
                prefs.spaceAfterPunctuation);
        flag(c, Prefs.CURSOR, R.string.cursor, 0, prefs.cursor);
        kit.label(box, R.string.on_touch);
        c = kit.card(box);
        kit.heading(c, R.string.long_press_time);
        kit.tiles(c, names(R.array.long_press), 3, index(LONG_PRESS, String.valueOf(prefs.longPress)),
                i -> choose(Prefs.LONG_PRESS, LONG_PRESS[i]));
        flag(c, Prefs.VIBRATE, R.string.vibration, 0, prefs.vibrate);
        flag(c, Prefs.SOUND, R.string.sound, 0, prefs.sound);
    }

    // ---------------------------------------------------------------- settings

    private SharedPreferences.Editor edit() { return Prefs.store(this).edit(); }

    /** A switch. No summary: 0. */
    private void flag(ViewGroup card, String key, int title, int summary, boolean on) {
        kit.toggle(card, title, summary, on, v -> {
            edit().putBoolean(key, v).apply();
            prefs = new Prefs(this);
            if (preview != null) refreshPreview();
        });
    }

    private void choose(String key, String value) {
        edit().putString(key, value).apply();
        build();
    }

    private void addPreview(LinearLayout parent) {
        preview = new KeyboardView(this, new NoTyping());
        preview.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        parent.addView(preview, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        refreshPreview();
    }

    private void refreshPreview() {
        preview.setPage(Key.PAGE_LETTERS, prefs);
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

    private String version() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            throw new IllegalStateException(e); // this very app
        }
    }

    /** The preview reacts to touches, so key pop-ups can be tried, but types nowhere. */
    private final class NoTyping implements KeyboardView.Listener {
        @Override public void onKey(Key key) { }
        @Override public void onText(String text) { }
        @Override public void onDeleteWord() { }
        @Override public void onCursor(int direction) { }
        @Override public void onSwitchKeyboard() { }
    }
}
