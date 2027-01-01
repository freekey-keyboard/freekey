import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.LongUnaryOperator;
import java.util.zip.GZIPInputStream;

/**
 * Corpus counts for the language models. See build.sh.
 *   java Count.java tokens corpus.gz tokens.tsv
 *   java Count.java ngrams corpus.gz vocab.tsv out.bin worth
 * tokens.tsv: token, occurrences, those all in capitals, those inside a sentence with a capital.
 * vocab.tsv: display form, count; then "=" lines: raw token, display form.
 */
public class Count {
    /** Letters with apostrophes inside or at the end; null marks the start of a sentence. */
    static void tokens(String line, List<String> out) {
        out.clear();
        out.add(null);
        int n = line.length(), i = 0;
        while (i < n) {
            char c = line.charAt(i);
            if (Character.isLetter(c)) {
                int s = i;
                while (i < n && (Character.isLetter(line.charAt(i)) || isApostrophe(line.charAt(i)))) i++;
                out.add(line.substring(s, i).replace('’', '\'').replace('`', '\'').replace('´', '\''));
            } else {
                if ((c == '.' || c == '!' || c == '?' || c == ':') && out.get(out.size() - 1) != null) out.add(null);
                i++;
            }
        }
    }

    static boolean isApostrophe(char c) { return c == '\'' || c == '’' || c == '`' || c == '´'; }

    static void read(String gz, Consumer<List<String>> line) throws IOException {
        List<String> t = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(new FileInputStream(gz), 1 << 20), StandardCharsets.UTF_8), 1 << 20)) {
            String previous = "";
            for (String s; (s = r.readLine()) != null; ) {
                if (s.equals(previous)) continue;
                previous = s;
                tokens(s, t);
                line.accept(t);
            }
        } catch (EOFException e) { /* a partial download is fine */ }
    }

    public static void main(String[] a) throws Exception {
        if (a[0].equals("tokens")) countTokens(a[1], a[2]);
        else countNgrams(a[1], a[2], a[3], Double.parseDouble(a[4]));
    }

    static void countTokens(String gz, String out) throws IOException {
        HashMap<String, int[]> m = new HashMap<>();
        long[] lines = {0};
        read(gz, t -> {
            for (int i = 0; i < t.size(); i++) {
                String w = t.get(i);
                if (w == null || w.length() > 30) continue;
                String lo = w.toLowerCase(Locale.ROOT);
                int[] c = m.computeIfAbsent(lo, k -> new int[4]);
                c[0]++;
                boolean caps = w.length() > 1 && w.equals(w.toUpperCase(Locale.ROOT));
                if (caps) c[1]++;
                else if (t.get(i - 1) != null) { c[2]++; if (Character.isUpperCase(w.charAt(0))) c[3]++; }
            }
            if (++lines[0] % 2_000_000 == 0 && m.size() > 6_000_000) m.values().removeIf(c -> c[0] < 2);
        });
        try (PrintWriter w = new PrintWriter(out, StandardCharsets.UTF_8)) {
            m.forEach((k, c) -> {
                if (c[0] >= 5) w.println(k + "\t" + c[0] + "\t" + c[1] + "\t" + c[2] + "\t" + c[3]);
            });
        }
        System.err.println(lines[0] + " lines, " + m.size() + " tokens");
    }

    // ------------------------------------------------------------ n-grams

    /** Open-addressing long -> int counter: the maps are too big for boxed objects. */
    static final class Counter {
        long[] k = new long[1 << 22];
        int[] v = new int[1 << 22];
        int size;
        void add(long key, int n) {
            int i = slot(key);
            if (v[i] == 0) { k[i] = key; size++; }
            v[i] += n;
            if (size * 10L > k.length * 7L) grow();
        }
        int slot(long key) {
            int m = k.length - 1, i = (int) ((key * 0x9E3779B97F4A7C15L) >>> 32) & m;
            while (v[i] != 0 && k[i] != key) i = i + 1 & m;
            return i;
        }
        int get(long key) { return v[slot(key)]; }
        /**
         * Doubles the table; a huge one first forgets what was seen only once, and doubles only if that was not enough.
         */
        void grow() {
            long[] ok = k; int[] ov = v;
            int min = ok.length >= 1 << 26 ? 2 : 1, keep = 0;
            for (int x : ov) if (x >= min) keep++;
            int n = keep * 10L > ok.length * 5L ? ok.length * 2 : ok.length;
            k = new long[n]; v = new int[n]; size = 0;
            for (int i = 0; i < ok.length; i++) if (ov[i] >= min) {
                int s = slot(ok[i]);
                k[s] = ok[i];
                v[s] = ov[i];
                size++;
            }
        }
    }

    static void countNgrams(String gz, String vocab, String out, double worth) throws IOException {
        List<String> words = new ArrayList<>();
        List<Long> counts = new ArrayList<>();
        HashMap<String, Integer> id = new HashMap<>(), raw = new HashMap<>();
        for (String l : Files.readAllLines(Path.of(vocab))) {
            String[] f = l.split("\t");
            if (f[0].equals("=")) { raw.put(f[1], id.get(f[2])); continue; }
            id.put(f[0], words.size());
            raw.put(f[0].toLowerCase(Locale.ROOT), words.size());
            words.add(f[0]);
            counts.add(Long.parseLong(f[1]));
        }
        int n = words.size(), start = n; // the id after the last word is the start of a sentence
        // After "l'amico" the context is "amico"; the elided half is also a context of its own ("l'" -> "amico").
        int[] context = new int[n + 1], head = new int[n], tail = new int[n];
        context[start] = start;
        for (int i = 0; i < n; i++) {
            String w = words.get(i);
            int ap = w.lastIndexOf('\'');
            boolean compound = ap > 0 && ap < w.length() - 1;
            Integer h = compound ? raw.get(w.substring(0, ap + 1).toLowerCase(Locale.ROOT)) : null;
            Integer t = compound && elided(words, h) ? raw.get(w.substring(ap + 1).toLowerCase(Locale.ROOT)) : null;
            head[i] = h == null ? -1 : h;
            tail[i] = t == null ? -1 : t;
            context[i] = t == null ? i : t;
        }
        Sequences sequences = (gz2, seen) -> read(gz2, t -> {
            int p1 = -1, p2 = -1, p3 = -1; // the previous word, the one before, the one before that
            for (String w : t) {
                if (w == null) { p3 = p2 = -1; p1 = start; continue; }
                String lo = w.toLowerCase(Locale.ROOT);
                Integer x = raw.get(lo), h = null, r = null;
                if (x != null) {
                    seen.take(p3, p2, p1, x);
                    if (tail[x] >= 0) seen.take(p2, p1, head[x], tail[x]);
                } else if (lo.indexOf('\'') > 0) { // an unlisted compound: its two halves
                    int ap = lo.indexOf('\'') + 1;
                    h = raw.get(lo.substring(0, ap));
                    r = elided(words, h) ? raw.get(lo.substring(ap)) : null;
                    if (h != null) seen.take(p3, p2, p1, h);
                    if (h != null && r != null) seen.take(p2, p1, h, r);
                }
                if (x == null && (h == null || r == null)) { p3 = p2 = p1 = -1; continue; }
                p3 = x == null ? p1 : p2;
                p2 = x == null ? h : p1;
                p1 = context[x == null ? r : x];
            }
        });
        Counter two = new Counter(), three = new Counter(), four = new Counter(); // context << 20 | word
        sequences.read(gz, (p3, p2, p1, x) -> {
            if (p1 >= 0) two.add((long) p1 << 20 | x, 1);
            if (p1 >= 0 && p2 >= 0) three.add((long) (p2 + 1) << 40 | (long) p1 << 20 | x, 1);
        });
        // Three words and the next do not fit in a long: the slot of the three stands for them. Rare ones
        // would only fill the memory.
        sequences.read(gz, (p3, p2, p1, x) -> {
            if (p1 < 0 || p2 < 0 || p3 < 0) return;
            int slot = three.slot((long) (p3 + 1) << 40 | (long) p2 << 20 | p1);
            if (three.v[slot] >= CONTEXT) four.add((long) slot << 20 | x, 1);
        });
        System.err.println("two words " + two.size + ", three " + three.size + ", four " + four.size);
        write(out, words, counts, two, three, four, worth);
    }

    /**
     * True for "l'", which another word completes; false for "you'", another way to write
     * "you": "re" does not follow it.
     */
    static boolean elided(List<String> words, Integer head) { return head != null && words.get(head).endsWith("'"); }

    /** Called with every word of the corpus after the three before it; -1: unknown. */
    interface Seen { void take(int p3, int p2, int p1, int x); }
    interface Sequences { void read(String gz, Seen seen) throws IOException; }

    static final int CONTEXT = 15; // the fewest times three words are met to be a context

    /**
     * Format, read by BaseModel: int words; for each: UTF text, float count per million. int contexts, int
     * entries; for the contexts, sorted: all the long keys (see BaseModel.followers), all the short sizes, all
     * the int entries, word | -16 ln P << 24, each of the three split by byte, the lowest bytes first. int trie
     * nodes; the words sorted by key.
     */
    static void write(String out, List<String> words, List<Long> counts, Counter two, Counter three, Counter four,
            double worth) throws IOException {
        double total = 0;
        for (long c : counts) total += c;
        try (DataOutputStream o = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(out)))) {
            o.writeInt(words.size());
            float[] frequency = new float[words.size()];
            for (int i = 0; i < frequency.length; i++) {
                frequency[i] = (float) (counts.get(i) / total);
                o.writeUTF(words.get(i));
                o.writeFloat((float) (counts.get(i) * 1e6 / total));
            }
            Kept kept = new Kept(frequency, worth);
            kept.add(1, two, k -> k >>> 20);
            kept.add(2, three, k -> k >>> 20);
            kept.add(3, four, k -> three.k[(int) (k >>> 20)] + (1 << 20));
            kept.write(o);
            Integer[] order = new Integer[words.size()];
            for (int i = 0; i < order.length; i++) order[i] = i;
            String[] key = new String[words.size()];
            for (int i = 0; i < key.length; i++) key[i] = words.get(i).replace("'", "").toLowerCase(Locale.ROOT);
            Arrays.sort(order, Comparator.comparing(i -> key[i])); // stable: equal keys stay most frequent first
            int nodes = 1;
            String previous = "";
            for (int i : order) {
                int same = 0, max = Math.min(key[i].length(), previous.length());
                while (same < max && key[i].charAt(same) == previous.charAt(same)) same++;
                nodes += Math.max(1, key[i].length() - same);
                previous = key[i];
            }
            o.writeInt(nodes);
            for (int i : order) o.writeInt(i);
        }
    }

    /**
     * The sequences worth a place: those that foresee a word much better than they would without their first word. A
     * list never takes the whole probability: what it leaves (DISCOUNT for each word met, and all the words left out)
     * goes to the shorter sequence, so one met a few times counts for little.
     */
    static final class Kept {
        static final double DISCOUNT = 0.5;
        static final int LEAST = 3, LONGEST = 300; // LONGEST: a phone goes through the whole list at every word

        final float[] frequency;
        final double worth; // the larger, the smaller the file
        final TreeMap<Long, List<Integer>> lists = new TreeMap<>(); // context: word | -16 ln P << 24
        final HashMap<Long, Double> left = new HashMap<>();         // context: the probability its list leaves
        // context << 20 | word, for contexts of one or two words: 1 - 16 ln P
        final Counter cost = new Counter();

        Kept(float[] frequency, double worth) { this.frequency = frequency; this.worth = worth; }

        /** P(word | context) for a phone that has only what was kept so far. {@code n}: the words of the context. */
        double p(long context, int n, int word) {
            if (n == 0) return frequency[word];
            double shorter = p(shorter(context, n), n - 1, word);
            if (!left.containsKey(context)) return shorter;
            int c = cost.get(context << 20 | word);
            return (c == 0 ? 0 : p(c - 1)) + left.get(context) * shorter;
        }

        static double p(int cost) { return Math.exp(cost / -16.0); }
        static long shorter(long context, int n) { return context & (1L << 20 * (n - 1)) - 1; }

        void add(int n, Counter seen, LongUnaryOperator context) {
            Counter total = new Counter(), kinds = new Counter();
            for (int i = 0; i < seen.k.length; i++) if (seen.v[i] > 0) {
                long c = context.applyAsLong(seen.k[i]);
                total.add(c, seen.v[i]);
                kinds.add(c, 1);
            }
            TreeMap<Long, List<Integer>> now = new TreeMap<>();
            for (int i = 0; i < seen.k.length; i++) if (seen.v[i] >= LEAST) {
                long c = context.applyAsLong(seen.k[i]);
                int word = (int) (seen.k[i] & 0xFFFFF);
                double all = total.get(c), own = (seen.v[i] - DISCOUNT) / all;
                double without = DISCOUNT * kinds.get(c) / all * p(shorter(c, n), n - 1, word);
                if (seen.v[i] * Math.log(1 + own / without) < worth) continue;
                int q = (int) Math.min(255, Math.ceil(-16 * Math.log(own))); // rounds P down: a list never exceeds 1
                now.computeIfAbsent(c, k -> new ArrayList<>()).add(word | q << 24);
            }
            int size = 0;
            for (Map.Entry<Long, List<Integer>> e : now.entrySet()) {
                List<Integer> l = e.getValue();
                // the likeliest first
                l.sort(Comparator.comparing((Integer x) -> x >>> 24).thenComparing(x -> x & 0xFFFFFF));
                if (l.size() > LONGEST) l.subList(LONGEST, l.size()).clear();
                double rest = 1;
                for (int x : l) {
                    rest -= p(x >>> 24);
                    if (n < 3) cost.add(e.getKey() << 20 | x & 0xFFFFFF, (x >>> 24) + 1);
                }
                left.put(e.getKey(), rest);
                size += l.size();
            }
            lists.putAll(now);
            System.err.println("after " + n + " words: " + size + " in " + now.size() + " contexts");
        }

        /** By place of the byte, as BaseModel reads them. */
        void write(DataOutputStream o) throws IOException {
            List<Integer> all = new ArrayList<>();
            lists.values().forEach(all::addAll);
            o.writeInt(lists.size());
            o.writeInt(all.size());
            for (int b = 0; b < 64; b += 8) for (long context : lists.keySet()) o.write((int) (context >>> b));
            for (int b = 0; b < 16; b += 8) for (List<Integer> l : lists.values()) o.write(l.size() >>> b);
            for (int b = 0; b < 32; b += 8) for (int x : all) o.write(x >>> b);
        }
    }
}
