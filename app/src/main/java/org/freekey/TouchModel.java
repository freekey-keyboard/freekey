package org.freekey;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Invisible predictive hitboxes.
 *
 * Every letter key is a 2D Gaussian centred on the key (sigma = half the key size), so with
 * no context the decision boundary is exactly the drawn key edge. The language model's
 * next-letter probability is added as a prior: likely letters grow, unlikely ones shrink.
 * The space bar takes part too, with the probability that the word ends here: that is where fast typing misses most.
 * Growth is capped (a key can steal at most GROW of its neighbour's size), so the centre
 * of every key always types that key. The keys look the same.
 *
 * It also learns where this user really touches each letter, from the words they confirm: the
 * Gaussian's centre moves there.
 */
final class TouchModel {
    private static final float GROW = 0.3f;    // max hitbox growth, fraction of key size, at strength 1
    private static final double SHARP = 2;     // a whole key away costs a correction 2 * SHARP
    private static final double LAMBDA = 0.3;  // weight of the language prior, at strength 1
    // the part of the prior shared by all letters alike: none is ever impossible
    private static final double EVEN = 0.1;
    // Cost of a candidate for a letter chosen exactly: the same but for the accent, any other
    private static final double ACCENT = -4, OTHER = -8;
    private static final double FARTHEST = -10;          // of a touch, however far

    private static final int DOUBT = 15;      // the key's own centre counts as this many touches
    private static final int MEMORY = 400;    // older touches fade, so that a new grip is learned too
    private static final float SHIFT = 0.25f; // the centre of a key moves by this much at most

    private static final int DRAWN = 26;      // the place of drawn words in leans, after the letters
    private static final double STEP = 0.25;  // keys between two points of a drawn word
    private static final int MAX_STEPS = 120; // longer ones get as many, wider apart
    private static final float NOWHERE = 99;  // where a letter without a key is, in keys

    private final HashMap<Character, Key> byChar = new HashMap<>();

    /**
     * One for each letter, and one for the ends of drawn words, whatever the letter: a sliding finger may lean
     * differently from a tapping one.
     */
    private final Lean[] leans = new Lean[DRAWN + 1];

    TouchModel() { Arrays.setAll(leans, i -> new Lean(0, 0, 0)); }

    /** How far from the centre of the key the finger lands, on average, in key sizes. */
    private static final class Lean {
        private float touches, x, y;

        Lean(float touches, float x, float y) { this.touches = touches; this.x = x; this.y = y; }

        void learn(float dx, float dy) {
            touches = Math.min(MEMORY, touches + 1);
            x += (dx - x) / touches;
            y += (dy - y) / touches;
        }

        float shiftX() { return shift(x); }
        float shiftY() { return shift(y); }
        private float shift(float mean) {
            return Math.max(-SHIFT, Math.min(SHIFT, mean * touches / (touches + DOUBT)));
        }
    }

    /** Which key a touch means. {@code hit} is the key drawn under the finger. */
    Key pick(List<Key> keys, Key hit, float x, float y, Map<Character, Double> next, float strength) {
        if (hit == null || !takesPart(hit) || next == null || strength <= 0) return hit;
        float grow = GROW * strength;
        double lambda = LAMBDA * strength;
        Key best = hit;
        double bestScore = score(hit, x, y, next, lambda);
        for (Key k : keys) {
            if (k == hit || !takesPart(k)) continue;
            // a wrong space breaks a word in two: letters may take from it, not the contrary
            if (hit.isLetter() && !k.isLetter()) continue;
            float gx = k.w / k.weight * grow, gy = k.h * grow;
            if (x < k.x - gx || x > k.x + k.w + gx || y < k.y - gy || y > k.y + k.h + gy) continue;
            double s = score(k, x, y, next, lambda);
            if (s > bestScore) { bestScore = s; best = k; }
        }
        return best;
    }

    /** Not the comma and the full stop: a space in their place turns the next space into a full stop. */
    private static boolean takesPart(Key k) { return k.isLetter() || k.code == ' '; }

    private double score(Key k, float x, float y, Map<Character, Double> next, double lambda) {
        Double p = next.get(Text.fold((char) k.code));
        return logGauss(k, x, y) + lambda * Math.log((1 - EVEN) * (p == null ? 0 : p) + EVEN / 26);
    }

    double logGauss(Key k, float x, float y) {
        int letter = Text.fold((char) k.code) - 'a';
        if (letter >= 0 && letter < DRAWN) {
            x -= leans[letter].shiftX() * k.w;
            y -= leans[letter].shiftY() * k.h;
        }
        // A wide key is as good as a normal one along all its length.
        double unit = k.w / k.weight, dx = Math.max(0, Math.abs(x - k.cx()) - (k.w - unit) / 2) / (0.5 * unit),
                dy = (y - k.cy()) / (0.5 * k.h);
        return -0.5 * (dx * dx + dy * dy);
    }

    /** Where a drawn word passes for each letter, in keys. */
    float[][] centres() {
        float[][] c = new float[26][];
        for (int i = 0; i < 26; i++) {
            Key k = byChar.get((char) ('a' + i));
            c[i] = k == null ? new float[]{NOWHERE, NOWHERE}
                    : new float[]{k.cx() / k.w + leans[DRAWN].shiftX(), k.cy() / k.h + leans[DRAWN].shiftY()};
        }
        return c;
    }

    /** The finger's path in keys, as evenly spaced points: how fast it moved does not matter. */
    float[][] trace(List<float[]> points) {
        Key q = byChar.get('q');
        double length = 0;
        for (int i = 1; i < points.size(); i++) length += distance(q, points.get(i - 1), points.get(i));
        int n = (int) Math.max(2, Math.min(MAX_STEPS, length / STEP));
        float[][] out = new float[n + 1][];
        float[] last = points.get(0), end = points.get(points.size() - 1);
        out[0] = new float[]{last[0] / q.w, last[1] / q.h};
        out[n] = new float[]{end[0] / q.w, end[1] / q.h};
        double done = 0;
        int at = 1;
        for (int i = 1; i < points.size(); i++) {
            float[] p = points.get(i);
            double d = distance(q, last, p);
            for (; at < n && at * length / n <= done + d; at++) {
                float u = (float) ((at * length / n - done) / d);
                out[at] = new float[]{(last[0] + (p[0] - last[0]) * u) / q.w, (last[1] + (p[1] - last[1]) * u) / q.h};
            }
            done += d;
            last = p;
        }
        for (; at < n; at++) out[at] = out[n]; // rounding
        return out;
    }

    private static double distance(Key q, float[] a, float[] b) {
        return Math.hypot((a[0] - b[0]) / q.w, (a[1] - b[1]) / q.h);
    }

    /** The user confirmed {@code word}, typed with these touches. */
    void learn(String word, List<float[]> touches) {
        String w = BaseModel.key(word);
        if (w.length() != touches.size()) return; // letters missed or added: no telling which touch is which
        for (int i = 0; i < w.length(); i++) {
            char c = Text.fold(w.charAt(i));
            if (c >= 'a' && c <= 'z') learn(leans[c - 'a'], c, touches.get(i));
        }
    }

    /** The user accepted {@code word}, drawn with this path: only its ends are surely meant for a letter. */
    void learnDrawn(String word, List<float[]> path) {
        String w = BaseModel.key(word);
        learn(leans[DRAWN], w.charAt(0), path.get(0));
        learn(leans[DRAWN], w.charAt(w.length() - 1), path.get(path.size() - 1));
    }

    private void learn(Lean lean, char letter, float[] t) {
        Key k = byChar.get(Text.fold(letter));
        if (t == null || k == null) return;
        float dx = (t[0] - k.cx()) / k.w, dy = (t[1] - k.cy()) / k.h;
        if (Math.abs(dx) <= 1 && Math.abs(dy) <= 1) lean.learn(dx, dy); // farther is a slip, not a habit
    }

    /** What was learned, as lines of the user's file; no typed text can be told from it. */
    String snapshot() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < leans.length; i++) { // DRAWN takes the character after z
            Lean l = leans[i];
            if (l.touches > 0)
                sb.append("t\t").append((char) ('a' + i)).append('\t').append(l.touches).append('\t').append(l.x)
                        .append('\t').append(l.y).append('\n');
        }
        return sb.toString();
    }

    /** Replaces what was learned with the lines of {@link #snapshot} found in the user's file. */
    void load(String file) {
        Arrays.setAll(leans, i -> new Lean(0, 0, 0));
        for (String line : file.split("\n")) {
            String[] f = line.split("\t");
            if (f.length != 5 || !f[0].equals("t") || f[1].length() != 1 || f[1].charAt(0) < 'a'
                    || f[1].charAt(0) > 'a' + DRAWN) continue;
            try {
                float n = Float.parseFloat(f[2]), dx = Float.parseFloat(f[3]), dy = Float.parseFloat(f[4]);
                if (n > 0 && Math.abs(dx) <= 1 && Math.abs(dy) <= 1)
                    leans[f[1].charAt(0) - 'a'] = new Lean(Math.min(n, MEMORY), dx, dy);
            } catch (NumberFormatException ignored) { /* skip a corrupted line */ }
        }
    }

    void setKeys(List<List<Key>> rows) {
        byChar.clear();
        for (List<Key> row : rows)
            for (Key k : row)
                if (takesPart(k)) byChar.put(Text.fold((char) k.code), k);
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
