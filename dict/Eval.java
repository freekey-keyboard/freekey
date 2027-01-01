package org.freekey;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Predicate;

/**
 * Types sentences the model has never seen, with a simulated hasty finger, and counts what comes out. Only what has a
 * key among the letters is typed: apostrophes, and the contractions that have them, are not measured.
 *   javac -d classes -sourcepath app/src/main/java dict/Eval.java
 *   java -cp classes org.freekey.Eval model.bin[,other.bin] sentences.txt [count] [NAME=value ...]
 * Each model with its network, model_net.bin, if there is one beside it.
 * NAME: a constant of LanguageModel; NTOP, the one of NeuralModel; HITBOX, its strength; DX, DY, how far off this
 * finger always lands, in keys; ADAPT=1, learn that; JOIN=0, never change the word before; v, print the mistakes.
 * SWIPER=file: swipes are read by that network (dict/swipe).
 * REAL=1: instead of all this, the file holds real swipes, see {@link #real}.
 * PERSON=lines: instead of all this, count people write that many consecutive lines each, and the model learns as
 * they type. LEFT: which share of the wrong words they leave there; v, print every word; java -ea, check that
 * nothing is seen too early.
 */
public class Eval {
    static LanguageModel lm;
    static List<BaseModel> bases = new ArrayList<>();
    static List<NeuralModel> nets = new ArrayList<>();
    static SwipeModel swiper;
    static List<List<Key>> rows = Key.page(Key.PAGE_LETTERS, false, Key.NUMBERS_ROW);
    static List<Key> keys = new ArrayList<>();
    static TouchModel geo = new TouchModel();
    static Random rnd;
    static List<Long> times;
    static float hitbox = 1, dx, dy; // habit of this finger, in key sizes
    static boolean adapt, join = true;
    static double left = .3;

    static float[] touch(char c, double noise) {
        for (Key k : keys) if (k.code == c) {
            double unit = k.w / k.weight;
            double x = c == ' ' ? k.cx() + (rnd.nextDouble() - .5) * unit * 1.5 : k.cx();
            return new float[]{(float) (x + dx * unit + rnd.nextGaussian() * noise * unit),
                    (float) (k.cy() + (0.06 + dy + rnd.nextGaussian() * noise * 0.9) * k.h)};
        }
        return null;
    }

    /** The keys a hasty typist aims at: some are missed, doubled or swapped. */
    static String slips(String text, double slip) {
        StringBuilder keysToHit = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            double r = rnd.nextDouble();
            if (Character.isLetter(c)) {
                if (r < slip) continue;                                                     // missed
                if (r < 2 * slip) keysToHit.append(c);                                      // doubled
                if (r < 3 * slip && r >= 2 * slip && i + 1 < text.length() && Character.isLetter(text.charAt(i + 1))) {
                    keysToHit.append(text.charAt(++i)).append(c); continue;                 // swapped
                }
            } else if (c == ' ' && r < slip) continue;
            keysToHit.append(c);
        }
        return keysToHit.append(' ').toString();
    }

    /** Returns the text as the keyboard would leave it; {@code fix}: with autocorrection. */
    static String type(String text, double noise, double slip, boolean fix) { return type("", text, noise, slip, fix); }

    /** The same after {@code before}, which is not returned. */
    static String type(String before, String text, double noise, double slip, boolean fix) {
        StringBuilder out = new StringBuilder(before), word = new StringBuilder();
        List<float[]> touches = new ArrayList<>();
        String[] prev = Text.context(before);
        lm.history(before);
        String lastTyped = null, lastOut = null; // the word before, when only a space separates it from this one
        List<float[]> lastTouches = null;
        String[] lastPrev = null;
        float[] space = null;
        String keysToHit = slips(text, slip);
        for (int i = 0; i < keysToHit.length(); i++) {
            char c = keysToHit.charAt(i);
            float[] p = touch(Text.fold(c), noise);
            if (p == null) continue;
            // the middle of a key always writes it
            Map<Character, Double> next = noise == 0 ? null : lm.nextChar(prev, word.toString());
            Key k = geo.pick(keys, Key.keyAt(rows, p[0], Math.max(0, Math.min(p[1], 599))), p[0], p[1], next, hitbox);
            if (k.isLetter()) {
                boolean accent = k.code == Text.fold(c) && k.code != c && noise == 0; // long-press only when careful
                word.append(accent ? c : (char) k.code);
                touches.add(accent ? null : p);
                if (fix && times != null) { // what the keyboard does at each key
                    long t = System.nanoTime();
                    lm.suggest(prev, word.toString(), touches, geo);
                    lm.nextChar(prev, word.toString());
                    times.add(System.nanoTime() - t);
                }
            } else if (k.code == ' ' || k.code == ',' || k.code == '.') {
                if (word.length() > 0) {
                    String auto = fix ? lm.suggest(prev, word.toString(), touches, geo).autocorrect : null;
                    String one = null; // this word and the one before, if they are a single word
                    boolean again = false; // the word before was changed in the light of this one
                    if (fix && join && lastTyped != null && out.toString().endsWith(lastOut + " ")) {
                        List<float[]> both = new ArrayList<>(lastTouches);
                        both.add(space);
                        both.addAll(touches);
                        one = lm.join(lastPrev, lastTyped + " " + word, both, geo);
                        if (one != null) {
                            out.setLength(out.length() - lastOut.length() - 1);
                            auto = one;
                            prev = lastPrev;
                        }
                        else if (!lastOut.contains(" ")) {
                            String better = lm.again(lastPrev, lastTyped, lastTouches, geo,
                                    (auto == null ? word.toString() : auto).split(" ")[0]);
                            again = !better.equals(lastOut);
                            if (again) out.replace(out.length() - lastOut.length() - 1, out.length(), better + " ");
                        }
                    }
                    lastTyped = k.code == ' ' && one == null && !again ? word.toString() : null;
                    lastOut = auto == null ? word.toString() : auto;
                    lastTouches = new ArrayList<>(touches);
                    lastPrev = prev;
                    space = p;
                    out.append(auto == null ? word : auto);
                    if (adapt) geo.learn(auto == null ? word.toString() : auto, touches);
                    word.setLength(0);
                    touches.clear();
                }
                out.append((char) k.code);
                if (k.code != ' ') out.append(' ');
                prev = Text.context(out.toString());
                lm.history(out.toString());
            }
        }
        return out.append(word).substring(before.length());
    }

    /** The path of a finger that draws the word, missing the keys by {@code noise} and rounding the corners. */
    static List<float[]> draw(String w, double noise) {
        List<float[]> corners = new ArrayList<>(), line = new ArrayList<>(), smooth = new ArrayList<>();
        String k = BaseModel.key(w);
        for (int i = 0; i < k.length(); i++)
            if (i == 0 || Text.fold(k.charAt(i)) != Text.fold(k.charAt(i - 1))) {
                float[] p = touch(Text.fold(k.charAt(i)), noise);
                if (p == null) return null;
                corners.add(p);
            }
        if (corners.size() < 2) return null;
        for (int i = 1; i < corners.size(); i++)
            for (int s = 0; s < 12; s++)
                line.add(new float[]{corners.get(i - 1)[0] + (corners.get(i)[0] - corners.get(i - 1)[0]) * s / 12,
                    corners.get(i - 1)[1] + (corners.get(i)[1] - corners.get(i - 1)[1]) * s / 12});
        line.add(corners.get(corners.size() - 1));
        for (int i = 0; i < line.size(); i++) {
            int r = Math.min(3, Math.min(i, line.size() - 1 - i));
            float x = 0, y = 0;
            for (int d = -r; d <= r; d++) { x += line.get(i + d)[0]; y += line.get(i + d)[1]; }
            smooth.add(new float[]{x / (2 * r + 1), y / (2 * r + 1)});
        }
        return smooth;
    }

    /** How often the word drawn is found. */
    static final class Drawn {
        int words, first, three;
        final List<Long> times = new ArrayList<>();

        void add(String before, List<float[]> path, String w, Predicate<String> right, boolean verbose) {
            lm.history(before);
            long t = System.nanoTime();
            List<String> found = lm.swipe(Text.context(before), geo.trace(path), geo.centres());
            times.add(System.nanoTime() - t);
            words++;
            int at = 0;
            while (at < found.size() && !right.test(found.get(at))) at++;
            if (at < found.size() && at < 3) three++;
            if (at == 0 && !found.isEmpty()) first++;
            else if (verbose) System.out.println("  " + before + "[" + w + "] " + found);
        }

        @Override public String toString() {
            return String.format(Locale.ROOT, "first %.1f%%, among 3 %.1f%%   %s", 100.0 * first / words,
                    100.0 * three / words, speed(times));
        }
    }

    static Drawn swipes(List<String> text, double noise, boolean verbose) {
        rnd = new Random(3);
        Drawn drawn = new Drawn();
        for (String s : text) {
            StringBuilder before = new StringBuilder();
            for (String w : s.split(" ")) {
                List<float[]> path = draw(w, noise);
                if (path != null) drawn.add(before.toString(), path, w, w::equalsIgnoreCase, verbose);
                before.append(w).append(' ');
            }
        }
        return drawn;
    }

    static float[] centre(char c) {
        for (Key k : keys) if (k.code == c) return new float[]{k.cx(), k.cy()};
        return null;
    }

    /** Swipes of real people: lines of the word, the text before it and the path, x y in keys from the middle of q. */
    static Drawn real(List<String> lines, boolean verbose) {
        float[] q = centre('q'), p = centre('p'), z = centre('z');
        Drawn drawn = new Drawn();
        for (String line : lines) {
            String[] f = line.split("\t"), v = f[2].split(" ");
            List<float[]> path = new ArrayList<>();
            for (int i = 0; i + 1 < v.length; i += 2)
                path.add(new float[]{q[0] + Float.parseFloat(v[i]) * (p[0] - q[0]) / 9,
                        q[1] + Float.parseFloat(v[i + 1]) * (z[1] - q[1]) / 2});
            // the data has no apostrophes
            if (path.size() > 1) drawn.add(f[1], path, f[0], w -> plain(w, true).equalsIgnoreCase(f[0]), verbose);
        }
        return drawn;
    }

    static String speed(List<Long> times) {
        Collections.sort(times);
        return String.format(Locale.ROOT, "median %.2f ms, 99%% %.2f ms", times.get(times.size() / 2) / 1e6,
                times.get(times.size() * 99 / 100) / 1e6);
    }

    static int wrong(String[] a, String[] b) {
        int[] r = new int[b.length + 1];
        for (int j = 0; j <= b.length; j++) r[j] = j;
        for (int i = 1; i <= a.length; i++) {
            int d = r[0]; r[0] = i;
            for (int j = 1; j <= b.length; j++) {
                int v = Math.min(Math.min(r[j], r[j - 1]) + 1, d + (a[i - 1].equals(b[j - 1]) ? 0 : 1));
                d = r[j]; r[j] = v;
            }
        }
        return r[b.length];
    }

    // ---------------------------------------------------------------- personal learning

    static final String[] MEASURES = {"foreseen among 3", "offered after 2 letters", "right without accents",
            "right after hasty taps"};
    static final int COMMON = 300, RECENT = 20; // the most frequent words; lines
    static List<Long> perKey = new ArrayList<>(), perSpace = new ArrayList<>();
    static List<String> shown; // the last words foreseen while learning

    static LanguageModel model() {
        LanguageModel m = new LanguageModel();
        for (int i = 0; i < bases.size(); i++) m.addBase(bases.get(i), nets.get(i));
        m.swiper(swiper);
        return m;
    }

    /**
     * What several people get from the keyboard, with nothing learned and learning, on the same
     * words with the same touches.
     */
    static void people(List<String> lines, int count, int length, boolean verbose) {
        // words by their letters: accents dropped; apostrophes too
        List<Map<String, Set<String>>> alike = List.of(new HashMap<>(), new HashMap<>());
        for (BaseModel b : bases) for (String w : b.words)
            for (int i = 0; i < 2; i++)
                alike.get(i).computeIfAbsent(plain(w, i == 1), k -> new HashSet<>()).add(Text.lower(w));
        LanguageModel base = model();
        Map<String, int[][]> table = new TreeMap<>();
        int blocks = lines.size() / length;
        for (int who = 0; who < count; who++)
            assert blind(lines.subList(who * length, who * length + 20), base, alike)
                    : "a word was learned before it was foreseen";
        perKey.clear();
        perSpace.clear();
        for (int who = 0; who < count; who++) {
            int from = (int) ((long) who * blocks / count) * length;
            person(lines.subList(from, from + length), who, base, alike, table, verbose);
        }
        for (int m = 0; m < MEASURES.length; m++) {
            System.out.printf("%n%-46s %7s %15s %15s %7s %7s%n", MEASURES[m], "words", "nothing learned", "learning",
                    "helped", "harmed");
            for (Map.Entry<String, int[][]> e : table.entrySet()) {
                int[] n = e.getValue()[m]; // neither, only learning, only without, both
                int all = n[0] + n[1] + n[2] + n[3];
                if (all > 0)
                    System.out.printf(Locale.ROOT, "%-46s %7d %14.1f%% %14.1f%% %7d %7d%n", e.getKey(), all,
                            100.0 * (n[2] + n[3]) / all, 100.0 * (n[1] + n[3]) / all, n[1], n[2]);
            }
        }
        System.out.println("\nper letter: " + speed(perKey) + "   per word learned: " + speed(perSpace));
    }

    /** Replacing the last word must not change what was foreseen in its place. */
    static boolean blind(List<String> lines, LanguageModel base, List<Map<String, Set<String>>> alike) {
        List<String> other = new ArrayList<>(lines);
        other.set(lines.size() - 1, lines.get(lines.size() - 1).replaceFirst("[\\p{L}']+(?=[^\\p{L}']*$)", "zz"));
        person(lines, 0, base, alike, new TreeMap<>(), false);
        List<String> before = shown;
        person(other, 0, base, alike, new TreeMap<>(), false);
        return before.equals(shown);
    }

    static void person(List<String> lines, int who, LanguageModel base, List<Map<String, Set<String>>> alike,
            Map<String, int[][]> table, boolean verbose) {
        LanguageModel own = model();
        Random chance = new Random(who);
        Map<String, Integer> uses = new HashMap<>(), lastLine = new HashMap<>();
        Set<String> sequences = new HashSet<>();
        int written = 0;
        for (int i = 0; i < lines.size(); i++) {
            StringBuilder text = new StringBuilder();
            for (String part : lines.get(i).split("(?<=[^\\p{L}'])|(?=[^\\p{L}'])")) {
                String before = text.toString(), w = Text.lower(part);
                text.append(part);
                if (!Text.isWord(w)) continue;
                String[] prev = Text.context(before);
                // drawn for every word, so that two versions of the model get the same fingers
                long seed = chance.nextLong();
                boolean leaves = chance.nextDouble() < left;
                boolean half = i >= lines.size() / 2;
                boolean[][] good = new boolean[2][];
                String[] careful = new String[2];
                List<String> foreseen = null; // by the dictionary alone
                String hasty = null;
                for (int learned = 0; learned < 2; learned++) {
                    lm = learned == 0 ? base : own;
                    times = null;
                    if (learned == 1) foreseen = shown;
                    shown = lm.predictNext(prev, 3);
                    careful[learned] = write(before, plain(w, true), 0, 0, true, seed);
                    if (learned == 1 && half && i % 10 == 0) times = perKey; // the slow part: a sample is enough
                    hasty = write(before, w, .27, .01, true, seed);
                    good[learned] = new boolean[]{among3(shown, w),
                            w.length() > 2 && among3(strip(prev, w.substring(0, 2)), w),
                            careful[learned].equalsIgnoreCase(w), hasty.equalsIgnoreCase(w)};
                }

                // From here on the word is known.
                List<String> rows = new ArrayList<>();
                String after = written < 200 ? "words 1-200" : written < 400 ? "words 201-400"
                        : written >= 1000 && written < 2000 ? "words 1001-2000"
                        : written >= 5000 && written < 10000 ? "words 5001-10000" : null;
                if (after != null) rows.add("0 " + after);
                boolean accent = alike.get(0).getOrDefault(plain(w, false), Set.of()).size() > 1;
                if (half) {
                    rows.add("1 second half");
                    rows.add("2 " + kind(prev, w, i, uses, lastLine, sequences));
                    if (accent) rows.add("3 another word but for an accent");
                    else if (alike.get(1).getOrDefault(plain(w, true), Set.of()).size() > 1)
                        rows.add("3 another word but for an apostrophe");
                    if (!before.isEmpty() && !Objects.equals(prev[prev.length - 1], "") && part.length() > 1
                            && Character.isUpperCase(part.charAt(0)) && part.indexOf('\'') != 1)
                        rows.add(uses.containsKey(w) ? "4 name, used before" : "4 name, first use");
                }
                for (String row : rows) {
                    int[][] n = table.computeIfAbsent(row, k -> new int[MEASURES.length][4]);
                    for (int m = 0; m < MEASURES.length; m++)
                        if (m != 1 || w.length() > 2) n[m][(good[0][m] ? 2 : 0) + (good[1][m] ? 1 : 0)]++;
                }
                if (verbose) {
                    StringBuilder marks = new StringBuilder();
                    for (int m = 0; m < MEASURES.length; m++)
                        marks.append('\t').append(good[0][m] ? 1 : 0).append(good[1][m] ? 1 : 0);
                    System.out.println(String.join("\t", "" + who, "" + written, "" + prev[prev.length - 2],
                            "" + prev[prev.length - 1], w, String.join("|", rows), "" + foreseen, "" + shown,
                            careful[0], careful[1], hasty) + marks);
                }
                uses.merge(w, 1, Integer::sum);
                lastLine.put(w, i);
                sequences.add(prev[prev.length - 1] + " " + w);
                sequences.add(prev[prev.length - 2] + " " + prev[prev.length - 1] + " " + w);
                written++;

                lm = own;
                String typed = good[1][3] ? null : write(before, w, .27, .01, false, seed);
                long t = System.nanoTime();
                lm.learn(prev, hasty);
                if (!good[1][3] && !leaves) { // as the keyboard does when the word is put right
                    if (typed.equals(w)) lm.refuse(prev, hasty, typed); // with Backspace
                    else lm.learn(prev, w); // writing it again: the wrong one was learned as well
                }
                String[] next = Text.context(text + " ");
                lm.predictNext(next, 3);
                lm.nextChar(next, "");
                if (half) perSpace.add(System.nanoTime() - t);
            }
        }
    }

    /** Why the word could be known to the person's model, and to the dictionary. */
    static String kind(String[] prev, String w, int line, Map<String, Integer> uses, Map<String, Integer> lastLine,
            Set<String> sequences) {
        int rank = Integer.MAX_VALUE;
        for (BaseModel b : bases) if (b.find(w) != BaseModel.NONE) rank = Math.min(rank, b.find(w));
        int n = uses.getOrDefault(w, 0);
        if (rank == Integer.MAX_VALUE)
            return n == 0 ? "new word, first use" : n == 1 ? "new word, second use" : "new word, later uses";
        if (n == 0) return "dictionary word, first use";
        if (Objects.equals(prev[prev.length - 1], ""))
            return sequences.contains(" " + w) ? "repeated opening of a sentence" : "used before, now opens a sentence";
        if (sequences.contains(prev[prev.length - 2] + " " + prev[prev.length - 1] + " " + w))
            return "repeated after the same two words";
        if (sequences.contains(prev[prev.length - 1] + " " + w)) return "repeated after the same word";
        if (rank < COMMON) return "common word, new sequence";
        return line - lastLine.get(w) <= RECENT ? "recent topic, new sequence" : "older topic, new sequence";
    }

    static String write(String before, String w, double noise, double slip, boolean fix, long seed) {
        rnd = new Random(seed);
        return type(before, w, noise, slip, fix).trim();
    }

    /** The letters alone, as whoever skips accents types them. */
    static String plain(String w, boolean apostrophes) {
        StringBuilder out = new StringBuilder();
        for (char c : w.toCharArray()) if (!apostrophes || c != '\'') out.append(Text.fold(c));
        return out.toString();
    }

    /** The strip while a word is being typed, as FreeKeyService.refresh fills it. */
    static List<String> strip(String[] prev, String typed) {
        List<float[]> touches = new ArrayList<>();
        for (char c : typed.toCharArray()) touches.add(touch(c, 0));
        LanguageModel.Result r = lm.suggest(prev, typed, touches, geo);
        Set<String> strip = new LinkedHashSet<>();
        if (r.autocorrect != null) strip.add(r.autocorrect);
        strip.add(typed);
        strip.addAll(r.ranked);
        return new ArrayList<>(strip);
    }

    static boolean among3(List<String> words, String w) {
        for (String x : words.subList(0, Math.min(3, words.size()))) if (x.equalsIgnoreCase(w)) return true;
        return false;
    }

    static String[] words(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}' ]", " ").trim().split("\\s+");
    }

    public static void main(String[] a) throws Exception {
        for (String f : a[0].split(",")) {
            try (InputStream in = new FileInputStream(f)) { bases.add(new BaseModel(in)); }
            File file = new File(f.replaceFirst("\\.bin$", "_net.bin"));
            NeuralModel net = null;
            if (file.exists()) try (InputStream in = new FileInputStream(file)) { net = new NeuralModel(in); }
            nets.add(net);
        }
        lm = model();
        int count = a.length > 2 ? Integer.parseInt(a[2]) : 1000, person = 0;
        boolean verbose = false, real = false;
        for (int i = 3; i < a.length; i++) {
            String[] f = a[i].split("=");
            if (f[0].equals("v")) verbose = true;
            else if (f[0].equals("JOIN")) join = !f[1].equals("0");
            else if (f[0].equals("DX")) dx = Float.parseFloat(f[1]);
            else if (f[0].equals("DY")) dy = Float.parseFloat(f[1]);
            else if (f[0].equals("ADAPT")) adapt = true;
            else if (f[0].equals("REAL")) real = true;
            else if (f[0].equals("SWIPER")) try (InputStream in = new FileInputStream(f[1])) {
                lm.swiper(swiper = new SwipeModel(in));
            }
            else if (f[0].equals("PERSON")) person = Integer.parseInt(f[1]);
            else if (f[0].equals("LEFT")) left = Double.parseDouble(f[1]);
            else if (f[0].equals("HITBOX")) hitbox = Float.parseFloat(f[1]);
            else if (f[0].equals("NTOP")) NeuralModel.TOP = Integer.parseInt(f[1]);
            else LanguageModel.class.getDeclaredField(f[0]).setDouble(null, Double.parseDouble(f[1]));
        }
        Key.layout(rows, 0, 1080, 0, 150);
        geo.setKeys(rows);
        for (List<Key> r : rows) keys.addAll(r);
        List<String> all = Files.readAllLines(Path.of(a[1])), text = new ArrayList<>();
        if (person > 0) { people(all, count, person, verbose); return; }
        if (real) {
            Drawn drawn = real(all, verbose);
            System.out.println("real swipes " + drawn.words + ": " + drawn);
            return;
        }
        Collections.shuffle(all, new Random(1));
        for (String s : all)
            if (text.size() < count && s.matches("[\\p{L}' ,.!?]+") && words(s).length > 3)
                text.add(String.join(" ", words(s)));

        foresee(text);
        for (double noise : new double[]{.1, .2, .3})
            System.out.printf(Locale.ROOT, "swipe noise %.1f: %s%n", noise, swipes(text, noise, verbose));
        for (double[] m : new double[][]{{0, 0}, {.2, .005}, {.27, .01}, {.35, .02}}) type(text, m[0], m[1], verbose);
    }

    /** The words offered before they are typed, or barely. */
    static void foresee(List<String> text) {
        int n = 0, top3 = 0, longer = 0, two = 0;
        rnd = new Random(5);
        for (String s : text) {
            StringBuilder before = new StringBuilder();
            for (String w : s.split(" ")) {
                lm.history(before.toString());
                String[] prev = Text.context(before.toString());
                if (among3(lm.predictNext(prev, 3), w)) top3++;
                if (w.length() > 2) { longer++; if (among3(strip(prev, w.substring(0, 2)), w)) two++; }
                before.append(w).append(' ');
                n++;
            }
        }
        System.out.printf(Locale.ROOT, "next word among 3: %.1f%%, after its first 2 letters: %.1f%%%n",
                100.0 * top3 / n, 100.0 * two / longer);
    }

    /** The words that come out wrong from a finger, without and with autocorrection. */
    static void type(List<String> text, double noise, double slip, boolean verbose) {
        int[] bad = new int[2];
        int n = 0;
        for (String s : text) n += words(s).length;
        times = new ArrayList<>();
        for (int fix = 0; fix < 2; fix++) {
            rnd = new Random(7);
            for (String s : text) {
                String o = type(s, noise, slip, fix == 1);
                int e = wrong(words(s), words(o));
                bad[fix] += e;
                if (verbose && fix == 1 && e > 0) System.out.println("  " + s + "\n  " + o);
            }
        }
        System.out.printf(Locale.ROOT, "finger noise %.2f slips %.1f%%: wrong words %.1f%% -> %.1f%%   per key: %s%n",
                noise, 300 * slip,
                100.0 * bad[0] / n, 100.0 * bad[1] / n, speed(times));
    }
}
