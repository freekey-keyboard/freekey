package org.freekey;

import java.util.ArrayList;
import java.util.List;

/** One key. Plain Java (no Android types) so the layout can be unit-tested on the JVM. */
final class Key {
    static final int SHIFT = -1, SYMBOLS = -2, LETTERS = -3, ENTER = -4, DELETE = -5, SYMBOLS2 = -6;
    static final int PAGE_LETTERS = 0, PAGE_SYMBOLS = 1, PAGE_SYMBOLS2 = 2;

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
    static List<List<Key>> page(int page) {
        List<List<Key>> rows = new ArrayList<>();
        if (page == PAGE_LETTERS) {
            rows.add(chars("qwertyuiop",
                    new String[]{"1", "2", "3èéêë", "4", "5", "6ý", "7ùúûü", "8ìíîï", "9òóôöø", "0"}));
            rows.add(chars("asdfghjkl", new String[]{"@àáâäæã", "#ß", "&", "*", "-–—", "+", "=", "(", ")"}));
            rows.add(third("⇧", SHIFT, chars("zxcvbnm", new String[]{"_", "€$£", "\"ç", "'’`", ":", ";ñ", "/"})));
            rows.add(bottom("?123", SYMBOLS));
        } else if (page == PAGE_SYMBOLS) {
            rows.add(chars("1234567890", new String[]{"¹½⅓¼", "²", "³¾", "⁴", null, null, null, null, null, "°"}));
            rows.add(chars("@#€%&-+()/",
                    new String[]{null, null, "$£¥", "‰", null, "_–—", "=±≠", "<[{", ">]}", "\\|"}));
            rows.add(third("=\\<", SYMBOLS2,
                    chars("\"*':;!?", new String[]{"«»“”", null, "‘’", null, null, "¡", "¿"})));
            rows.add(bottom("ABC", LETTERS));
        } else {
            rows.add(chars("~`|•√π÷×¶∆", new String[10]));
            rows.add(chars("£$¥^°={}[]", new String[10]));
            rows.add(third("?123", SYMBOLS, chars("_<>\\©®✓", new String[]{null, null, null, null, null, "™", null})));
            rows.add(bottom("ABC", LETTERS));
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
        row.add(0, new Key(switchLabel, switchCode, null, 1.5f));
        row.add(new Key("⌫", DELETE, null, 1.5f));
        return row;
    }

    /** Nothing but comma and full stop beside the space bar: a miss there costs a whole word. */
    private static List<Key> bottom(String switchLabel, int switchCode) {
        List<Key> row = new ArrayList<>();
        row.add(new Key(switchLabel, switchCode, null, 1.5f));
        row.add(new Key(",", ',', "';:", 1f));
        row.add(new Key(" ", ' ', null, 5f));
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

    /** The key visually under the point: nearest in its row, so gaps and margins never swallow a tap. */
    static Key keyAt(List<List<Key>> rows, float px, float py) {
        if (rows.isEmpty()) return null;
        Key last = rows.get(rows.size() - 1).get(0);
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
