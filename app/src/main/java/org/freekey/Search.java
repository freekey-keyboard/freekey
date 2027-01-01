package org.freekey;

import java.util.Arrays;
import java.util.Map;

/** One search: what the finger did against words, sharing the work among words that start alike. */
abstract class Search {
    final LanguageModel model;
    final int n;              // the last column of row: everything the finger did is explained
    final double[][] row;     // [letters of the word so far][touches so far]: the best alignment
    final char[] path = new char[Text.MAX_WORD + 1];
    final double completion, prune;

    // The best words, kept sorted by score
    final String[] words;
    final double[] score, full;
    int size;
    double floor;

    Search(LanguageModel model, int n, double completion, double prune, int top) {
        this.model = model; this.n = n; this.completion = completion; this.prune = prune;
        words = new String[top];
        score = new double[top];
        full = new double[top];
        row = new double[Text.MAX_WORD + 1][n + 1];
        for (double[] r : row) Arrays.fill(r, Double.NEGATIVE_INFINITY);
    }

    void run(LanguageModel.Context c, double floor) {
        this.floor = floor;
        for (Map.Entry<String, Double> e : c.byChance) {
            double lp = Math.log(e.getValue());
            if (lp <= need()) break;
            word(e.getKey(), lp);
        }
        for (String w : model.strangers) if (!c.likely.containsKey(w)) word(w, Math.log(c.often(w)));
        for (int i = 0; i < model.bases.size(); i++) down(c, i, 0, 1, Double.NEGATIVE_INFINITY);
    }

    /** Aligns the j-th letter of a word (from 1) after those before it. Returns the best a longer word can still do. */
    abstract double step(int j, char c);

    /** How the finger did against this word alone, all of it explained. */
    double align(String w) {
        String k = BaseModel.key(w);
        for (int j = 1; j <= k.length(); j++) step(j, k.charAt(j - 1));
        return row[k.length()][n];
    }

    /** Called with every word that is looked at, of m letters. */
    void found(String w, int m, double lp) { }

    private double need() { return size == words.length ? Math.max(floor, score[size - 1]) : floor; }

    private void word(String w, double lp) {
        if (lp <= need()) return;
        String k = BaseModel.key(w);
        int m = k.length();
        if (m > Text.MAX_WORD) return;
        double any = Double.NEGATIVE_INFINITY;
        for (int j = 1; j <= m; j++) {
            double max = Math.max(any, step(j, k.charAt(j - 1)));
            if (max < prune || lp + max <= need()) return;
            if (j < m) any = Math.max(any, row[j][n] + completion);
        }
        if (model.complete(w)) add(w, lp + Math.max(any, row[m][n]), lp + row[m][n]);
        found(w, m, lp);
    }

    private void down(LanguageModel.Context c, int language, int node, int j, double any) {
        BaseModel b = model.bases.get(language);
        int[] own = model.uses.get(language);
        for (int x = b.child[node]; x != 0; x = b.sibling[x]) {
            double bound = Math.log(c.unigram[language] * b.best[x] + c.use * own[x]);
            if (bound <= need()) {
                if (own[node] > 0) continue;
                return; // costs are never positive, and the next siblings are rarer still
            }
            double max = Math.max(any, step(j, b.letter[x]));
            if (max < prune || bound + max <= need()) continue;
            double here = row[j][n];
            int w = b.word[x];
            if (w != BaseModel.NONE && !model.forgotten(b.words[w])) {
                double p = Math.log(c.unigram[language] * b.freq[w] + (own[x] > 0 ? c.often(b.words[w]) : 0));
                if (model.complete(b.words[w])) add(b.words[w], p + Math.max(any, here), p + here);
                found(b.words[w], j, p);
            }
            if (b.child[x] != 0 && j < Text.MAX_WORD) down(c, language, x, j + 1, Math.max(any, here + completion));
        }
    }

    private void add(String w, double s, double f) {
        if (s <= need()) return;
        int at = size;
        for (int i = 0; i < size; i++) if (words[i].equals(w)) { if (score[i] >= s) return; at = i; }
        if (at == size) { if (size < words.length) size++; else at = size - 1; }
        while (at > 0 && score[at - 1] < s) {
            words[at] = words[at - 1]; score[at] = score[at - 1]; full[at] = full[at - 1];
            at--;
        }
        words[at] = w; score[at] = s; full[at] = f;
    }
}
