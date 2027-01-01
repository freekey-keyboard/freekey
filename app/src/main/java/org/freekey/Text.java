package org.freekey;

/** Words and letters as the language model sees them. */
final class Text {
    static final int MAX_WORD = 30; // letters and apostrophes
    private static final String ACCENTED = "àáâäãåèéêëìíîïòóôöõùúûüçñý";
    private static final String PLAIN    = "aaaaaaeeeeiiiiooooouuuucny";

    private Text() { }

    /** Letters, with single apostrophes after the first: "house", "o'clock", "goin'". */
    static boolean isWord(String w) {
        if (w.isEmpty() || w.length() > MAX_WORD || !Character.isLetter(w.charAt(0))) return false;
        for (int i = 1; i < w.length(); i++)
            if (!Character.isLetter(w.charAt(i)) && !(w.charAt(i) == '\'' && w.charAt(i - 1) != '\'')) return false;
        return true;
    }

    /** The three words before the cursor, oldest first: "" is the start of a sentence, null unknown. */
    static String[] context(String before) {
        String[] out = new String[3];
        int end = before.length();
        for (int k = out.length - 1; k >= 0; k--) {
            while (end > 0 && !inWord(before.charAt(end - 1))) {
                if (".!?:\n".indexOf(before.charAt(end - 1)) >= 0) { out[k] = ""; return out; }
                end--;
            }
            if (end == 0) { out[k] = ""; return out; }
            int start = end;
            while (start > 0 && inWord(before.charAt(start - 1))) start--;
            String w = before.substring(start, end).replace('’', '\'');
            while (w.startsWith("'")) w = w.substring(1);
            if (w.isEmpty()) return out;
            out[k] = lower(w);
            end = start;
        }
        return out;
    }

    static boolean inWord(char c) { return Character.isLetter(c) || c == '\'' || c == '’'; }

    /** Letter by letter, because every letter has its touch: String.toLowerCase makes two of "İ". */
    static String lower(String s) {
        char[] c = s.toCharArray();
        for (int i = 0; i < c.length; i++) c[i] = Character.toLowerCase(c[i]);
        return new String(c);
    }

    /** Lowercase without accents: "È" → 'e'. Accented letters live on the long-press of their base key. */
    static char fold(char c) {
        if (c >= 'a' && c <= 'z') return c;
        c = Character.toLowerCase(c);
        int i = c < 128 ? -1 : ACCENTED.indexOf(c);
        return i < 0 ? c : PLAIN.charAt(i);
    }
}
