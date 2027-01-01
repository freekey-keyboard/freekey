package org.freekey;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** One key. Plain Java (no Android types) so the touch model can be unit-tested on the JVM. */
final class Key {
    static final int SHIFT = -1, SYMBOLS = -2, LETTERS = -3, ENTER = -4, DELETE = -5, SYMBOLS2 = -6;
    static final int EMOJI_TABS = 0; // no key: the room for them on the emoji page
    static final int PAGE_LETTERS = 0, PAGE_SYMBOLS = 1, PAGE_SYMBOLS2 = 2, PAGE_EMOJI = 3;
    /** Where the ?123 page puts the digits. */
    static final int NUMBERS_ROW = 0, NUMBERS_RIGHT = 1, NUMBERS_LEFT = 2;

    final String label;
    final int code;      // a character, or one of the codes above
    final String alts;   // long-press alternatives, first one is preselected
    final float weight;  // width in tenths of the keyboard width
    float x, y, w, h;

    Key(String label, int code, String alts, float weight) {
        this.label = label;
        this.code = code;
        this.alts = alts;
        this.weight = weight;
    }

    boolean isLetter() { return code >= 'a' && code <= 'z'; }
    boolean isSpecial() { return code < 0 || code == ' '; }
    float cx() { return x + w / 2; }
    float cy() { return y + h / 2; }

    /** Rows of the given page. Positions are filled in by {@link #layout}. */
    static List<List<Key>> page(int page, boolean numberRow, int numbers) {
        List<List<Key>> rows = new ArrayList<>();
        if (page == PAGE_LETTERS) {
            if (numberRow) rows.add(chars("1234567890", new String[10]));
            rows.add(chars("qwertyuiop", numberRow
                    ? new String[]{null, null, "èéêë", null, null, "ý", "ùúûü", "ìíîï", "òóôöø", null}
                    : new String[]{"1", "2", "3èéêë", "4", "5", "6ý", "7ùúûü", "8ìíîï", "9òóôöø", "0"}));
            rows.add(chars("asdfghjkl", new String[]{"@àáâäæã", "#ß", "&", "*", "-–—", "+", "=", "(", ")"}));
            rows.add(third("⇧", SHIFT, chars("zxcvbnm", new String[]{"_", "€$£", "\"ç", "'’`", ":", ";ñ", "/"})));
            rows.add(bottom("?123", SYMBOLS, NUMBERS_ROW));
        } else if (page == PAGE_SYMBOLS && numbers != NUMBERS_ROW) { // the digits in columns, as on a phone keypad
            boolean left = numbers == NUMBERS_LEFT;
            rows.add(framed(new Key("@", '@', null, 1.5f),
                    keypad(left, "#€%&", new String[]{null, "$£¥", "‰", null}, "123",
                    new String[]{"¹½⅓¼", "²", "³¾"}), new Key("-", '-', "_–—", 1.5f)));
            rows.add(framed(new Key("\"", '"', "«»“”", 1.5f),
                    keypad(left, "()/*", new String[]{"<[{", ">]}", "\\|", null}, "456",
                    new String[]{"⁴", null, null}), new Key("+", '+', "=±≠", 1.5f)));
            rows.add(third("=\\<", SYMBOLS2,
                    keypad(left, "':!?", new String[]{"‘’", null, "¡", "¿"}, "789", new String[3])));
            rows.add(bottom("ABC", LETTERS, numbers));
        } else if (page == PAGE_SYMBOLS) {
            rows.add(chars("1234567890", new String[]{"¹½⅓¼", "²", "³¾", "⁴", null, null, null, null, null, "°"}));
            rows.add(chars("@#€%&-+()/",
                    new String[]{null, null, "$£¥", "‰", null, "_–—", "=±≠", "<[{", ">]}", "\\|"}));
            rows.add(third("=\\<", SYMBOLS2,
                    chars("\"*':;!?", new String[]{"«»“”", null, "‘’", null, null, "¡", "¿"})));
            rows.add(bottom("ABC", LETTERS, NUMBERS_ROW));
        } else if (page == PAGE_EMOJI) { // the panel covers the empty rows: as many as the letters have
            for (int i = numberRow ? 4 : 3; i > 0; i--) rows.add(new ArrayList<>());
            // Between the two keys lie the panel's tabs, on a row lower than the others.
            rows.add(Arrays.asList(new Key("ABC", LETTERS, null, 1.25f), new Key("", EMOJI_TABS, null, 7.5f),
                    new Key("⌫", DELETE, null, 1.25f)));
        } else {
            rows.add(chars("~`|•√π÷×¶∆", new String[10]));
            rows.add(chars("£$¥^°={}[]", new String[10]));
            rows.add(third("?123", SYMBOLS, chars("_<>\\©®✓", new String[]{null, null, null, null, null, "™", null})));
            rows.add(bottom("ABC", LETTERS, NUMBERS_ROW));
        }
        return rows;
    }

    private static List<Key> chars(String s, String[] alts) {
        List<Key> row = new ArrayList<>();
        for (int i = 0; i < s.length(); i++) {
            String c = String.valueOf(s.charAt(i));
            row.add(new Key(c, s.charAt(i), alts[i], 1f));
        }
        return row;
    }

    private static List<Key> third(String switchLabel, int switchCode, List<Key> row) {
        return framed(new Key(switchLabel, switchCode, null, 1.5f), row, new Key("⌫", DELETE, null, 1.5f));
    }

    /** A row of the keypad: the digits beside the symbols, on the chosen side. */
    private static List<Key> keypad(boolean left, String symbols, String[] symbolAlts, String digits,
            String[] digitAlts) {
        List<Key> first = left ? chars(digits, digitAlts) : chars(symbols, symbolAlts);
        first.addAll(left ? chars(symbols, symbolAlts) : chars(digits, digitAlts));
        return first;
    }

    private static List<Key> framed(Key first, List<Key> row, Key last) {
        row.add(0, first);
        row.add(last);
        return row;
    }

    /**
     * Nothing but comma and full stop beside the space bar: a miss there costs a whole word. Beside a
     * keypad, its 0 under the 8.
     */
    private static List<Key> bottom(String switchLabel, int switchCode, int numbers) {
        List<Key> row = new ArrayList<>();
        Key zero = new Key("0", '0', "°", 1f);
        row.add(new Key(switchLabel, switchCode, null, 1.5f));
        row.add(new Key(",", ',', "';:", 1f));
        if (numbers == NUMBERS_LEFT) row.add(zero);
        row.add(new Key(" ", ' ', null, numbers == NUMBERS_ROW ? 5f : 4f));
        if (numbers == NUMBERS_RIGHT) row.add(zero);
        row.add(new Key(".", '.', "?!…", 1f));
        row.add(new Key("↵", ENTER, null, 1.5f));
        return row;
    }

    /**
     * Assigns bounds. Rows narrower than 10 units are centred; their edge keys still catch edge touches (see keyAt).
     */
    static void layout(List<List<Key>> rows, float left, float width, float top, float rowHeight) {
        float unit = width / 10f, y = top;
        for (List<Key> row : rows) {
            float total = 0;
            for (Key k : row) total += k.weight;
            float x = left + (width - total * unit) / 2;
            for (Key k : row) {
                k.x = x; k.y = y; k.w = k.weight * unit; k.h = rowHeight;
                x += k.w;
            }
            y += rowHeight;
        }
    }

    /**
     * The key visually under the point: nearest in its row, so gaps and margins never swallow a tap. Above
     * the keys is the first row.
     */
    static Key keyAt(List<List<Key>> rows, float px, float py) {
        if (rows.isEmpty()) return null;
        Key last = rows.get(rows.size() - 1).get(0); // the only row that is never empty
        int r = Math.max(0, rows.size() - 1 + (int) Math.floor((py - last.y) / last.h));
        if (r >= rows.size()) return null;
        Key best = null;
        float bestD = Float.MAX_VALUE;
        for (Key k : rows.get(r)) {
            if (px >= k.x && px < k.x + k.w) return k;
            float d = Math.abs(px - k.cx());
            if (d < bestD) { bestD = d; best = k; }
        }
        return best;
    }
}
