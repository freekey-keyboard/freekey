package org.freekey;

import static org.freekey.LanguageModel.LETTER;
import static org.freekey.LanguageModel.SWIPE_PRUNE;

import java.util.Arrays;

/**
 * A word drawn without lifting the finger, against the letters that a network sees at each point of the path ({@link
 * SwipeModel}): the best way to read the word's letters there, in order, each on one point or more, with points of no
 * letter between them (CTC). row[j] holds the points that end on the j-th letter, then those after it that are of no
 * letter; the last place, either.
 */
final class SwipeLetters extends Search {
    private final float[][] lp;
    private final int t;

    SwipeLetters(LanguageModel model, float[][] lp, int top) {
        super(model, 2 * lp.length - 1, Double.NEGATIVE_INFINITY, SWIPE_PRUNE, top);
        this.lp = lp; t = lp.length;
    }

    @Override double step(int j, char c) {
        double[] r = row[j], up = row[j - 1];
        int k = Text.fold(c) - 'a' + 1;
        path[j] = c;
        if (j > 1 && Text.fold(path[j - 1]) == Text.fold(c)) { // a double letter leaves no mark
            System.arraycopy(up, 0, r, 0, r.length);
            return max(r);
        }
        Arrays.fill(r, Double.NEGATIVE_INFINITY);
        if (k < 1 || k >= SwipeModel.LETTERS) return Double.NEGATIVE_INFINITY;
        double none = 0; // before the first letter: no letter on any point so far
        for (int i = 0; i < t; i++) {
            double from = i == 0 ? (j == 1 ? 0 : Double.NEGATIVE_INFINITY)
                    : Math.max(r[i - 1], j == 1 ? none : Math.max(up[i - 1], up[t + i - 1]));
            r[i] = from + LETTER * lp[i][k];
            r[t + i] = LETTER * lp[i][0] + (i == 0 ? Double.NEGATIVE_INFINITY : Math.max(r[t + i - 1], r[i - 1]));
            none += LETTER * lp[i][0];
        }
        r[2 * t - 1] = Math.max(r[t - 1], r[2 * t - 1]);
        return max(r);
    }

    private double max(double[] r) {
        double m = Double.NEGATIVE_INFINITY;
        for (double v : r) m = Math.max(m, v);
        return m;
    }
}
