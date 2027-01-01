import java.io.*;
import java.nio.file.*;
import java.util.*;

/**
 * Turns the corpus into word ids for the network, the way Count.java sees the words.
 *   java Prep corpus.gz vocab.tsv V out.u16 exam-file...
 * Ids: 0 start of a sentence, 1 unknown, 2 + the rank of the word in vocab.tsv for the V most frequent.
 * Lines equal to one of the exam files (same words, case aside) are left out.
 */
public class Prep {
    public static void main(String[] a) throws Exception {
        int v = Integer.parseInt(a[2]);
        List<String> words = new ArrayList<>();
        HashMap<String, Integer> raw = new HashMap<>(), id = new HashMap<>();
        for (String l : Files.readAllLines(Path.of(a[1]))) {
            String[] f = l.split("\t");
            if (f[0].equals("=")) { raw.put(f[1], id.get(f[2])); continue; }
            id.put(f[0], words.size());
            raw.put(f[0].toLowerCase(Locale.ROOT), words.size());
            words.add(f[0]);
        }
        HashSet<String> exam = new HashSet<>();
        List<String> t = new ArrayList<>();
        for (int i = 4; i < a.length; i++)
            for (String l : Files.readAllLines(Path.of(a[i]))) { Count.tokens(l, t); exam.add(norm(t)); }
        System.err.println(exam.size() + " exam lines");
        long[] n = {0, 0, 0, 0}; // tokens, unknown, lines kept, lines left out
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(a[3]),
                1 << 20))) {
            Count.read(a[0], tokens -> {
                if (exam.contains(norm(tokens))) { n[3]++; return; }
                n[2]++;
                try {
                    for (String w : tokens) {
                        if (w == null) { put(out, 0, n); continue; }
                        String lo = w.toLowerCase(Locale.ROOT);
                        Integer x = raw.get(lo);
                        int ap = lo.indexOf('\'') + 1;
                        Integer h = x == null && ap > 1 ? raw.get(lo.substring(0, ap)) : null;
                        if (x == null && h != null && Count.elided(words, h)) { // an unlisted compound: its two halves
                            put(out, code(h, v), n);
                            Integer r = raw.get(lo.substring(ap));
                            put(out, r == null ? 1 : code(r, v), n);
                        } else put(out, x == null ? 1 : code(x, v), n);
                    }
                } catch (IOException e) { throw new UncheckedIOException(e); }
            });
        }
        System.err.printf("%d tokens, %.2f%% unknown, %d lines, %d left out%n", n[0], 100.0 * n[1] / n[0], n[2], n[3]);
    }

    static int code(int word, int v) { return word < v ? word + 2 : 1; }

    static void put(DataOutputStream out, int x, long[] n) throws IOException {
        out.writeShort(Short.reverseBytes((short) x)); // little-endian, as numpy reads it
        n[0]++;
        if (x == 1) n[1]++;
    }

    /** The words of a line, case aside. */
    static String norm(List<String> tokens) {
        StringBuilder k = new StringBuilder();
        for (String w : tokens) if (w != null) k.append(w.toLowerCase(Locale.ROOT)).append(' ');
        return k.toString();
    }
}
