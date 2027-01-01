package org.freekey;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * The read-only part of a language: words with their frequency, which words follow which, and a trie to search them.
 * Built by dict/build.sh; plain arrays, because a phone has to hold more than 100,000 words and read them quickly.
 *
 * A word's key is its lowercase form without apostrophes, so "dont" finds "don't".
 */
final class BaseModel {
    static final int NONE = -1;

    final String[] words;       // as they should be written ("Paris"), most frequent first
    final float[] freq;         // probability of each word out of context
    final Set<String> elided = new HashSet<>(); // beginnings such as "d'", that some word completes
    final Set<String> beginnings = new HashSet<>(); // the same with their capitals: "bell'", "John'"
    final Set<String> endings = new HashSet<>(); // what completes them, such as the "t" of "don't"
    final int start;            // the context "start of a sentence"
    private final long[] contexts;    // one to three words, see followers(); sorted
    private final int[] from, next;   // what follows each: word | -16 ln P << 24, most likely first

    // Trie. Node 0 is the root; a node's children are linked through sibling, most promising first.
    final char[] letter;
    final int[] child, sibling, word;
    final float[] best, sum;    // highest and total frequency of the words from this node down

    BaseModel(InputStream raw) throws IOException {
        DataInputStream in = new DataInputStream(new BufferedInputStream(raw, 1 << 16));
        int n = in.readInt();
        start = n;
        words = new String[n];
        freq = new float[n];
        for (int i = 0; i < n; i++) {
            words[i] = in.readUTF();
            freq[i] = in.readFloat() / 1e6f;
            int ap = words[i].lastIndexOf('\'') + 1;
            if (ap > 0 && ap < words[i].length()) {
                elided.add(words[i].substring(0, ap).toLowerCase(Locale.ROOT));
                beginnings.add(words[i].substring(0, ap));
                endings.add(words[i].substring(ap).toLowerCase(Locale.ROOT));
            }
        }
        contexts = new long[in.readInt()];
        from = new int[contexts.length + 1];
        next = new int[in.readInt()];
        // By place of the byte, all the lowest ones first: the package compresses them a third better.
        for (int b = 0; b < 64; b += 8) {
            byte[] at = bytes(in, contexts.length);
            for (int c = 0; c < at.length; c++) contexts[c] |= (at[c] & 0xFFL) << b;
        }
        for (int b = 0; b < 16; b += 8) {
            byte[] at = bytes(in, contexts.length);
            for (int c = 0; c < at.length; c++) from[c + 1] |= (at[c] & 0xFF) << b;
        }
        for (int b = 0; b < 32; b += 8) {
            byte[] at = bytes(in, next.length);
            for (int i = 0; i < at.length; i++) next[i] |= (at[i] & 0xFF) << b;
        }
        for (int c = 0; c < contexts.length; c++) from[c + 1] += from[c];

        int size = in.readInt(); // trie nodes, then the words sorted by key
        letter = new char[size];
        child = new int[size];
        sibling = new int[size];
        word = new int[size];
        best = new float[size];
        sum = new float[size];
        Arrays.fill(word, NONE);
        int[] parent = new int[size], path = new int[64]; // path: the nodes of the word before; no key is that long
        int nodes = 1;
        String previous = "";
        for (int i = 0; i < n; i++) {
            int w = in.readInt();
            String k = key(words[w]);
            int same = 0, max = Math.min(k.length(), previous.length());
            while (same < max && k.charAt(same) == previous.charAt(same)) same++;
            if (same == k.length()) same--; // same key as the word before (it's, its): a leaf of its own
            for (int d = same; d < k.length(); d++) {
                int x = nodes++;
                letter[x] = k.charAt(d);
                parent[x] = path[d];
                // When a leaf repeats a key, longer words keep growing from the first node.
                if (!k.equals(previous)) path[d + 1] = x;
                if (d == k.length() - 1) { word[x] = w; best[x] = sum[x] = freq[w]; }
            }
            previous = k;
        }
        link(parent, nodes);
    }

    /**
     * Sums up each node into its parent, then puts the children of each in order. A parent always
     * comes before its children.
     */
    private void link(int[] parent, int nodes) {
        for (int x = nodes - 1; x > 0; x--) {
            int p = parent[x];
            best[p] = Math.max(best[p], best[x]);
            sum[p] += sum[x];
        }
        for (int x = nodes - 1; x > 0; x--) { // best is final now: insert in order
            int p = parent[x], at = child[p];
            if (at == 0 || best[at] <= best[x]) { sibling[x] = at; child[p] = x; continue; }
            while (sibling[at] != 0 && best[sibling[at]] > best[x]) at = sibling[at];
            sibling[x] = sibling[at];
            sibling[at] = x;
        }
    }

    private static byte[] bytes(DataInputStream in, int n) throws IOException {
        byte[] b = new byte[n];
        in.readFully(b);
        return b;
    }

    static String key(String word) { return word.replace("'", "").toLowerCase(Locale.ROOT); }

    /** The word written exactly like this, ignoring case; NONE if unknown. */
    int find(String w) {
        return word[leaf(w)];
    }

    /** Its node, or 0. */
    private int leaf(String w) {
        String k = key(w);
        int x = node(k, k.length());
        while (x > 0 && (word[x] == NONE || !words[word[x]].equalsIgnoreCase(w))) x = sameKey(x);
        return x;
    }

    /** Adds {@code n} to the sums of the nodes on the way to a known word. */
    void add(String w, int n, int[] sums) {
        String k = key(w);
        for (int i = 1; i < k.length(); i++) sums[node(k, i)] += n;
        sums[leaf(w)] += n;
    }

    /** The most frequent word with this key; NONE if unknown. */
    int findKey(String key) {
        int found = NONE;
        for (int x = node(key, key.length()); x > 0; x = sameKey(x))
            if (word[x] != NONE && (found == NONE || freq[word[x]] > freq[found])) found = word[x];
        return found;
    }

    /** The first node spelling the first {@code n} letters of this key, or 0. */
    private int node(String key, int n) {
        int x = 0;
        for (int i = 0; i < n; i++) {
            int c = child[x];
            // Only a repeated key gives two siblings the same letter; the one with children is the way down.
            while (c != 0 && (letter[c] != key.charAt(i) || i < key.length() - 1 && child[c] == 0)) c = sibling[c];
            if (c == 0) return 0;
            x = c;
        }
        return x;
    }

    private int sameKey(int x) {
        char c = letter[x];
        do x = sibling[x]; while (x != 0 && letter[x] != c);
        return x;
    }

    /** Called with every word known to follow a context, and its probability. */
    interface Follower { void take(int word, double p); }

    /**
     * What follows the last {@code n} of these words, for {@link #each}; NONE if unknown.
     * A context is known by the ids of its words, 20 bits each; all but the last plus one, so that 0 means no word.
     */
    int followers(int[] words, int n) {
        long key = 0;
        for (int i = words.length - n; i < words.length; i++) {
            if (words[i] == NONE) return NONE;
            key = key << 20 | words[i] + (i < words.length - 1 ? 1 : 0);
        }
        return Math.max(NONE, Arrays.binarySearch(contexts, key));
    }

    void each(int list, Follower f) {
        for (int i = from[list]; i < from[list + 1]; i++)
            f.take(next[i] & 0xFFFFFF, Math.exp((next[i] >>> 24) / -16.0));
    }
}
