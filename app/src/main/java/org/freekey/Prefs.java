package org.freekey;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.text.TextUtils;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Immutable snapshot of the settings, and the only place that knows their defaults. */
final class Prefs {
    /** The names under which the settings are stored, on phones and in backups: they can never change. */
    static final String THEME = "theme", ACCENT = "accent", HITBOX = "hitbox", SHOW_HITBOX = "show_hitbox",
            LONG_PRESS = "long_press", NUMBER_ROW = "number_row", NUMBERS = "numbers", ALT_HINTS = "alt_hints",
            LARGE_TEXT = "large_text", POPUP = "popup", SUGGESTIONS = "suggestions", AUTOCORRECT = "autocorrect",
            EMOJI_SUGGESTIONS = "emoji_suggestions", SWIPE = "swipe", AUTOCAPS = "autocaps",
            // the released betas gave it this name
            QUICK_PERIOD = "quick_period", SPACE_AFTER_PUNCTUATION = "space_after_period",
            CURSOR = "cursor", VIBRATE = "vibrate", SOUND = "sound", LEARN = "learn", LANGS = "langs",
            CLEAR_STAMP = "clear_stamp";
    private static final String CLIPS = "clips", HEIGHT = "height", LEFT = "left", RIGHT = "right", LIFT = "lift",
            LANDSCAPE = "_land";

    /** The values of {@link #THEME}, stored too. */
    static final String AUTO = "auto", LIGHT = "light", AMOLED = "amoled", GRAY = "gray", VIOLET = "violet";

    static final int DEFAULT_ACCENT = 0xFF4F8EF7;
    static final float MIN_HEIGHT = 0.7f, MAX_HEIGHT = 1.5f, MAX_SIDES = 0.35f, MAX_LIFT = 160;

    final int background, key, special, text, accent, onAccent;
    final float height, left, right, lift; // key height factor; side margins, fraction of the width; space below, dp
    final float hitbox;
    final boolean numberRow, altHints, largeText, popup, suggestions, emojiSuggestions, autocorrect, autocaps,
            quickPeriod, spaceAfterPunctuation, cursor, swipe, showHitbox, vibrate, sound, learn;
    final int longPress, numbers; // numbers: a Key.NUMBERS_ constant
    final String langs, chosenTheme, theme; // theme: chosenTheme with AUTO resolved
    final long clearStamp;

    Prefs(Context c) {
        SharedPreferences s = store(c);
        chosenTheme = s.getString(THEME, AUTO);
        int night = c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        theme = !chosenTheme.equals(AUTO) ? chosenTheme : night == Configuration.UI_MODE_NIGHT_YES ? AMOLED : LIGHT;
        int[] p = palette(theme);
        background = p[0]; key = p[1]; special = p[2]; text = p[3];
        Integer a = parseColor(s.getString(ACCENT, null));
        accent = a == null ? DEFAULT_ACCENT : a;
        onAccent = Color.luminance(accent) > 0.3 ? Look.INK : Look.WHITE; // white keeps at least 3:1 (large text)
        String o = orientation(c);
        height = Integer.parseInt(s.getString(HEIGHT + o, "100")) / 100f;
        left = s.getFloat(LEFT + o, 0);
        right = s.getFloat(RIGHT + o, 0);
        lift = s.getFloat(LIFT + o, 0);
        hitbox = Integer.parseInt(s.getString(HITBOX, "100")) / 100f;
        longPress = Integer.parseInt(s.getString(LONG_PRESS, "350"));
        numberRow = s.getBoolean(NUMBER_ROW, false);
        // how the first beta versions stored it
        numbers = Integer.parseInt(s.getString(NUMBERS, s.getBoolean("numbers_on_the_right", true) ? "1" : "0"));
        altHints = s.getBoolean(ALT_HINTS, true);
        largeText = s.getBoolean(LARGE_TEXT, false);
        popup = s.getBoolean(POPUP, true);
        suggestions = s.getBoolean(SUGGESTIONS, true);
        emojiSuggestions = s.getBoolean(EMOJI_SUGGESTIONS, true);
        autocorrect = s.getBoolean(AUTOCORRECT, true);
        autocaps = s.getBoolean(AUTOCAPS, true);
        quickPeriod = s.getBoolean(QUICK_PERIOD, true);
        spaceAfterPunctuation = s.getBoolean(SPACE_AFTER_PUNCTUATION, true);
        cursor = s.getBoolean(CURSOR, true);
        swipe = s.getBoolean(SWIPE, true);
        showHitbox = s.getBoolean(SHOW_HITBOX, false);
        vibrate = s.getBoolean(VIBRATE, true);
        sound = s.getBoolean(SOUND, false);
        learn = s.getBoolean(LEARN, true);
        langs = s.getString(LANGS, Locale.getDefault().getLanguage().equals("it") ? "it" : "en");
        clearStamp = clearStamp(c);
    }

    /** Keyboard colours of a theme: background, key, special key, text. */
    static int[] palette(String theme) {
        switch (theme) {
            case LIGHT:  return new int[]{0xFFE3E5E9, 0xFFFFFFFF, 0xFFC6CAD1, 0xFF1B1C1F};
            case GRAY:   return new int[]{0xFF1B1C1F, 0xFF33353A, 0xFF26282C, 0xFFFFFFFF};
            case VIOLET: return new int[]{0xFF161322, 0xFF2E2842, 0xFF1E1A2E, 0xFFFFFFFF};
            default:     return new int[]{0xFF000000, 0xFF1A1A1A, 0xFF0E0E0E, 0xFFFFFFFF};
        }
    }

    static SharedPreferences store(Context c) {
        return c.getSharedPreferences(c.getPackageName() + "_preferences", Context.MODE_PRIVATE);
    }

    /** Portrait and landscape keep separate sizes. */
    private static String orientation(Context c) {
        return c.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE ? LANDSCAPE : "";
    }

    static void saveSize(Context c, float height, float left, float right, float lift) {
        String o = orientation(c);
        store(c).edit().putString(HEIGHT + o, String.valueOf(Math.round(height * 100)))
                .putFloat(LEFT + o, left).putFloat(RIGHT + o, right).putFloat(LIFT + o, lift).apply();
    }

    /**
     * Settings of this phone, left as they are by a backup: the sizes fit its screen, and the history
     * is only turned on by hand.
     */
    static final List<String> HERE = Arrays.asList(CLEAR_STAMP, CLIPS,
            HEIGHT, HEIGHT + LANDSCAPE, LEFT, LEFT + LANDSCAPE, RIGHT, RIGHT + LANDSCAPE, LIFT, LIFT + LANDSCAPE);

    /** Changes every time the user asks to clear the typing data. */
    static long clearStamp(Context c) { return store(c).getLong(CLEAR_STAMP, 0); }

    /** The clipboard history is off until the user turns it on. */
    static boolean clips(Context c) { return store(c).getBoolean(CLIPS, false); }

    static void setClips(Context c, boolean on) { store(c).edit().putBoolean(CLIPS, on).apply(); }

    /** What the emoji panel remembers, deleted with the learned data. */
    static final String RECENT_EMOJI = "recent_emoji", EMOJI_TONES = "emoji_tones";

    static List<String> emoji(Context c, String which) {
        return Arrays.asList(TextUtils.split(store(c).getString(which, ""), " "));
    }

    static void saveEmoji(Context c, String which, List<String> emoji) {
        store(c).edit().putString(which, TextUtils.join(" ", emoji)).apply();
    }

    /** "#RRGGBB" to an opaque colour, or null. */
    static Integer parseColor(String s) {
        if (s == null || !s.trim().matches("#[0-9a-fA-F]{6}")) return null;
        return 0xFF000000 | Integer.parseInt(s.trim().substring(1), 16);
    }
}
