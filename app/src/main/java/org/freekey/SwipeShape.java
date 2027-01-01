package org.freekey;

import static org.freekey.LanguageModel.AIM;
import static org.freekey.LanguageModel.BACK;
import static org.freekey.LanguageModel.SHAPE_PRUNE;
import static org.freekey.LanguageModel.WANDER;

import java.util.Arrays;

/**
 * A word drawn without lifting the finger: the trace starts on the first letter, ends on the last, passes near the
 * others in order and goes straight from one to the next. Points and centres are in keys (see TouchModel.trace).
 */
final class SwipeShape extends Search {
    private final float[][] trace, centres;
    private final double[][] near = new double[26][];      // [letter][point]: cost of being there for that letter
    // [from, to][point]: running cost of leaving the line between two letters
    private final double[][] away = new double[26 * 26][];

    SwipeShape(LanguageModel model, float[][] trace, float[][] centres, int top) {
        super(model, trace.length - 1, Double.NEGATIVE_INFINITY, SHAPE_PRUNE, top);
        this.trace = trace; this.centres = centres;
    }

    private double[] near(int k) {
        if (near[k] != null) return near[k];
        double[] d = near[k] = new double[n + 1];
        for (int i = 0; i <= n; i++) {
            double x = trace[i][0] - centres[k][0], y = trace[i][1] - centres[k][1];
            d[i] = -(x * x + y * y) / (2 * AIM * AIM);
        }
        return d;
    }

    private double[] away(int a, int b) {
        int at = a * 26 + b;
        if (away[at] != null) return away[at];
        double[] d = away[at] = new double[n + 1];
        double dx = centres[b][0] - centres[a][0], dy = centres[b][1] - centres[a][1], len = dx * dx + dy * dy, sum = 0;
        for (int i = 0; i <= n; i++) {
            double x = trace[i][0] - centres[a][0], y = trace[i][1] - centres[a][1];
            double u = Math.max(0, Math.min(1, (x * dx + y * dy) / len));
            x -= u * dx; y -= u * dy;
            sum -= WANDER * (x * x + y * y);
            if (i > 0) { // turning back means that there was a letter in between
                double ahead = (trace[i][0] - trace[i - 1][0]) * dx + (trace[i][1] - trace[i - 1][1]) * dy;
                sum += BACK * Math.min(0, ahead) / Math.sqrt(len);
            }
            d[i] = sum;
        }
        return d;
    }

    @Override double step(int j, char c) {
        double[] r = row[j];
        int k = Text.fold(c) - 'a';
        path[j] = c;
        Arrays.fill(r, Double.NEGATIVE_INFINITY);
        if (k < 0 || k > 25) return Double.NEGATIVE_INFINITY;
        if (j == 1) return r[0] = near(k)[0];
        double[] up = row[j - 1];
        int before = Text.fold(path[j - 1]) - 'a';
        double max = Double.NEGATIVE_INFINITY;
        if (before == k) { // a double letter leaves no mark
            for (int i = 0; i <= n; i++) max = Math.max(max, r[i] = up[i]);
            return max;
        }
        double[] near = near(k), away = away(before, k);
        double from = up[0] - away[0];
        for (int i = 1; i <= n; i++) {
            r[i] = from + away[i - 1] + near[i];
            max = Math.max(max, r[i]);
            from = Math.max(from, up[i] - away[i]);
        }
        return max;
    }
}
