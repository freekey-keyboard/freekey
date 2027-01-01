package org.freekey;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * A word LSTM: P of the next word after the text before, for the words it knows. Trained off the device on the
 * same text as the dictionary (dict/neural): int8 weights with a scale per row, big-endian, as
 * dict/neural/export.py writes them. {@link #ids} and {@link #known} may run on any thread; {@link #think} is
 * slow, and only one thread runs it at a time.
 */
final class NeuralModel {
    // ids: the start of a sentence, a word it does not know, its first word
    private static final int START = 0, UNKNOWN = 1, FIRST = 2;
    // how many of its likeliest words are offered to the dictionaries. Not final: dict/Eval tunes it
    static int TOP = 3000;

    final String[] words; // by id, most frequent first

    // As PyTorch's LSTM names them: v words, e numbers for each and for the output, h for the memory
    private final int v, e, h;
    private final HashMap<String, Integer> raw = new HashMap<>(); // lowercase form -> id
    private final byte[] emb;
    private final float[] embScale, bias, wih, whh, b, whr;
    private final float[][] zero;

    private final Map<List<Integer>, float[][]> states = LanguageModel.recent(512); // output and memory after some ids
    // its own lock: known() never waits for think()
    private final Map<List<Integer>, Next> thought = LanguageModel.recent(32);

    /**
     * What comes after some text: P of each word (0 for the start of a sentence and the unknown word), and
     * the likeliest words first.
     */
    record Next(float[] p, int[] top) { }

    NeuralModel(InputStream in) throws IOException {
        DataInputStream d = new DataInputStream(new BufferedInputStream(in, 1 << 16));
        v = d.readInt(); e = d.readInt(); h = d.readInt();
        words = new String[v];
        for (int i = 0; i < v; i++) words[i] = d.readUTF();
        for (int i = d.readInt(); i > 0; i--) raw.put(d.readUTF(), d.readInt());
        emb = new byte[v * e];
        d.readFully(emb);
        embScale = floats(d, v);
        bias = floats(d, v);
        wih = matrix(d, 4 * h, e);
        whh = matrix(d, 4 * h, e);
        b = floats(d, 4 * h);
        whr = matrix(d, e, h);
        zero = new float[][]{new float[e], new float[h]};
    }

    private static float[] floats(DataInputStream d, int n) throws IOException {
        float[] f = new float[n];
        for (int i = 0; i < n; i++) f[i] = d.readFloat();
        return f;
    }

    private static float[] matrix(DataInputStream d, int rows, int cols) throws IOException {
        byte[] q = new byte[rows * cols];
        d.readFully(q);
        float[] m = new float[q.length];
        for (int r = 0; r < rows; r++) {
            float s = d.readFloat();
            for (int k = 0; k < cols; k++) m[r * cols + k] = q[r * cols + k] * s;
        }
        return m;
    }

    /**
     * The ids of a text, read as the corpus was (dict/Count.tokens), a sentence a line, but for the compounds
     * this network does not list.
     */
    int[] ids(String text) {
        ArrayList<Integer> out = new ArrayList<>();
        out.add(START);
        int n = text.length(), i = 0;
        while (i < n) {
            char c = text.charAt(i);
            if (Character.isLetter(c)) {
                int s = i;
                while (i < n && (Character.isLetter(text.charAt(i)) || "'’`´".indexOf(text.charAt(i)) >= 0)) i++;
                String w = Text.lower(text.substring(s, i).replace('’', '\'').replace('`', '\'').replace('´', '\''));
                Integer x = raw.get(w);
                int ap = w.indexOf('\'') + 1;
                Integer head = x == null && ap > 1 ? raw.get(w.substring(0, ap)) : null;
                if (x == null && head != null && words[head].endsWith("'")) { // an unlisted compound: its two halves
                    out.add(head);
                    out.add(raw.getOrDefault(w.substring(ap), UNKNOWN));
                } else out.add(x == null ? UNKNOWN : x);
            } else {
                if (".!?:\n".indexOf(c) >= 0 && out.get(out.size() - 1) != START) out.add(START);
                i++;
            }
        }
        int[] a = new int[out.size()];
        for (int k = 0; k < a.length; k++) a[k] = out.get(k);
        return a;
    }

    private static List<Integer> key(int[] ids) {
        List<Integer> k = new ArrayList<>(ids.length);
        for (int x : ids) k.add(x);
        return k;
    }

    /** What comes after these ids if it is already thought, else null. */
    Next known(int[] ids) {
        synchronized (thought) { return thought.get(key(ids)); }
    }

    /** What comes after these ids. Slow: a few milliseconds a word on a computer. */
    synchronized Next think(int[] ids) {
        Next n = known(ids);
        if (n != null) return n;
        List<Integer> k = key(ids);
        float[] p = softmax(state(ids, k)[0]);
        n = new Next(p, top(p, TOP));
        synchronized (thought) { thought.put(k, n); }
        return n;
    }

    private float[][] state(int[] ids, List<Integer> k) {
        float[][] s = states.get(k);
        if (s != null) return s;
        int n = ids.length - 1;
        s = step(n == 0 ? zero : state(Arrays.copyOf(ids, n), k.subList(0, n)), ids[n]);
        states.put(new ArrayList<>(k), s);
        return s;
    }

    private float[][] step(float[][] s, int x) {
        float[] in = new float[e], g = new float[4 * h], c = new float[h], full = new float[h], out = new float[e];
        float sc = embScale[x];
        for (int k = 0; k < e; k++) in[k] = emb[x * e + k] * sc;
        float[] hp = s[0];
        for (int r = 0; r < 4 * h; r++) {
            float sum = b[r];
            int o = r * e;
            for (int k = 0; k < e; k++) sum += wih[o + k] * in[k] + whh[o + k] * hp[k];
            g[r] = sum;
        }
        for (int j = 0; j < h; j++) {
            float i = sigmoid(g[j]), f = sigmoid(g[h + j]), u = (float) Math.tanh(g[2 * h + j]),
                    o = sigmoid(g[3 * h + j]);
            c[j] = f * s[1][j] + i * u;
            full[j] = o * (float) Math.tanh(c[j]);
        }
        for (int r = 0; r < e; r++) {
            float sum = 0;
            for (int j = 0; j < h; j++) sum += whr[r * h + j] * full[j];
            out[r] = sum;
        }
        return new float[][]{out, c};
    }

    private static float sigmoid(float x) { return (float) (1 / (1 + Math.exp(-x))); }

    private float[] softmax(float[] hp) {
        float[] p = new float[v];
        float max = Float.NEGATIVE_INFINITY;
        for (int i = FIRST; i < v; i++) {
            int o = i * e;
            float f = 0; // int8 row against a vector: scaled once per row
            for (int k = 0; k < e; k++) f += emb[o + k] * hp[k];
            p[i] = bias[i] + embScale[i] * f;
            if (p[i] > max) max = p[i];
        }
        double z = 0;
        for (int i = FIRST; i < v; i++) z += p[i] = (float) Math.exp(p[i] - max);
        for (int i = FIRST; i < v; i++) p[i] /= z;
        return p;
    }

    /** The ids of the n likeliest words, the likeliest first. */
    private int[] top(float[] p, int n) {
        PriorityQueue<Integer> q = new PriorityQueue<>(n + 1, (a, c) -> Float.compare(p[a], p[c]));
        for (int i = FIRST; i < v; i++) {
            if (q.size() == n && p[i] <= p[q.peek()]) continue;
            q.add(i);
            if (q.size() > n) q.poll();
        }
        int[] out = new int[q.size()];
        for (int i = out.length - 1; i >= 0; i--) out[i] = q.poll();
        return out;
    }
}
