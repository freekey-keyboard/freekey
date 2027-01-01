package org.freekey;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * For each point of a swipe, P of each letter or of none: a convolution, then a GRU each way. Trained off the
 * device on swipes of volunteers (dict/swipe); float weights, big-endian, as dict/swipe/export.py writes
 * them. Any thread may use it.
 */
final class SwipeModel {
    static final int LETTERS = 27; // 0: no letter, then a to z
    private static final int IN = 4, WIDE = 5; // what the convolution reads: features of a point, points
    private final int c, h; // what it says of each point; the memory of the GRUs
    private final float[] conv, convBias, out, outBias;
    private final float[][] ih = new float[2][], hh = new float[2][], ihBias = new float[2][], hhBias = new float[2][];

    SwipeModel(InputStream in) throws IOException {
        DataInputStream d = new DataInputStream(new BufferedInputStream(in, 1 << 16));
        c = d.readInt(); h = d.readInt();
        conv = NeuralModel.floats(d, c * IN * WIDE);
        convBias = NeuralModel.floats(d, c);
        for (int way = 0; way < 2; way++) {
            ih[way] = NeuralModel.floats(d, 3 * h * c);
            hh[way] = NeuralModel.floats(d, 3 * h * h);
            ihBias[way] = NeuralModel.floats(d, 3 * h);
            hhBias[way] = NeuralModel.floats(d, 3 * h);
        }
        out = NeuralModel.floats(d, LETTERS * 2 * h);
        outBias = NeuralModel.floats(d, LETTERS);
    }

    /**
     * ln P of [point][letter]; the points in keys from the middle of q, x to the right and y down, as
     * TouchModel.trace spaces them.
     */
    float[][] letters(float[][] trace) {
        float[][] x = convolve(features(trace)), both = new float[trace.length][2 * h],
                lp = new float[trace.length][LETTERS];
        for (int way = 0; way < 2; way++) read(x, way, both);
        for (int i = 0; i < lp.length; i++) {
            times(out, outBias, both[i], lp[i]);
            logSoftmax(lp[i]);
        }
        return lp;
    }

    /** Where each point is and where it goes: as features() in dict/swipe/train.py. */
    private static float[][] features(float[][] trace) {
        int t = trace.length;
        float[][] f = new float[t][IN];
        for (int i = 0; i < t; i++) {
            float[] a = trace[i > 0 ? i - 1 : 0], b = trace[i < t - 1 ? i + 1 : t - 1];
            float k = i > 0 && i < t - 1 ? 2 : 4;
            f[i][0] = (trace[i][0] - 4.5f) / 4.5f;
            f[i][1] = trace[i][1] - 1;
            f[i][2] = (b[0] - a[0]) * k;
            f[i][3] = (b[1] - a[1]) * k;
        }
        return f;
    }

    private float[][] convolve(float[][] f) {
        int t = f.length;
        float[][] x = new float[t][c];
        for (int i = 0; i < t; i++)
            for (int o = 0; o < c; o++) {
                float s = convBias[o];
                for (int g = 0; g < IN; g++)
                    for (int k = 0; k < WIDE; k++) {
                        int at = i + k - WIDE / 2;
                        if (at >= 0 && at < t) s += conv[(o * IN + g) * WIDE + k] * f[at][g];
                    }
                x[i][o] = Math.max(0, s);
            }
        return x;
    }

    /**
     * Runs a GRU over the points, forwards (0) or backwards (1), and puts what it remembers at each in
     * its half of {@code both}.
     */
    private void read(float[][] x, int way, float[][] both) {
        int t = x.length;
        float[] state = new float[h], gi = new float[3 * h], gh = new float[3 * h];
        for (int n = 0; n < t; n++) {
            int i = way == 0 ? n : t - 1 - n;
            times(ih[way], ihBias[way], x[i], gi);
            times(hh[way], hhBias[way], state, gh);
            for (int j = 0; j < h; j++) { // PyTorch's GRU: reset, update, new
                float r = NeuralModel.sigmoid(gi[j] + gh[j]), z = NeuralModel.sigmoid(gi[h + j] + gh[h + j]);
                float m = (float) Math.tanh(gi[2 * h + j] + r * gh[2 * h + j]);
                state[j] = (1 - z) * m + z * state[j];
            }
            System.arraycopy(state, 0, both[i], way * h, h);
        }
    }

    private static void logSoftmax(float[] v) {
        float max = Float.NEGATIVE_INFINITY;
        for (float x : v) max = Math.max(max, x);
        double z = 0;
        for (float x : v) z += Math.exp(x - max);
        float log = max + (float) Math.log(z);
        for (int k = 0; k < v.length; k++) v[k] -= log;
    }

    /** y = m x + bias, m with as many columns as x has values. */
    private static void times(float[] m, float[] bias, float[] x, float[] y) {
        int n = x.length, four = n & ~3;
        for (int r = 0; r < y.length; r++) {
            float s0 = bias[r], s1 = 0, s2 = 0, s3 = 0; // four sums at once: each addition need not wait for the last
            int o = r * n, k = 0;
            for (; k < four; k += 4) {
                s0 += m[o + k] * x[k];
                s1 += m[o + k + 1] * x[k + 1];
                s2 += m[o + k + 2] * x[k + 2];
                s3 += m[o + k + 3] * x[k + 3];
            }
            for (; k < n; k++) s0 += m[o + k] * x[k];
            y[r] = s0 + s1 + s2 + s3;
        }
    }
}
