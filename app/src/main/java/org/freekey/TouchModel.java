package org.freekey;

import java.util.HashMap;
import java.util.List;

/**
 * How well a touch fits each letter: every key is a 2D Gaussian centred on it, half the key wide, so that two keys are
 * as likely at the edge drawn between them. The space bar takes part too: a word may be split or joined by mistake.
 */
final class TouchModel {
    private static final double SHARP = 2;     // a whole key away costs a correction 2 * SHARP
    // Cost of a candidate for a letter chosen exactly: the same but for the accent, any other
    private static final double ACCENT = -4, OTHER = -8;
    private static final double FARTHEST = -10;          // of a touch, however far

    private final HashMap<Character, Key> byChar = new HashMap<>();

    private static double logGauss(Key k, float x, float y) {
        // A wide key is as good as a normal one along all its length.
        double unit = k.w / k.weight, dx = Math.max(0, Math.abs(x - k.cx()) - (k.w - unit) / 2) / (0.5 * unit),
                dy = (y - k.cy()) / (0.5 * k.h);
        return -0.5 * (dx * dx + dy * dy);
    }

    void setKeys(List<List<Key>> rows) {
        byChar.clear();
        for (List<Key> row : rows)
            for (Key k : row)
                if (k.isLetter() || k.code == ' ') byChar.put(Text.fold((char) k.code), k);
    }

    /** Word-level likelihood of one touch meaning {@code candidate}; used to rank corrections. */
    double cost(float[] touch, char typed, char candidate) {
        char c = Text.fold(candidate);
        boolean same = c == Text.fold(typed);
        if (touch == null) return candidate == typed ? 0 : same ? ACCENT : OTHER; // chosen exactly
        Key k = byChar.get(c);
        if (k == null) return same ? 0 : OTHER;
        return Math.max(FARTHEST, SHARP * logGauss(k, touch[0], touch[1]));
    }
}
