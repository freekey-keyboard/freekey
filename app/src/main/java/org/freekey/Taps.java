package org.freekey;

import static org.freekey.LanguageModel.BAND;
import static org.freekey.LanguageModel.COMPLETION;
import static org.freekey.LanguageModel.DEL;
import static org.freekey.LanguageModel.DOUBLE;
import static org.freekey.LanguageModel.INS;
import static org.freekey.LanguageModel.PRUNE;
import static org.freekey.LanguageModel.SWAP;
import static org.freekey.LanguageModel.TOP;

import java.util.Arrays;
import java.util.List;

/** What was tapped: each touch may be a letter, its neighbour, one too many, or one may be missing. */
final class Taps extends Search {
    final String t;
    final List<float[]> touches;
    final TouchModel geo;
    private final double[][] cost = new double[256][]; // [letter][touch], for the letters met so far
    // cost of each touch if it was one too many: less when it repeats the one before ("untill")
    private final double[] extra;
    final double[] asTyped;           // running cost of the letters as they were typed
    // [0: whole words, 1: elided ones, "l'"][touches]: the word that explains the first ones best
    final String[][] first;
    final double[][] begin;           // and its score

    Taps(LanguageModel model, String t, List<float[]> touches, TouchModel geo) {
        super(model, t.length(), COMPLETION, PRUNE, TOP);
        this.t = t; this.touches = touches; this.geo = geo;
        extra = new double[n + 1];
        first = new String[2][n + 1];
        begin = new double[2][n + 1];
        for (double[] b : begin) Arrays.fill(b, Double.NEGATIVE_INFINITY);
        asTyped = new double[n + 1];
        row[0][0] = 0;
        for (int i = 1; i <= n; i++) {
            asTyped[i] = asTyped[i - 1] + geo.cost(touches.get(i - 1), t.charAt(i - 1), t.charAt(i - 1));
            extra[i] = i > 1 && t.charAt(i - 1) == t.charAt(i - 2) ? DOUBLE : INS;
            if (i <= BAND) row[0][i] = row[0][i - 1] + extra[i];
        }
    }

    @Override void found(String w, int m, double lp) {
        int kind = model.complete(w) ? 0 : 1;
        for (int i = 1; i < n; i++) if (lp + row[m][i] > begin[kind][i]) {
            begin[kind][i] = lp + row[m][i];
            first[kind][i] = w;
        }
    }

    /** What each touch says about a letter. */
    private double[] cost(char c) {
        if (c < cost.length && cost[c] != null) return cost[c];
        double[] d = new double[n];
        for (int i = 0; i < n; i++) d[i] = geo.cost(touches.get(i), t.charAt(i), c);
        if (c < cost.length) cost[c] = d;
        return d;
    }

    @Override double step(int j, char c) {
        double[] up = row[j - 1], r = row[j], hit = cost(c);
        path[j] = c;
        double missed = j > 1 && path[j - 1] == c ? DOUBLE : DEL;
        char now = Text.fold(c), before = Text.fold(path[j - 1]);
        boolean swaps = j > 1 && now != before;
        double max = Double.NEGATIVE_INFINITY;
        if (j <= BAND) max = r[0] = up[0] + missed;
        for (int i = Math.max(1, j - BAND), end = Math.min(n, j + BAND); i <= end; i++) {
            double v = Math.max(up[i - 1] + hit[i - 1], Math.max(up[i] + missed, r[i - 1] + extra[i]));
            if (swaps && i > 1 && Text.fold(t.charAt(i - 1)) == before && Text.fold(t.charAt(i - 2)) == now)
                v = Math.max(v, row[j - 2][i - 2] + SWAP);
            r[i] = v;
            if (v > max) max = v;
        }
        return max;
    }
}
