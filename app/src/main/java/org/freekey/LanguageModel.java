package org.freekey;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * On-device language model: one {@link BaseModel} per language, with the {@link NeuralModel} that reads the text
 * before, plus the words learned from what the user types, and what follows their last word and their last two.
 * Pure Java, never touches the Internet.
 *
 * Word ranking = ln P(word | words before) + likelihood of the actual touch points, aligned with the word's letters:
 * a key mistaken for its neighbour, a missed, extra or doubled letter, two letters swapped, or a word not finished yet.
 *
 * One thread at a time: the one that loads it hands it over to the main one. Only {@link #isDirty} and {@link
 * #unsaved} may be called from any other. The networks think on a thread of their own ({@link #thinkOn}), which
 * touches nothing else of the model.
 */
final class LanguageModel {
    // What is not final is set by dict/Eval, by name, to tune it.

    // Costs of the alignment, as log-likelihoods
    static double INS = -9, DEL = -4, DOUBLE = -3, SWAP = -3.5, COMPLETION = -0.5, SPLIT = -7;
    private static final double SPACE_SLIP = -2; // a letter that was a space, besides how far it is from the space bar
    static final double PRUNE = -14;
    static final int BAND = 4; // letters missed or added until then: more would cost more than PRUNE

    // How sure a correction must be: against a word nobody knows, against a real one, against the same letters
    static double UNKNOWN = -17, UNKNOWN_LETTER = -0.9, UNKNOWN_SHORT = 2, MARGIN_UNKNOWN = 1, MARGIN_KNOWN = 6,
            MARGIN_SPELLING = 1.5, MARGIN_JOIN = 3;
    // letters: shorter unknown words are often meant ("btw"), longer ones seldom
    private static final int SHORT = 4;
    private static final double UNKNOWN_WRITTEN = 2; // for an unknown word that the user has written before
    // how much less evidence a correction needs for each time it was right
    static double SLIP = 1;

    // Swiping: how much the finger may miss a letter, in keys; cost of each point one key off the line between two
    // letters, and of a key of way back
    static double AIM = 0.4, WANDER = 0.7, BACK = 6;
    static final double SHAPE_PRUNE = -30;
    // Swiping with a network: how much its letters count against the words before, how bad they may get before a word
    // is dropped, and how much the shape of the path counts beside them
    static double LETTER = 1, SWIPE_PRUNE = -30, SHAPE = 0.5;

    // What the user wrote against what the dictionary says. ANYWHERE: how many uses, of any word, weigh as much as
    // its plain frequencies. PRIOR: the same after some words, times the square root of how often it met them in a
    // million. DOUBT: how much of the uses of a sequence a mistake may explain. FADE: how much a use takes from the
    // older ones after the same words.
    static double ANYWHERE = 15000, PRIOR = 2, DOUBT = 0.7, FADE = 0.01;
    private static final float FADED = 0.1f;  // uses of a sequence: fewer no longer matter
    private static final double STARTS = 0.1; // sentences begun for each word written, more or less
    /** A word outside the dictionary counts as one only from its second use: the first may be a typo. */
    private static final int TRUSTED = 2;
    private static final int STREAK = 10; // times in a row: more change nothing

    /** With several languages, the least each one counts, and how often a word is met that a language does not know. */
    static double ANY_LANGUAGE = 0.05, FOREIGN = 1e-6;
    /** The share of P given to the networks, to each as much as its language is spoken. */
    static double NET = 0.6;
    private static final int SPOKEN = 12; // the last words, which say what language is spoken

    static final int TOP = 5;         // the words a search keeps
    private static final int SHORTLIST = 30;  // the words the swipe network finds, read again by the shape
    private static final int CUTS = 6;        // the places where one word is tried as two
    private static final int FREQUENT = 1000; // the words of each dictionary that fill the predictions
    private static final float VERY_COMMON = 0.002f; // share of all the words written
    // of the word being typed, of the one before and of what they could be instead
    private static final int CONTEXTS = 20;
    private static final int FAVOURITES = 100;
    private static final int MAX_WORDS = 20_000, MAX_SEQUENCES = 40_000, MAX_HABITS = 2000;

    // One entry for each language
    final List<BaseModel> bases = new ArrayList<>();
    private final List<Reading> readings = new ArrayList<>(); // null where there is no network
    // by node of the dictionary's trie: the repeated uses from there down
    final List<int[]> uses = new ArrayList<>();
    private double[] spoken;                                  // the share of each in the last SPOKEN words

    private SwipeModel swiper;
    private Executor thinker = Runnable::run;
    private Runnable thought = () -> {};
    private volatile int thoughts; // how many times a network has thought: only the thinker writes it
    private final AtomicInteger waiting = new AtomicInteger(); // the thoughts asked for and not over yet
    private boolean untold; // there are new thoughts since the last run of thought: only the thinker uses it

    // What the user taught

    // the last used at the end; see use()
    private final LinkedHashMap<String, Integer> userWords = new LinkedHashMap<>();
    // by words before, see keys(); same order
    private final LinkedHashMap<String, HashMap<String, Float>> followers = new LinkedHashMap<>();
    // by what was typed; most slips happen once: the oldest ones make room
    private final Map<String, Habit> habits = recent(MAX_HABITS);
    private String slip; // the last word typed that became another one
    private final HashSet<String> removed = new HashSet<>();
    private volatile boolean dirty; // set again by the thread that failed to save

    // Kept up to date with userWords: with thousands of words, going through all of them at each key would be slow
    private long allUses;      // of all the words together
    private long repeatedUses; // the same without the first use of each word, which may be a typo
    final HashSet<String> strangers = new HashSet<>();      // words used more than once that no dictionary has
    private final ArrayList<String> favourites = new ArrayList<>(); // the most used words, foreseen after anything
    // the user's words in each dictionary: finding them is slow
    private final HashMap<String, int[]> userIds = new HashMap<>();

    private final Map<List<String>, Context> contexts = recent(CONTEXTS); // computing one is slow

    static final class Result {
        final String autocorrect;   // as in the dictionary, or null
        final List<String> ranked;  // best first, without what was typed
        Result(String autocorrect, List<String> ranked) {
            this.autocorrect = autocorrect; this.ranked = ranked;
        }
    }

    // ---------------------------------------------------------------- loading

    /** A language: its dictionary and, if it has one, its network. */
    void addBase(BaseModel m, NeuralModel net) {
        bases.add(m);
        readings.add(net == null ? null : new Reading(net));
        uses.add(new int[m.word.length]);
        userIds.clear();
        for (Reading r : readings) if (r != null) Arrays.fill(r.found, null);
        contexts.clear();
        recount();
    }

    /** Swipes are read by this network from now on; null: by the shape of the path alone. */
    void swiper(SwipeModel m) { swiper = m; }

    // ---------------------------------------------------------------- the networks

    /**
     * Where the networks think, and what runs there when no thought is left to finish; until then the dictionaries
     * guess alone. By default they think when asked.
     */
    void thinkOn(Executor thinker, Runnable thought) {
        this.thinker = thinker;
        this.thought = thought;
    }

    private void think(NeuralModel net, int[] ids) {
        waiting.incrementAndGet();
        thinker.execute(() -> {
            if (net.known(ids) == null) { // or asked twice while waiting
                net.think(ids);
                thoughts++;
                untold = true;
            }
            if (waiting.decrementAndGet() > 0 || !untold) return; // one word may need many thoughts: told once
            untold = false;
            thought.run();
        });
    }

    /** The text before the word being typed: the networks read it, and its last words say what language is spoken. */
    void history(String before) {
        String[] all = before.replace('’', '\'').split("[^\\p{L}']+"),
                last = Arrays.copyOfRange(all, Math.max(0, all.length - SPOKEN), all.length);
        if (!String.join("", last).isEmpty()) { // with no words, the language of the text before
            double[] share = shares(last);
            if (!Arrays.equals(share, spoken)) contexts.clear();
            spoken = share;
        }
        for (Reading r : readings) if (r != null && r.reads(before)) contexts.clear();
    }

    /** How much each language owns these words, all together, out of 1. */
    private double[] shares(String[] words) {
        double[] share = new double[bases.size()];
        double sum = 0;
        for (int i = 0; i < share.length; i++) {
            share[i] = 1;
            for (String w : words) if (w != null && !w.isEmpty()) {
                int x = bases.get(i).find(inDictionary(w) ? w : contextOf(w)); // "I've" is not the Italian "ve"
                share[i] *= FOREIGN + (x == BaseModel.NONE ? 0 : bases.get(i).freq[x]);
            }
            sum += share[i];
        }
        for (int i = 0; i < share.length; i++) share[i] /= sum;
        return share;
    }

    /** A network and the ids of the text it has read. */
    private static final class Reading {
        final NeuralModel net;
        private int[] text;
        // Text.context() -> ids up to there
        private final HashMap<List<String>, int[]> at = new HashMap<>(), afterTwo = new HashMap<>();
        final int[][] found; // by word of the network: its id in each dictionary, once looked up

        Reading(NeuralModel net) { this.net = net; found = new int[net.words.length][]; }

        /** False if this is the text it has read. */
        boolean reads(String before) {
            int[] ids = net.ids(before);
            if (Arrays.equals(ids, text)) return false;
            text = ids;
            at.clear();
            afterTwo.clear();
            for (int p = 0; p <= before.length(); p++) {
                if (p > 0 && p < before.length()
                        && (!Text.inWord(before.charAt(p)) || Text.inWord(before.charAt(p - 1)))) continue;
                String s = before.substring(0, p);
                String[] k = Text.context(s);
                int[] up = net.ids(s);
                at.put(Arrays.asList(k), up);
                afterTwo.put(Arrays.asList(k[1], k[2]), up);
            }
            return true;
        }

        /**
         * The ids of the text read, up to where these words were the last three, or with another word in
         * the place of the last one.
         */
        int[] ids(String[] prev) {
            int[] ids = at.get(Arrays.asList(prev));
            if (ids != null || prev[2] == null) return ids;
            ids = afterTwo.get(Arrays.asList(prev[0], prev[1]));
            if (ids == null) return null;
            int[] w = net.ids(prev[2]), more = Arrays.copyOf(ids, ids.length + w.length - 1);
            System.arraycopy(w, 1, more, ids.length, w.length - 1);
            return more;
        }
    }

    /** Reads the user's file written by {@link #snapshot}. Bad lines are skipped, never fatal. */
    void loadUser(Reader in) throws IOException {
        BufferedReader r = new BufferedReader(in);
        for (String line; (line = r.readLine()) != null; ) {
            String[] f = line.split("\t");
            try {
                if (f.length == 3 && f[0].equals("u") && Text.isWord(f[1])) {
                    int n = Integer.parseInt(f[2]);
                    if (n > 0) userWords.merge(f[1], n, (a, b) -> (int) Math.min(Integer.MAX_VALUE, (long) a + b));
                } else if (f.length == 4 && f[0].equals("b")) {
                    float n = Float.parseFloat(f[3]);
                    if (n > 0 && Float.isFinite(n))
                        followers.computeIfAbsent(f[1], k -> new HashMap<>()).merge(f[2], n, Float::sum);
                } else if (f.length == 2 && f[0].equals("x")) {
                    removed.add(Text.lower(f[1])); // no more than that: what follows it was learned later
                } else if (f.length == 4 && f[0].equals("h") && Text.isWord(f[1]) && Text.isWord(f[2])) {
                    habits.put(f[1], new Habit(f[2], Math.max(-STREAK, Math.min(STREAK, Integer.parseInt(f[3])))));
                }
            } catch (NumberFormatException ignored) { /* skip a corrupted line */ }
        }
        recount();
        contexts.clear();
        dirty = false;
    }

    /** User data as text, which another thread can write to disk. Forgets the least useful if there is too much. */
    String snapshot() {
        if (userWords.size() > MAX_WORDS) {
            Map<String, Integer> all = new HashMap<>(userWords);
            trim(Collections.singleton(userWords), MAX_WORDS);
            all.keySet().removeAll(userWords.keySet());
            all.forEach((w, n) -> count(w, n, 0));
        }
        trim(followers.values(), MAX_SEQUENCES);
        followers.values().removeIf(Map::isEmpty);
        userIds.keySet().retainAll(userWords.keySet());
        contexts.clear(); // built from the counts before the trim
        StringBuilder sb = new StringBuilder("FREEKEY1\n");
        for (Map.Entry<String, Integer> e : userWords.entrySet())
            sb.append("u\t").append(e.getKey()).append('\t').append(e.getValue()).append('\n');
        for (Map.Entry<String, HashMap<String, Float>> b : followers.entrySet())
            for (Map.Entry<String, Float> s : b.getValue().entrySet())
                sb.append("b\t").append(b.getKey()).append('\t').append(s.getKey()).append('\t')
                        .append(Math.round(s.getValue() * 100) / 100f).append('\n');
        for (Map.Entry<String, Habit> h : habits.entrySet())
            sb.append("h\t").append(h.getKey()).append('\t').append(h.getValue().out).append('\t')
                    .append(h.getValue().times).append('\n');
        for (String w : removed) sb.append("x\t").append(w).append('\n');
        dirty = false;
        return sb.toString();
    }

    /**
     * Drops what is worth the least, uses times how recent they are, until {@code max} are left. {@code all}:
     * the last used at the end.
     */
    private static void trim(Collection<? extends Map<String, ? extends Number>> all, int max) {
        int size = 0;
        for (Map<String, ?> m : all) size += m.size();
        if (size <= max) return;
        double[] worth = new double[size];
        int[] at = {0};
        for (Map<String, ? extends Number> m : all)
            for (Number n : m.values()) worth[at[0]] = n.doubleValue() * at[0]++;
        double[] sorted = worth.clone();
        Arrays.sort(sorted);
        double least = sorted[size - max - 1];
        at[0] = 0;
        for (Map<String, ? extends Number> m : all) m.values().removeIf(n -> worth[at[0]++] <= least);
    }

    boolean isDirty() { return dirty; }

    /** A snapshot could not be written: there is still something to save. From the thread that wrote it. */
    void unsaved() { dirty = true; }

    // ---------------------------------------------------------------- learning

    /** What the next word follows, as the user's file writes it: the last word, the last two. */
    private List<String> keys(String[] prev) {
        String last = contextOf(prev[prev.length - 1]), before = contextOf(prev[prev.length - 2]);
        return last == null ? Collections.emptyList() : before == null ? Arrays.asList(last)
                : Arrays.asList(last, before + " " + last);
    }

    /**
     * A word as context for the next one: "amico" for "l'amico", but "you're" stays whole, because "you'" is no
     * word. As dict/Count.java does.
     */
    private String contextOf(String word) {
        int half = word == null ? 0 : word.lastIndexOf('\'') + 1;
        if (half == 0 || half == word.length()) return word;
        String tail = word.substring(half);
        for (BaseModel b : bases)
            if (b.find(word) != BaseModel.NONE) return b.find(word.substring(0, half)) != BaseModel.NONE ? tail : word;
        for (BaseModel b : bases) if (b.find(tail) != BaseModel.NONE) return tail;
        return word;
    }

    /** Half of a word whose apostrophe has just been typed: the "don'" of "don't". "l'" is a word instead. */
    private boolean half(String w) { return w != null && w.endsWith("'") && !inDictionary(w); }

    /** Whether {@code t} is the other half: also after a name, as in "John's". */
    private boolean ends(String before, String t) {
        if (!half(before)) return false;
        for (BaseModel b : bases) if (b.endings.contains(t)) return true;
        return false;
    }

    /**
     * Whether a word that an apostrophe ends only lacks the capitals of its correction: "I'm" and "John's", but
     * "bell'uomo" even if Bell is a name. More cannot be corrected, for the word may go on.
     */
    boolean capitalized(String typed, String correction) {
        if (correction == null || !correction.equalsIgnoreCase(typed)) return false;
        for (BaseModel b : bases) if (b.beginnings.contains(typed + "'")) return false;
        return true;
    }

    /** The words before the next one, once {@code word} is written. */
    private static String[] then(String[] prev, String word) {
        String[] next = Arrays.copyOfRange(prev, 1, prev.length + 1);
        next[prev.length - 1] = Text.lower(word);
        return next;
    }

    /** {@code prev}: the words before; {@code text} is more than one word when a missing space was corrected. */
    void learn(String[] prev, String text) {
        for (String word : text.split(" ")) {
            String w = Text.lower(word);
            if (!Text.isWord(w)) break;
            if (half(w) || ends(prev[prev.length - 1], w)) { prev = then(prev, w); continue; }
            removed.remove(w);
            use(w, 1);
            for (String key : keys(prev)) {
                HashMap<String, Float> next = followers.remove(key);
                if (next == null) next = new HashMap<>();
                next.replaceAll((k, n) -> n * (float) (1 - FADE));
                next.values().removeIf(n -> n < FADED);
                next.merge(w, 1f, Float::sum);
                followers.put(key, next);
            }
            prev = then(prev, w);
        }
        changed();
    }

    /**
     * The user undid the correction of {@code typed} into {@code wrong}: from now on {@code typed} is a word of theirs.
     */
    void refuse(String[] prev, String wrong, String typed) {
        unlearn(prev, wrong);
        for (int i = 0; i < TRUSTED; i++) learn(prev, typed);
    }

    /** Takes back one {@link #learn}, and the habit if it was the last correction. */
    void unlearn(String[] prev, String wrong) {
        String all = Text.lower(wrong);
        Habit h = habits.get(slip);
        if (h != null && h.out.equals(all)) {
            if (h.times > 1) habits.put(slip, new Habit(h.out, h.times - 1));
            else habits.remove(slip);
            slip = null;
        }
        // "l'orzo" was learned as two words, unless it was chosen whole
        List<String> words = new ArrayList<>();
        for (String w : all.split(" "))
            words.addAll(Arrays.asList(userWords.containsKey(w) ? new String[]{w} : w.split("(?<=')")));
        for (String w : words) {
            if (half(w) || ends(prev[prev.length - 1], w)) { prev = then(prev, w); continue; }
            if (userWords.containsKey(w)) use(w, -1);
            for (String key : keys(prev)) followers.computeIfPresent(key, (k, next) -> {
                next.computeIfPresent(w, (x, n) -> n > 1 ? n - 1 : null);
                return next.isEmpty() ? null : next;
            });
            prev = then(prev, w);
        }
        changed();
    }

    /** Forgets a word entirely. */
    void remove(String word) {
        String w = Text.lower(word);
        use(w, -userWords.getOrDefault(w, 0));
        userIds.remove(w);
        List<String> gone = Arrays.asList(w, contextOf(w), w + "'"); // also before a closing quote
        followers.keySet().removeIf(key -> !Collections.disjoint(gone, Arrays.asList(key.split(" "))));
        followers.values().removeIf(next -> { next.remove(w); return next.isEmpty(); });
        habits.entrySet().removeIf(h -> h.getKey().equals(w) || Text.lower(h.getValue().out).equals(w));
        if (inDictionary(w)) removed.add(w); // of any other word nothing must be left
        changed();
    }

    /** The user's words that no dictionary has, with their uses; the last used at the end. */
    Map<String, Integer> ownWords() {
        Map<String, Integer> own = new LinkedHashMap<>(userWords);
        own.keySet().removeIf(this::inDictionary);
        return own;
    }

    /** The words of the dictionary that the user removed. */
    List<String> removedWords() {
        List<String> words = new ArrayList<>(removed);
        Collections.sort(words);
        return words;
    }

    void restore(String word) {
        removed.remove(word);
        changed();
    }

    private boolean inDictionary(String w) {
        for (BaseModel b : bases) if (b.find(w) != BaseModel.NONE) return true;
        return false;
    }

    /** One of the words that hold sentences together, like "the". */
    boolean veryCommon(String w) {
        for (BaseModel b : bases) {
            int x = b.find(w);
            if (x != BaseModel.NONE && b.freq[x] > VERY_COMMON) return true;
        }
        return false;
    }

    boolean forgotten(String word) { return !removed.isEmpty() && removed.contains(Text.lower(word)); }

    // ---------------------------------------------------------------- habits

    /**
     * What the same letters became, {@code times} in a row: the same word with its capitals or,
     * after a slip, another word.
     */
    private record Habit(String out, int times) { }

    /**
     * The user typed {@code typed} and left or chose {@code out}. To be called before {@link #learn}. {@code ownCase}:
     * the capitals of {@code typed} are theirs, not due to the start of a sentence, the automatic shift or caps lock.
     */
    void wrote(String typed, String out, boolean ownCase) {
        String t = Text.lower(typed), o = Text.lower(out);
        // a word cut short is not a slip
        if (!Text.isWord(t) || !Text.isWord(o) || o.length() > t.length() && o.startsWith(t)) return;
        Habit h = habits.get(t);
        boolean corrected = !o.equals(t);
        if (corrected) slip = t;
        else {
            if (!ownCase && (h == null || Text.lower(h.out).equals(t))) return;
            if (ownCase) o = out;
        }
        if (h != null && h.out.equals(o)) habits.put(t, new Habit(o, Math.min(STREAK, h.times + 1)));
        // so far it was right as it is
        else if (corrected || ownCase && !usual(o))
            habits.put(t, new Habit(o, 1 - Math.min(STREAK, userWords.getOrDefault(t, 0))));
        else habits.remove(t);
        dirty = true;
    }

    /** The user refused {@code wrong} and wants what they typed: whatever was believed about it is over. */
    void insist(String typed, String wrong, boolean ownCase) {
        String t = Text.lower(typed);
        if (!Text.isWord(t)) return;
        if (t.equals(Text.lower(wrong)) || ownCase && !usual(typed))
            habits.put(t, new Habit(ownCase ? typed : t, TRUSTED));
        else habits.remove(t);
        dirty = true;
    }

    /** True if a dictionary writes it like this, or none has it and it is in lowercase. */
    private boolean usual(String w) {
        boolean known = false;
        for (BaseModel b : bases) {
            int x = b.find(w);
            if (x == BaseModel.NONE) continue;
            if (b.words[x].equals(w)) return true;
            known = true;
        }
        return !known && w.equals(Text.lower(w));
    }

    /** A word with the capitals this user gives it: "New York" does not make every "new" a name. */
    private String written(String w) {
        Habit h = habits.get(Text.lower(w));
        boolean usual = w.equals(Text.lower(w)) && inDictionary(w);
        return !usual && h != null && h.times >= TRUSTED && h.out.equalsIgnoreCase(w) ? h.out : w;
    }

    // ---------------------------------------------------------------- probabilities

    private Context context(String[] prev) {
        List<String> k = Arrays.asList(prev.clone());
        Context c = contexts.get(k);
        // a network may know it now
        if (c == null || c.waiting && c.thoughts != thoughts) contexts.put(k, c = new Context(prev.clone()));
        return c;
    }

    /** A word as it should be written and its probability; null and 0 when there is none. */
    static final class Guess {
        String word;
        double p;
    }

    /** What the previous words say. */
    final class Context {
        // per language: weight of a word's frequency out of context
        final double[] unigram = new double[bases.size()];
        // what each use of a word, whatever was before, adds to its P: see often()
        double use;
        final HashMap<String, Double> likely = new HashMap<>(); // P of the words this context, or the user, favours
        final List<Map.Entry<String, Double>> byChance;         // the same, most likely first
        // what the user writes after the last word, after the last two
        final List<Usage> usages = new ArrayList<>();
        boolean waiting;                                        // for a network that is still thinking about it
        final int thoughts = LanguageModel.this.thoughts;

        Context(String[] prev) {
            NeuralModel.Next[] foreseen = foreseen(prev);
            double[] languages = languages(prev);
            for (int k = 0; k < prev.length; k++) prev[k] = contextOf(prev[k]);
            double[] met = met(prev, languages);
            for (String key : keys(prev))
                usages.add(new Usage(followers.getOrDefault(key, new HashMap<>()),
                        PRIOR * Math.sqrt(1 + 1e6 * met[usages.size()])));
            double dictionary = 1; // the share of P left to it
            for (int i = usages.size() - 1; i >= 0; i--) { // two words say more than one
                usages.get(i).scale = dictionary;
                dictionary *= 1 - usages.get(i).share;
            }
            use = addSequences(prev, dictionary, languages) / (ANYWHERE + allUses);
            likely.replaceAll((w, p) -> p + often(w));
            addForeseen(foreseen, languages);
            for (String w : favourites) {
                Guess g = chance(w);
                likely.put(g.word, g.p);
            }
            for (Usage u : usages) add(u);
            if (!removed.isEmpty()) likely.keySet().removeIf(LanguageModel.this::forgotten);
            byChance = new ArrayList<>(likely.entrySet());
            byChance.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
        }

        /** What each network expects; null where there is none, or it is still thinking. */
        private NeuralModel.Next[] foreseen(String[] prev) {
            NeuralModel.Next[] next = new NeuralModel.Next[readings.size()];
            for (int i = 0; i < next.length; i++) {
                Reading r = readings.get(i);
                int[] ids = r == null ? null : r.ids(prev);
                if (ids == null) continue;
                if (r.net.known(ids) == null) think(r.net, ids);
                waiting |= (next[i] = r.net.known(ids)) == null;
            }
            return next;
        }

        /**
         * Shares P among the words that the dictionaries have met after these. Returns what is left to
         * frequency out of context.
         */
        private double addSequences(String[] prev, double dictionary, double[] languages) {
            double left = 0;
            for (int i = 0; i < bases.size(); i++) {
                BaseModel b = bases.get(i);
                int[] ids = new int[prev.length];
                for (int k = 0; k < ids.length; k++) ids[k] = id(b, prev[k]);
                HashMap<Integer, Double> p = new HashMap<>();
                double[] rest = {dictionary * languages[i]};
                // the longest sequence first: what it leaves is for the shorter ones
                for (int n = ids.length; n > 0; n--) {
                    int list = b.followers(ids, n);
                    if (list == BaseModel.NONE) continue;
                    double share = rest[0];
                    b.each(list, (w, x) -> { p.merge(w, share * x, Double::sum); rest[0] -= share * x; });
                }
                left += rest[0];
                unigram[i] = rest[0] * (1 - repeatedUses / (ANYWHERE + allUses));
                for (Map.Entry<Integer, Double> e : p.entrySet())
                    likely.merge(b.words[e.getKey()], e.getValue() + unigram[i] * b.freq[e.getKey()], Double::sum);
            }
            return left;
        }

        /** Gives the networks their share of P, taken from all that is known without them. */
        private void addForeseen(NeuralModel.Next[] foreseen, double[] languages) {
            // a network's word: its P without them, what they add
            HashMap<String, Double> alone = new HashMap<>(), added = new HashMap<>();
            double left = 1;
            for (int i = 0; i < foreseen.length; i++) if (foreseen[i] != null) {
                double share = NET * (spoken == null ? languages[i] : spoken[i]);
                left -= share;
                Reading r = readings.get(i);
                for (int t : foreseen[i].top()) {
                    String word = r.net.words[t];
                    if (r.found[t] == null) r.found[t] = spelled(word);
                    alone.putIfAbsent(word, chance(word, r.found[t]).p);
                    added.merge(word, share * foreseen[i].p()[t], Double::sum);
                }
            }
            if (left == 1) return;
            final double keep = left;
            for (int i = 0; i < unigram.length; i++) unigram[i] *= keep;
            use *= keep;
            likely.replaceAll((w, p) -> keep * p);
            added.forEach((w, p) -> likely.put(w, keep * alone.get(w) + p));
        }

        /** How much each language counts here: as much as the words before are its own. */
        private double[] languages(String[] prev) {
            double[] share = shares(prev);
            for (int i = 0; i < share.length; i++)
                share[i] = ANY_LANGUAGE / share.length + (1 - ANY_LANGUAGE) * share[i];
            return share;
        }

        /** How often the dictionaries have met the last word, and the last two together. */
        private double[] met(String[] prev, double[] languages) {
            double[] met = new double[2];
            for (int i = 0; i < languages.length; i++) {
                BaseModel b = bases.get(i);
                int w2 = id(b, prev[prev.length - 2]), w1 = id(b, prev[prev.length - 1]);
                if (w1 == BaseModel.NONE) continue;
                met[0] += languages[i] * (w1 == b.start ? STARTS : b.freq[w1]);
                int after = b.followers(new int[]{w2}, 1);
                double times = languages[i] * (w2 == b.start ? STARTS : after == BaseModel.NONE ? 0 : b.freq[w2]);
                if (after != BaseModel.NONE) b.each(after, (w, x) -> { if (w == w1) met[1] += times * x; });
            }
            return met;
        }

        /** Adds what the user does after these words to what is likely. */
        private void add(Usage u) {
            u.uses.forEach((w, n) -> {
                if (n <= DOUBT) return;
                Guess in = chance(w); // learned in lowercase: "i" counts for "I" or for "i", whichever is likelier here
                if (in.word == null && userWords.getOrDefault(w, 0) < TRUSTED) return;
                likely.put(in.word == null ? w : in.word, in.p + u.scale * (n - DOUBT) / u.total);
            });
        }

        /** How much one use of this word, here, adds to its probability. */
        double once(String w) {
            double p = 0;
            for (Usage u : usages)
                if (u.uses.containsKey(w)) p += u.scale * Math.max(0, Math.min(1, u.uses.get(w)) - DOUBT) / u.total;
            return p;
        }

        /** How much the uses of this word, whatever was before, add to its probability. The first may be a typo. */
        double often(String w) {
            Integer n = userWords.isEmpty() ? null : userWords.get(Text.lower(w));
            return n == null ? 0 : use * (n - 1);
        }

        private double chance(String w, double inDictionary) {
            Double p = likely.get(w);
            return p == null ? inDictionary + often(w) : p;
        }

        /**
         * P(w | context) for exactly this word (case aside), or with {@code anyForm} for the
         * likeliest with the same letters.
         */
        Guess chance(String w, boolean anyForm) { return chance(w, ids(w, anyForm)); }

        /** The same for a word of the user, exactly. */
        Guess chance(String w) { return chance(w, userIds.computeIfAbsent(w, k -> ids(k, false))); }

        private Guess chance(String w, int[] ids) {
            Guess best = new Guess();
            for (int i = 0; i < ids.length; i++) {
                BaseModel b = bases.get(i);
                int x = ids[i];
                if (x == BaseModel.NONE || forgotten(b.words[x])) continue;
                double p = chance(b.words[x], unigram[i] * b.freq[x]);
                if (p > best.p) { best.p = p; best.word = b.words[x]; }
            }
            double own = chance(w, 0);
            if (own > best.p) { best.p = own; best.word = w; }
            return best;
        }
    }

    /** What the user wrote after some words: the more they did, the more it counts. */
    private static final class Usage {
        final Map<String, Float> uses;
        final double total, share; // share: of P, against what is known without them
        double scale;              // the part of P left to it by what is known after more words

        Usage(Map<String, Float> uses, double prior) {
            double sum = prior, sure = 0;
            for (float n : uses.values()) { sum += n; sure += Math.max(0, n - DOUBT); }
            this.uses = uses; total = sum; share = sure / sum;
        }
    }

    /** The user wrote this word {@code n} times more, or less. */
    private void use(String w, int n) {
        int before = userWords.getOrDefault(w, 0);
        if (n > 0) userWords.remove(w); // to put it at the end
        if (before + n > 0) userWords.put(w, before + n);
        else userWords.remove(w);
        count(w, before, before + n);
    }

    private void count(String w, int before, int now) {
        allUses += now - before;
        int more = Math.max(0, now - 1) - Math.max(0, before - 1), i = 0;
        if (more == 0) return;
        repeatedUses += more;
        while (i < bases.size() && bases.get(i).find(w) == BaseModel.NONE) i++;
        if (i < bases.size()) bases.get(i).add(w, more, uses.get(i)); // the first that has it is enough to find it
        else if (now > 1) strangers.add(w);
        else strangers.remove(w);
        favourites.remove(w);
        if (now < 2 || favourites.size() == FAVOURITES && userWords.get(favourites.get(FAVOURITES - 1)) >= now) return;
        if (favourites.size() == FAVOURITES) favourites.remove(FAVOURITES - 1);
        favourites.add(w);
        favourites.sort((a, b) -> userWords.get(b) - userWords.get(a));
    }

    private void recount() {
        allUses = repeatedUses = 0;
        for (int[] u : uses) Arrays.fill(u, 0);
        strangers.clear();
        favourites.clear();
        userWords.forEach((w, n) -> count(w, 0, n));
    }

    /** To be called when words were learned or forgotten. */
    private void changed() {
        contexts.clear();
        dirty = true;
    }

    private int[] ids(String w, boolean anyForm) {
        int[] ids = new int[bases.size()];
        for (int i = 0; i < ids.length; i++)
            ids[i] = anyForm ? bases.get(i).findKey(BaseModel.key(w)) : bases.get(i).find(w);
        return ids;
    }

    /** Its ids where it is written exactly like this: "garden" is not the "Garden" of the other language. */
    private int[] spelled(String w) {
        int[] ids = ids(w, false);
        for (int i = 0; i < ids.length; i++)
            if (ids[i] != BaseModel.NONE && !bases.get(i).words[ids[i]].equals(w)) ids[i] = BaseModel.NONE;
        return ids;
    }

    private static int id(BaseModel b, String w) {
        return w == null ? BaseModel.NONE : w.isEmpty() ? b.start : b.find(w);
    }

    // ---------------------------------------------------------------- prediction

    /**
     * Probability of each (accent-folded) next letter after {@code prefix}; ' ' stands for "the word ends here".
     * Null when no word starts like this.
     */
    Map<Character, Double> nextChar(String[] prev, String prefix) {
        Context c = context(prev);
        String p = BaseModel.key(prefix);
        double[] mass = new double[128];
        for (int i = 0; i < bases.size(); i++) next(bases.get(i), uses.get(i), 0, p, 0, c.unigram[i], c.use, mass);
        for (Map.Entry<String, Double> e : c.byChance) {
            char x = after(e.getKey(), p);
            if (x < 128) mass[x] += e.getValue() - c.often(e.getKey());
        }
        for (String w : strangers) {
            char x = after(w, p);
            if (x < 128) mass[x] += c.often(w);
        }
        double sum = 0;
        for (double m : mass) sum += m;
        if (sum <= 0) return null;
        HashMap<Character, Double> out = new HashMap<>();
        for (char x = 0; x < 128; x++) if (mass[x] > 0) out.put(x, mass[x] / sum);
        return out;
    }

    /** The letter of a word after this beginning, ' ' at its end; beyond ASCII if the word begins otherwise. */
    private static char after(String w, String prefix) {
        String k = BaseModel.key(w);
        if (!startsWith(k, prefix)) return Character.MAX_VALUE;
        return k.length() == prefix.length() ? ' ' : Text.fold(k.charAt(prefix.length()));
    }

    private static void next(BaseModel b, int[] uses, int node, String p, int depth, double scale, double use,
            double[] mass) {
        if (depth == p.length()) {
            int longer = 0;
            if (b.word[node] != BaseModel.NONE) mass[' '] += scale * b.freq[b.word[node]];
            for (int x = b.child[node]; x != 0; x = b.sibling[x]) {
                char f = Text.fold(b.letter[x]);
                if (f < 128) mass[f] += scale * b.sum[x] + use * uses[x];
                longer += uses[x];
            }
            // the root's count is never kept: no word ends there
            if (node != 0) mass[' '] += use * (uses[node] - longer);
            return;
        }
        char f = Text.fold(p.charAt(depth));
        for (int x = b.child[node]; x != 0; x = b.sibling[x])
            if (Text.fold(b.letter[x]) == f) next(b, uses, x, p, depth + 1, scale, use, mass);
    }

    private static boolean sameLetters(String a, String b) { return a.length() == b.length() && startsWith(a, b); }

    private static boolean startsWith(String k, String p) {
        if (k.length() < p.length()) return false;
        for (int i = 0; i < p.length(); i++) if (Text.fold(k.charAt(i)) != Text.fold(p.charAt(i))) return false;
        return true;
    }

    /** Next-word predictions shown before a word is started. */
    List<String> predictNext(String[] prev, int k) {
        ArrayList<String> out = new ArrayList<>();
        for (Map.Entry<String, Double> e : context(prev).byChance) {
            if (out.size() >= k) return out;
            String w = written(e.getKey());
            if (complete(w) && !out.contains(w)) out.add(w);
        }
        for (int i = 0; i < FREQUENT; i++) // the words come most frequent first
            for (BaseModel b : bases) {
                if (out.size() >= k) return out;
                if (i < b.words.length && complete(b.words[i]) && !out.contains(written(b.words[i]))
                        && !forgotten(b.words[i]))
                    out.add(written(b.words[i]));
            }
        return out;
    }

    /** False for an elided word ("d'" in "d'accord"), which only makes sense attached to the next one. */
    boolean complete(String w) {
        if (!w.endsWith("'")) return true;
        boolean elided = false;
        for (BaseModel b : bases) {
            if (b.elided.contains(Text.lower(w))) elided = true;
            else if (b.find(w) != BaseModel.NONE) return true; // "po'" is a word, even if another language has "po'boy"
        }
        return !elided;
    }

    // ---------------------------------------------------------------- corrections

    /**
     * Corrections and completions for the word being typed. {@code touches} has one entry per typed
     * char (null = exact char).
     */
    Result suggest(String[] prev, String typed, List<float[]> touches, TouchModel geo) {
        return suggest(prev, typed, touches, geo, null);
    }

    /**
     * The word before, judged again now that the next one is known: "e" and "è" may be as likely until "un" follows.
     * {@code typed}, {@code touches}, {@code prev}: as they were for {@link #suggest}. Returns what it should be.
     */
    String again(String[] prev, String typed, List<float[]> touches, TouchModel geo, String next) {
        String auto = suggest(prev, typed, touches, geo, Text.lower(next)).autocorrect;
        return auto == null ? typed : auto;
    }

    /** P(next | prev, word); 1 if {@code next} is null. */
    private double before(String next, String[] prev, String word) {
        return next == null ? 1 : Math.max(Math.exp(UNKNOWN), context(then(prev, word)).chance(next, false).p);
    }

    private Result suggest(String[] prev, String typed, List<float[]> touches, TouchModel geo, String next) {
        Context c = context(prev);
        String t = Text.lower(typed);
        int n = t.length();
        Taps taps = new Taps(this, t, touches, geo);

        Guess exact = c.chance(t, false), spelled = c.chance(t, true);
        double self = taps.asTyped[n];
        double unknown = UNKNOWN + UNKNOWN_LETTER * Math.max(0, n - SHORT) + UNKNOWN_SHORT * Math.max(0, SHORT - n);
        if (userWords.containsKey(t)) unknown += UNKNOWN_WRITTEN;
        if (exact.word != null) exact.p -= c.once(t); // the use before may have been the same mistake
        if (exact.word != null) exact.p *= before(next, prev, exact.word);
        if (spelled.word != null) spelled.p *= before(next, prev, spelled.word);
        unknown += Math.log(before(next, prev, t));
        double known = exact.p > 0 ? exact.p : spelled.p;
        taps.run(c, Double.NEGATIVE_INFINITY);
        // The touches count twice: far from the middle of their keys, they also say that the finger was in a
        // hurry and slips are likelier.
        double limit = 2 * self
                + (known > 0 ? Math.max(Math.log(known), unknown) + MARGIN_KNOWN : unknown + MARGIN_UNKNOWN);

        String auto = null;
        // The same letters written properly: "paris", "dont".
        if (exact.p > 0 && !written(exact.word).equals(t)) auto = written(exact.word);
        if (spelled.p > 0 && complete(spelled.word)
                && (exact.p == 0 || Math.log(spelled.p / exact.p) > MARGIN_SPELLING)
                && !written(spelled.word).equals(t))
            auto = written(spelled.word);
        Habit habit = habits.get(t);
        boolean real = exact.p > 0 && inDictionary(t);
        ArrayList<String> ranked = new ArrayList<>();
        for (int i = 0; i < taps.size; i++) {
            String w = written(taps.words[i]);
            if (w.equals(typed) || w.equals(t) || ranked.contains(w)) continue;
            ranked.add(w);
            if (w.equalsIgnoreCase(t)) continue; // judged above
            // An accent or an apostrophe left out ("cafe" for "café", "ill" for "I'll") needs less
            // evidence than another word.
            boolean spelling = known > 0 && sameLetters(BaseModel.key(w), t);
            double needed = spelling ? Math.min(limit, self + Math.log(known) + MARGIN_SPELLING) : limit;
            double full = taps.full[i] + Math.log(before(next, prev, taps.words[i]));
            boolean slips = habit != null && habit.times >= TRUSTED && habit.out.equals(Text.lower(w));
            // between "its" and "it's" only the words around decide, however often it was the other one
            if (slips && !(real && spelling)) full += SLIP * habit.times;
            // a word only the user writes may be a slip made twice: it is offered, no more
            else if (real && !spelling && !inDictionary(w)) continue;
            if (full > needed) {
                limit = full;
                auto = w;
            }
        }
        // the next word makes short splits safe: "isa citizen"
        String two = n < (next == null ? 4 : 3) ? null : split(prev, taps, limit, next);
        if (two != null) { auto = two; ranked.add(0, two); }
        return new Result(ends(prev[prev.length - 1], t) ? null : auto, ranked);
    }

    /**
     * One word typed as two, because the space bar was hit instead of a letter ("to orrow" for "tomorrow").
     * {@code typed} is both halves with a space between; {@code prev} the words before the first. Null if
     * two words make more sense.
     */
    String join(String[] prev, String typed, List<float[]> touches, TouchModel geo) {
        String t = Text.lower(typed);
        int gap = t.indexOf(' ');
        Context c = context(prev);
        String half = t.substring(0, gap);
        if (ends(prev[prev.length - 1], half)) return null; // the "t" of "don't" is no word to be joined
        Guess first = c.chance(half, true);
        Taps second = new Taps(this, t.substring(gap + 1), touches.subList(gap + 1, t.length()), geo);
        second.run(context(then(prev, first.word == null ? half : first.word)), UNKNOWN);
        double rest = UNKNOWN;
        for (int i = 0; i < second.size; i++) rest = Math.max(rest, second.full[i]);

        Taps whole = new Taps(this, t, touches, geo);
        double needed = (first.word == null ? UNKNOWN : Math.log(first.p)) + whole.asTyped[gap + 1] + rest
                + MARGIN_JOIN;
        whole.run(c, needed);
        String one = null;
        for (int i = 0; i < whole.size; i++) if (whole.full[i] > needed) {
            needed = whole.full[i];
            one = written(whole.words[i]);
        }
        return one;
    }

    /** The words that a finger sliding over the keys may have drawn, best first. See {@link TouchModel#trace}. */
    List<String> swipe(String[] prev, float[][] trace, float[][] centres) {
        Search shape = new SwipeShape(this, trace, centres, TOP),
                s = swiper == null ? shape : new SwipeLetters(this, swiper.letters(fromQ(trace, centres)), SHORTLIST);
        s.run(context(prev), Double.NEGATIVE_INFINITY);
        double[] v = new double[s.size];
        Integer[] best = new Integer[s.size];
        for (int i = 0; i < s.size; i++) { // the network knows how people draw, the shape what was drawn
            best[i] = i;
            v[i] = s == shape ? s.full[i] : s.full[i] + SHAPE * shape.align(s.words[i]);
        }
        Arrays.sort(best, (a, b) -> Double.compare(v[b], v[a]));
        List<String> found = new ArrayList<>();
        for (int i : best) if (!found.contains(written(s.words[i]))) found.add(written(s.words[i]));
        return found;
    }

    /** A path in keys from the middle of q, as {@link SwipeModel} sees it: where the user draws q is the start. */
    private static float[][] fromQ(float[][] trace, float[][] centres) {
        float[] q = centres['q' - 'a'], p = centres['p' - 'a'], z = centres['z' - 'a'];
        float[][] out = new float[trace.length][];
        for (int i = 0; i < trace.length; i++)
            out[i] = new float[]{(trace[i][0] - q[0]) * 9 / (p[0] - q[0]), (trace[i][1] - q[1]) * 2 / (z[1] - q[1])};
        return out;
    }

    /**
     * Two words typed as one, because the space was missed or came out as a letter of the row above. Either may need
     * correcting too. The search for the whole word has already found what fits each beginning best; only the
     * likeliest cuts are tried.
     */
    private String split(String[] prev, Taps taps, double limit, String next) {
        String best = null;
        // [3 k + kind]: the first word is up to the k-th touch; then a space was missed (0), or is the next touch (1),
        // or none is needed (2: "l'")
        double[] cut = new double[3 * taps.n];
        Arrays.fill(cut, Double.NEGATIVE_INFINITY);
        for (int k = 1; k < taps.n; k++) {
            cut[3 * k] = taps.begin[0][k] + SPLIT;
            if (k + 1 < taps.n)
                cut[3 * k + 1] = taps.begin[0][k] + taps.geo.cost(taps.touches.get(k), taps.t.charAt(k), ' ')
                        + SPACE_SLIP;
            cut[3 * k + 2] = taps.begin[1][k];
        }
        for (int tries = 0; tries < CUTS; tries++) {
            int at = 0; // the best, supposing that each letter of the second word will cost 1
            for (int i = 1; i < cut.length; i++) if (cut[i] > limit && cut[i] + i / 3 > cut[at] + at / 3) at = i;
            if (cut[at] <= limit) return best;
            int k = at / 3, kind = at % 3, from = k + kind % 2;
            String first = taps.first[kind / 2][k];
            Taps rest = new Taps(this, taps.t.substring(from), taps.touches.subList(from, taps.n), taps.geo);
            rest.run(context(then(prev, first)), limit - cut[at]);
            for (int i = 0; i < rest.size; i++) {
                double full = cut[at] + rest.full[i] + Math.log(before(next, then(prev, first), rest.words[i]));
                if (full > limit) {
                    limit = full;
                    best = written(first) + (kind == 2 ? "" : " ") + written(rest.words[i]);
                }
            }
            cut[at] = Double.NEGATIVE_INFINITY;
        }
        return best;
    }

    /** A map that holds {@code max} entries at most: the one not used for the longest time makes room. */
    static <K, V> Map<K, V> recent(int max) {
        return new LinkedHashMap<>(16, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<K, V> e) { return size() > max; }
        };
    }
}
