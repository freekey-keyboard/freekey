package org.freekey;

import static org.junit.Assert.*;

import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

import org.junit.BeforeClass;
import org.junit.Test;

/** The keys, the predictions and the learning, with the real dictionaries and networks. */
public class EngineTest {
    static final String[] START = Text.context("");
    static List<List<Key>> rows;
    static List<Key> keys = new ArrayList<>();
    static TouchModel touch = new TouchModel();
    static LanguageModel lm;

    @BeforeClass
    public static void setUp() throws Exception {
        rows = Key.page(Key.PAGE_LETTERS, false, Key.NUMBERS_ROW);
        Key.layout(rows, 0, 1080, 0, 150);
        for (List<Key> r : rows) keys.addAll(r);
        touch.setKeys(rows);
        lm = model("en");
    }

    static LanguageModel model(String... languages) throws Exception {
        LanguageModel m = new LanguageModel();
        for (String l : languages)
            try (FileInputStream in = new FileInputStream("src/main/res/raw/" + l + ".bin");
                 FileInputStream net = new FileInputStream("src/main/res/raw/" + l + "_net.bin")) {
                m.addBase(new BaseModel(in), new NeuralModel(net));
            }
        try (FileInputStream in = new FileInputStream("src/main/res/raw/swipe.bin")) { m.swiper(new SwipeModel(in)); }
        return m;
    }

    static Key key(char c) {
        for (Key k : keys) if (k.code == c) return k;
        throw new AssertionError(c);
    }

    /** Touches at the centre of each typed letter's key. */
    static List<float[]> centres(String s) {
        List<float[]> l = new ArrayList<>();
        for (char c : s.toCharArray()) { Key k = key(c); l.add(new float[]{k.cx(), k.cy()}); }
        return l;
    }

    /** What the space bar types after {@code before} and these letters, all hit in the middle of their keys. */
    static String space(LanguageModel m, String before, String typed) {
        String fixed = m.suggest(Text.context(before), typed, centres(typed), touch).autocorrect;
        return fixed == null ? typed : fixed;
    }

    /** The first guess for a word drawn from letter to letter. */
    static String swipe(LanguageModel m, String before, String letters) {
        return m.swipe(Text.context(before), touch.trace(centres(letters)), touch.centres()).get(0);
    }

    /** What the word before becomes when the next one is known. */
    static String again(LanguageModel m, String before, String typed, String next) {
        return m.again(Text.context(before), typed, centres(typed), touch, next);
    }

    /** The user writes a word in the middle of a sentence, with these capitals, and leaves it as it is. */
    static void write(LanguageModel m, String word, int times) {
        for (int i = 0; i < times; i++) {
            m.wrote(word, word, true);
            m.learn(Text.context("the "), word);
        }
    }

    // ------------------------------------------------------------ keys

    @Test public void marginsBelongToTheNearestKey() {
        assertSame(key('a'), Key.keyAt(rows, 0, key('a').cy()));
        assertSame(key('l'), Key.keyAt(rows, 1080, key('l').cy()));
        assertNull("below the keys", Key.keyAt(rows, 540, 4 * 150));
    }

    @Test public void nothingBesideTheSpaceBarBreaksWords() {
        StringBuilder s = new StringBuilder();
        for (Key k : rows.get(rows.size() - 1)) if (k.code > 0) s.append((char) k.code);
        assertEquals(", .", s.toString());
    }

    @Test public void theKeypadPutsTheDigitsInColumnsOnEitherSideAndKeepsTheSymbols() {
        StringBuilder row = new StringBuilder();
        for (List<Key> r : Key.page(Key.PAGE_SYMBOLS, false, Key.NUMBERS_ROW))
            for (Key k : r) row.append((char) k.code).append(k.alts);
        for (boolean left : new boolean[]{false, true}) {
            Map<Integer, Float> x = new HashMap<>();
            StringBuilder pad = new StringBuilder();
            List<List<Key>> rows = Key.page(Key.PAGE_SYMBOLS, false, left ? Key.NUMBERS_LEFT : Key.NUMBERS_RIGHT);
            Key.layout(rows, 0, 10, 0, 1);
            for (List<Key> r : rows) {
                float width = 0;
                for (Key k : r) { x.put(k.code, k.x); pad.append((char) k.code).append(k.alts); width += k.weight; }
                assertEquals("every row fills the width", 10, width, 1e-4);
            }
            for (String column : left ? new String[]{"147,", "2580", "369"} : new String[]{"147", "2580", "369."})
                for (char c : column.toCharArray())
                    assertEquals(column + ": " + c, x.get((int) column.charAt(0)), x.get((int) c), 1e-4);
            assertEquals("the digits are on the chosen side", left ? 1.5f : 5.5f, x.get((int) '1'), 1e-4);
            assertEquals("the delete and enter keys stay at the right", 8.5f, x.get(Key.DELETE), 1e-4);
            assertEquals(8.5f, x.get(Key.ENTER), 1e-4);
            for (char c : row.toString().replace("null", "").toCharArray())
                assertTrue("missing " + c, pad.indexOf(String.valueOf(c)) >= 0);
        }
    }

    // ------------------------------------------------------------ hitbox

    @Test public void noContextMeansDrawnKey() {
        Key e = key('e');
        float x = e.cx() + 0.45f * e.w;
        assertSame(e, touch.pick(keys, e, x, e.cy(), null, 1f));
        Map<Character, Double> rLikely = Map.of('r', 0.95);
        assertSame("strength 0 disables it", e, touch.pick(keys, e, x, e.cy(), rLikely, 0f));
    }

    @Test public void likelyNeighbourGrowsButNeverStealsTheCentre() {
        Key e = key('e'), r = key('r');
        Map<Character, Double> rLikely = Map.of('r', 0.95, 'e', 0.01);
        assertSame(r, touch.pick(keys, e, e.cx() + 0.4f * e.w, e.cy(), rLikely, 1f));
        assertSame(e, touch.pick(keys, e, e.cx(), e.cy(), rLikely, 1f));
        assertSame(e, touch.pick(keys, e, e.cx() + 0.15f * e.w, e.cy(), rLikely, 1f));
    }

    @Test public void specialKeysAreNeverResized() {
        Key del = null;
        for (Key k : keys) if (k.code == Key.DELETE) del = k;
        Map<Character, Double> mLikely = Map.of('m', 1.0);
        assertSame(del, touch.pick(keys, del, del.x + 1, del.cy(), mLikely, 1.3f));
    }

    @Test public void spaceNeverEatsALetter() {
        Key n = key('n');
        Map<Character, Double> odds = Map.of(' ', 0.99);
        assertSame(n, touch.pick(keys, n, n.cx(), n.y + 0.95f * n.h, odds, 1.3f));
    }

    @Test public void punctuationIsNeverTakenForASpace() {
        Map<Character, Double> odds = Map.of(' ', 0.99);
        for (Key k : rows.get(rows.size() - 1)) {
            if (k.code != ',' && k.code != '.') continue;
            float edge = k.code == ',' ? k.x + 0.9f * k.w : k.x + 0.1f * k.w; // the side beside the space bar
            assertSame(k, touch.pick(keys, k, edge, k.cy(), odds, 1.3f));
        }
    }

    @Test public void learnsWhereTheFingerLands() {
        TouchModel mine = new TouchModel();
        mine.setKeys(rows);
        Key n = key('n');
        float x = n.cx(), y = n.y + n.h * 1.1f; // this user always hits the n too low, on the space bar
        Map<Character, Double> odds = new HashMap<>();
        for (char c : "nbhjm ".toCharArray()) odds.put(c, 1 / 6.0);
        Key space = Key.keyAt(rows, x, y);
        assertEquals(' ', space.code);
        assertSame(space, mine.pick(keys, space, x, y, odds, 1f));
        List<float[]> low = new ArrayList<>();
        low.add(new float[]{x, y});
        for (int i = 0; i < 60; i++) mine.learn("n", low);
        assertSame(n, mine.pick(keys, space, x, y, odds, 1f));
        assertSame("the middle of the space bar stays a space", space, mine.pick(keys, space, x, space.cy(), odds, 1f));

        TouchModel copy = new TouchModel();
        copy.setKeys(rows);
        copy.load("FREEKEY1\n" + mine.snapshot() + "t\tq\tNaN\t9\t9\n");
        assertSame(n, copy.pick(keys, space, x, y, odds, 1f));
        copy.load("");
        assertSame("cleared", space, copy.pick(keys, space, x, y, odds, 1f));
    }

    @Test public void learnsWhereTheFingerPassesWhenDrawing() {
        TouchModel mine = new TouchModel();
        mine.setKeys(rows);
        float[][] keys = mine.centres();
        List<float[]> low = new ArrayList<>();
        for (float[] p : centres("hello")) low.add(new float[]{p[0], p[1] + 30}); // a fifth of a key
        for (int i = 0; i < 100; i++) mine.learnDrawn("hello", low);
        TouchModel copy = new TouchModel();
        copy.setKeys(rows);
        copy.load("FREEKEY1\n" + mine.snapshot());
        assertEquals("every letter", keys['q' - 'a'][1] + 0.2f, copy.centres()['q' - 'a'][1], 0.02f);
        assertEquals(keys['q' - 'a'][0], copy.centres()['q' - 'a'][0], 0.001f);
        Key h = key('h');
        assertEquals("taps are another habit", touch.logGauss(h, h.cx(), h.cy() + 30),
                copy.logGauss(h, h.cx(), h.cy() + 30), 0);
        copy.load("");
        assertArrayEquals("cleared", keys['q' - 'a'], copy.centres()['q' - 'a'], 0);
    }

    // ------------------------------------------------------------ words

    @Test public void languageDrivesNextLetter() {
        Map<Character, Double> p = lm.nextChar(START, "hous");
        assertTrue(p.get('e') > 0.5);
        assertTrue(p.getOrDefault('z', 0.0) < 0.01);
    }

    @Test public void whatIsTakenBackLeavesNoTrace() throws Exception {
        LanguageModel m = model("en", "it");
        for (int i = 0; i < 3; i++) {
            m.wrote("lol", "look", false);
            m.learn(START, "look");
            m.unlearn(START, "look");
        }
        m.learn(START, "l'");
        m.learn(new String[]{null, null, "l'"}, "zorbex");
        m.unlearn(START, "l'zorbex");
        m.learn(START, "don't worry");
        m.unlearn(START, "don't worry");
        assertFalse(m.snapshot(), m.snapshot().matches("(?s).*(look|zorbex|worry).*"));
    }

    @Test public void aDigitPressedInsideAWordIsCorrectedWithIt() {
        // "mor" + a long press on 'r' that gave its '4' + "ning": the whole word is fixed, not what follows the digit
        List<float[]> touches = new ArrayList<>(centres("morrning"));
        touches.set(3, null);
        assertEquals("morning", lm.suggest(START, "mor4ning", touches, touch).autocorrect);
    }

    @Test public void aContractionTypedWithItsApostropheStays() {
        for (String w : "don't can't won't doesn't I'm it's what's let's I'll John's".split(" ")) {
            int half = w.indexOf('\'') + 1;
            assertEquals(w, w.substring(half), space(lm, w.substring(0, half), w.substring(half)));
        }
    }

    @Test public void anApostropheKeepsOnlyTheCapitalsThatTheWordHasWithIt() throws Exception {
        LanguageModel both = model("it", "en");
        for (String w : "I'm John's bell'uomo trent'anni dell'altro sant'uomo".split(" ")) {
            String begin = w.substring(0, w.indexOf('\'')), typed = begin.toLowerCase(Locale.ROOT);
            assertEquals(w, !begin.equals(typed), both.capitalized(typed, "" + Character.toUpperCase(begin.charAt(0))
                    + begin.substring(1)));
            assertFalse(w, both.capitalized(typed, null));
        }
    }

    @Test public void aWordAfterATruncatedOneIsLearned() throws Exception {
        LanguageModel m = model("it", "en");
        m.learn(Text.context("un po' "), "in");
        assertTrue(m.snapshot().contains("\nu\tin\t1\n"));
    }

    @Test public void aNameOfOneLanguageDoesNotCapitalizeTheOther() throws Exception {
        LanguageModel m = model("en", "it");
        m.history("that the ");
        assertEquals("garden", space(m, "that the ", "garden"));
    }

    @Test public void aNameDoesNotCapitalizeTheWordItIsMadeOf() throws Exception {
        LanguageModel m = model("en");
        for (int i = 0; i < 5; i++) m.wrote("New", "New", true);
        m.learn(Text.context("i want a "), "new");
        assertEquals("new", space(m, "i want a ", "new"));
    }

    @Test public void aRepeatedSpellingDoesNotSilenceTheContext() throws Exception {
        LanguageModel m = model("en");
        for (int i = 0; i < 12; i++) m.wrote("its", "it's", false);
        assertEquals("its", space(m, "the dog lost ", "its"));
        assertEquals("it's", space(m, "i think ", "its"));
    }

    @Test public void theEndOfAContractionIsNotJoinedToTheNextWord() throws Exception {
        for (LanguageModel m : new LanguageModel[]{lm, model("it", "en")}) {
            for (String s : "doesn't he|what's he|mum's car|that's top|it's too|it's to".split("[|]")) {
                int half = s.indexOf('\'') + 1;
                String typed = s.substring(half);
                assertNull(s, m.join(Text.context(s.substring(0, half)), typed, centres(typed), touch));
            }
        }
    }

    @Test public void theHalvesOfAContractionAreNotLearnedAsWords() throws Exception {
        LanguageModel m = model("en");
        for (int i = 0; i < 3; i++) {
            m.learn(START, "don'");
            m.learn(Text.context("don'"), "t");
        }
        assertEquals(Collections.emptyMap(), m.ownWords());
    }

    @Test public void fixesNeighbourKeyTypo() {
        // "thanka": the last tap was on 'a', near its border with 's'
        List<float[]> t = centres("thanka");
        Key a = key('a');
        t.set(5, new float[]{a.cx() + 0.3f * a.w, a.cy()});
        assertEquals("thanks", lm.suggest(START, "thanka", t, touch).autocorrect);
    }

    @Test public void fixesBlunders() {
        for (String b : ("recieve receive,teh the,definately definitely,tommorow tomorrow,wierd weird,"
                + "becuase because,freind friend,"
                + "untill until,helko hello").split(",")) {
            String[] w = b.split(" ");
            assertEquals(w[1], space(lm, "", w[0]));
        }
    }

    @Test public void leavesRealWordsAndAbbreviationsAlone() {
        for (String w : "a the house form from not btw omg".split(" ")) assertEquals(w, space(lm, "see ", w));
    }

    @Test public void putsApostrophesAndCapitals() {
        assertEquals("don't", space(lm, "", "dont"));
        assertEquals("Paris", space(lm, "going to ", "paris"));
        assertEquals("Americans", space(lm, "the ", "americans"));
    }

    @Test public void knowsTheWordsOfBothEnglishesAndThoseWithAnApostropheInside() {
        for (String w : "travelling traveling recognised recognized neighbours cancelled judgement".split(" "))
            assertEquals(w, space(lm, "they are ", w));
        assertEquals("o'clock", space(lm, "at ten ", "oclock"));
        assertEquals("ma'am", space(lm, "yes ", "maam"));
        assertEquals("O'Brien", space(lm, "", "obrien"));
        assertEquals("CNN", space(lm, "on ", "cnn"));
    }

    @Test public void neverOffersHalfAWord() {
        for (String before : "I ,you ,we ,they ,he ,it ,don't ,you're ".split(","))
            for (String half : "re ll ve s m d t".split(" "))
                assertFalse(before + half, lm.predictNext(Text.context(before), 20).contains(half));
    }

    @Test public void separatesWordsTypedTogether() {
        assertEquals("thank you", space(lm, "", "thankyou"));
        assertEquals("with me", space(lm, "come ", "withnme")); // the finger landed on n instead of the space bar
        assertEquals("one half has a slip too", "thank you", space(lm, "", "thsnkyou"));
    }

    @Test public void joinsAWordBrokenByAStraySpace() {
        List<float[]> t = centres("to orrow");
        t.set(2, new float[]{key('m').cx(), key(' ').y + 5}); // aiming at m, just too low
        assertEquals("tomorrow", lm.join(Text.context("see you "), "to orrow", t, touch));
        assertNull(lm.join(START, "to go", centres("to go"), touch));
    }

    @Test public void theNextWordCorrectsTheOneBefore() {
        assertEquals("form", space(lm, "it is ", "form"));
        assertEquals("from", again(lm, "it is ", "form", "the"));
        assertEquals("form", again(lm, "it is ", "form", "of"));
        assertEquals("unknown words say nothing", "form", again(lm, "it is ", "form", "zorbex"));
    }

    /**
     * On text drawn from the model: until a network has thought the dictionaries guess alone, then as
     * if it had thought at once.
     */
    @Test public void aNetworkThinkingApartEndsAsIfItHadThoughtAtOnce() throws Exception {
        long seed = 1;
        Random r = new Random(seed);
        LanguageModel now = model("it", "en"), apart = model("it", "en");
        List<Runnable> thinking = new ArrayList<>();
        apart.thinkOn(thinking::add, () -> {});
        HashSet<String> seen = new HashSet<>(); // what a network has thought once it knows
        int tried = 0, changed = 0;
        while (tried < 30) {
            StringBuilder text = new StringBuilder();
            for (int n = r.nextInt(8); n >= 0; n--) {
                List<String> next = now.predictNext(Text.context(text.toString()), 5);
                text.append(next.get(r.nextInt(next.size()))).append(' ');
            }
            if (!seen.add(text.toString())) continue;
            tried++;
            String[] prev = Text.context(text.toString());
            String m = "seed " + seed + ": " + text;
            now.history(text.toString());
            apart.history(text.toString());
            List<String> waiting = apart.predictNext(prev, 3);
            assertFalse(m, thinking.isEmpty());
            thinking.forEach(Runnable::run);
            thinking.clear();
            List<String> thought = now.predictNext(prev, 3);
            assertEquals(m, thought, apart.predictNext(prev, 3));
            if (!thought.equals(waiting)) changed++;
        }
        assertTrue("seed " + seed + ": the networks never changed a prediction", changed > 0);
    }

    /** On text drawn from the model: a space missed after a short word comes back once the next word is known. */
    @Test public void aMissedSpaceComesBackWithTheNextWord() {
        long seed = 1;
        Random r = new Random(seed);
        int tried = 0, back = 0, apart = 0;
        while (tried < 200) {
            List<String> w = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                List<String> next = lm.predictNext(Text.context(String.join(" ", w) + " "), 5);
                w.add(next.get(r.nextInt(next.size())).toLowerCase(Locale.ROOT));
            }
            for (int i = 0; i + 2 < w.size(); i++) {
                String a = w.get(i), b = w.get(i + 1), before = String.join(" ", w.subList(0, i)) + " ";
                if (a.length() > 3 || !(a + b).matches("\\p{L}+")) continue;
                tried++;
                if (again(lm, before, a + b, w.get(i + 2)).equalsIgnoreCase(a + " " + b)) back++;
                if (again(lm, before, a, b).equalsIgnoreCase(a)) apart++; // "i" is written "I"
            }
        }
        String m = "seed " + seed + ": " + back + " back, " + apart + " left apart, of " + tried;
        System.out.println(m);
        assertTrue(m, back > tried * 0.9);
        assertTrue(m, apart > tried * 0.97);
    }

    @Test public void aNewLineIsANewSentence() throws Exception {
        LanguageModel a = model("en"), b = model("en");
        a.history("I want to\n");
        b.history("I want to.\n");
        assertEquals(b.predictNext(Text.context("I want to.\n"), 3), a.predictNext(Text.context("I want to\n"), 3));
    }

    @Test public void completesWords() {
        assertTrue(lm.suggest(START, "tomorr", centres("tomorr"), touch).ranked.contains("tomorrow"));
    }

    @Test public void contextPredictsTheNextWord() {
        assertEquals("you", lm.predictNext(Text.context("Thank "), 3).get(0));
    }

    @Test public void readsDrawnWords() {
        for (String w : "hello,keyboard,people,because,without".split(",")) assertEquals(w, swipe(lm, "", w));
        assertEquals("a double letter leaves no mark", "tomorrow", swipe(lm, "see you ", "tomorow"));
        assertEquals("don't", swipe(lm, "i ", "dont"));
    }

    @Test public void drawnWordsDoNotDependOnSpeed() {
        List<float[]> fast = Arrays.asList(new float[]{0, 0}, new float[]{0, 0}, new float[]{1080, 0});
        List<float[]> slow = new ArrayList<>();
        for (int i = 0; i <= 1080; i += 4) slow.add(new float[]{i, 0});
        float[][] a = touch.trace(fast), b = touch.trace(slow);
        assertEquals(a.length, b.length);
        for (int i = 0; i < a.length; i++) assertArrayEquals(a[i], b[i], 0.01f);
    }

    @Test public void italian() throws Exception { check("/it.tsv"); }

    @Test public void learningLeavesAloneWhatTheDictionaryKnows() throws Exception { check("/it-learned.tsv"); }

    /** Goes through a file of cases: its header says what the columns are. */
    private void check(String file) throws Exception {
        LanguageModel it = model("it"), both = model("it", "en");
        int cases = 0;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(getClass().getResourceAsStream(file),
                StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) {
                if (line.startsWith("#")) continue;
                String[] f = line.split("\t");
                String[] prev = Text.context(f[1]);
                switch (f[0]) {
                    case "learn":
                        for (int i = 0; i < Integer.parseInt(f[3]); i++) {
                            it.learn(prev, f[2]);
                            both.learn(prev, f[2]);
                        }
                        break;
                    case "next":
                        assertEquals(line, f[3], it.predictNext(prev, 1).get(0));
                        assertEquals(line + " (both)", f[3], both.predictNext(prev, 1).get(0));
                        break;
                    case "swipe": assertEquals(line, f[3], swipe(it, f[1], f[2])); break;
                    case "again":
                        String[] two = f[2].split(" ");
                        assertEquals(line, f[3], again(it, f[1], two[0], two[1]));
                        assertEquals(line + " (both)", f[3], again(both, f[1], two[0], two[1]));
                        break;
                    default: assertEquals(line, f[3], space(f[0].equals("both") ? both : it, f[1], f[2]));
                }
                cases++;
            }
        }
        assertTrue(cases > 10);
    }

    @Test public void aContractionIsNotAWordOfTheOtherLanguage() throws Exception {
        List<String> next = model("it", "en").predictNext(Text.context("you're "), 3);
        assertEquals(model("en").predictNext(Text.context("you're "), 3), next); // "re" is Italian
    }

    @Test public void findsPreviousWords() {
        assertArrayEquals(new String[]{"", "well", "hello"}, Text.context("Well, Hello "));
        assertArrayEquals(new String[]{null, "", "o'clock"}, Text.context("O'clock "));
        assertArrayEquals(new String[]{"", "i", "don't"}, Text.context("I don't "));
        assertArrayEquals(new String[]{"", "at", "d'"}, Text.context("at d'"));
        assertArrayEquals(new String[]{null, null, ""}, Text.context("Done. "));
        assertArrayEquals(new String[]{null, null, ""}, Text.context(""));
    }

    @Test public void everyLetterKeepsItsTouch() {
        assertEquals(8, Text.lower("İstanbul").length());
    }

    // ------------------------------------------------------------ learning

    @Test public void learnsUserWordsAndNextWords() throws Exception {
        LanguageModel m = model("en");
        m.learn(START, "zorbex");
        m.learn(START, "zorbex");
        assertNull("a learned word is not corrected", m.suggest(START, "zorbex", centres("zorbex"), touch).autocorrect);
        String[] hello = Text.context("Hello ");
        for (int i = 0; i < 3; i++) m.learn(hello, "zorbex");
        assertEquals("zorbex", m.predictNext(hello, 3).get(0));

        LanguageModel copy = model("en");
        copy.loadUser(new StringReader(m.snapshot() + "garbage\tline\nu\tbad\tNaN\n"));
        assertEquals("zorbex", copy.predictNext(hello, 3).get(0));

        copy.remove("zorbex");
        assertFalse(copy.predictNext(hello, 3).contains("zorbex"));
    }

    @Test public void aForgottenWordStaysForgottenUntilTypedAgain() throws Exception {
        LanguageModel m = model("en");
        m.remove("tomorrow");
        LanguageModel copy = model("en");
        copy.loadUser(new StringReader(m.snapshot()));
        assertFalse(copy.suggest(START, "tomorr", centres("tomorr"), touch).ranked.contains("tomorrow"));
        copy.learn(START, "tomorrow");
        assertTrue(copy.suggest(START, "tomorr", centres("tomorr"), touch).ranked.contains("tomorrow"));
    }

    @Test public void showsTheWordsOfTheUserAndGivesBackTheRemovedOnes() throws Exception {
        LanguageModel m = model("en");
        write(m, "hello", 2);
        write(m, "zorbex", 2);
        write(m, "helko", 1);
        assertEquals("the last used at the end", Arrays.asList("zorbex", "helko"),
                new ArrayList<>(m.ownWords().keySet()));
        m.remove("zorbex");
        m.remove("tomorrow");
        assertEquals(Collections.singletonMap("helko", 1), m.ownWords());
        assertEquals("nothing is left of the others", Collections.singletonList("tomorrow"), m.removedWords());
        m.restore("tomorrow");
        assertTrue(m.suggest(START, "tomorr", centres("tomorr"), touch).ranked.contains("tomorrow"));
    }

    @Test public void whatIsLearnedAfterForgettingAWordSurvivesALoad() throws Exception {
        LanguageModel m = model("en");
        m.remove("o'clock"); // as context it is "clock"
        m.learn(Text.context("clock "), "zorbex");
        LanguageModel copy = model("en");
        copy.loadUser(new StringReader(m.snapshot()));
        assertEquals(m.snapshot(), copy.snapshot());
    }

    @Test public void aTypoUsedOnceIsNotAWord() throws Exception {
        LanguageModel m = model("en");
        m.learn(START, "helko");
        assertEquals("hello", space(m, "", "helko"));
        m.refuse(START, "hello", "helko"); // correction undone with backspace: now it is one
        assertEquals("helko", space(m, "", "helko"));
    }

    @Test public void aTypoUsedOftenDoesNotReplaceTheRightWord() throws Exception {
        LanguageModel m = model("en");
        write(m, "helko", 10);
        assertEquals("hello", space(m, "", "hello"));
        assertEquals("helko", space(m, "", "helko"));
        m.refuse(START, "hello", "helko");
        assertEquals("hello", space(m, "", "hello"));
    }

    @Test public void aForgottenWordLeavesNoTrace() throws Exception {
        LanguageModel m = model("en");
        for (int i = 0; i < 300; i++) m.learn(Text.context("see the "), "zorbex");
        m.learn(Text.context("the zorbex "), "the");
        m.learn(Text.context("zorbex the "), "the");
        m.learn(Text.context("zorbex' "), "the");
        m.remove("zorbex");
        assertEquals("FREEKEY1\nu\tthe\t3\nb\tthe\tthe\t1.0\n", m.snapshot());
        assertEquals("tomorrow", space(m, "the ", "tommorow"));
        m.remove("you");
        assertNotEquals("thank you", space(m, "", "thankyou"));
    }

    @Test public void learningAWordOfOneLanguageDoesNotTurnItIntoTheOther() throws Exception {
        for (String[] order : new String[][]{{"it", "en"}, {"en", "it"}}) {
            LanguageModel m = model(order);
            for (int i = 0; i < 5; i++) m.learn(Text.context("per "), "i");
            assertEquals("i", space(m, "per ", "i"));
            assertEquals("I", space(m, "see ", "i"));
        }
    }

    @Test public void remembersTheCapitalsOfTheUser() throws Exception {
        LanguageModel m = model("en");
        write(m, "Zorbex", 1);
        assertEquals("once may be a slip", "zorbex", space(m, "the ", "zorbex"));
        write(m, "Zorbex", 3);
        assertEquals("Zorbex", space(m, "the ", "zorbex"));
        assertTrue(m.predictNext(Text.context("the "), 3).contains("Zorbex"));
        write(m, "Keyboard", 2);
        assertEquals("the dictionary knows better", "keyboard", swipe(m, "the ", "keyboard"));

        LanguageModel copy = model("en");
        copy.loadUser(new StringReader(m.snapshot() + "h\tbad\tBad\tNaN\n"));
        assertEquals("Zorbex", space(copy, "the ", "zorbex"));
        write(copy, "zorbex", 1);
        assertEquals("they changed their mind", "zorbex", space(copy, "the ", "zorbex"));
    }

    @Test public void capitalsThatAreNotTheUsersTeachNothing() throws Exception {
        LanguageModel m = model("en");
        for (int i = 0; i < 20; i++) { m.wrote("Zorbex", "Zorbex", false); m.learn(START, "Zorbex"); }
        assertEquals("zorbex", space(m, "the ", "zorbex"));
        write(m, "plimfo", 5);
        write(m, "Plimfo", 2);
        assertEquals("a title does not outweigh the habit", "plimfo", space(m, "the ", "plimfo"));
    }

    @Test public void aCapitalUndoneStaysUndone() throws Exception {
        LanguageModel m = model("en");
        m.wrote("paris", "Paris", true);
        m.learn(Text.context("to "), "Paris");
        m.refuse(Text.context("to "), "Paris", "paris");
        m.insist("paris", "Paris", true);
        assertEquals("paris", space(m, "going to ", "paris"));
        write(m, "Paris", 1);
        assertEquals("until they write it themselves", "Paris", space(m, "going to ", "paris"));
    }

    @Test public void aRepeatedSlipNeedsLessEvidenceUntilUndone() throws Exception {
        LanguageModel m = model("en"), other = model("en");
        String before = "see ", typed = "form", meant = "from";
        for (int i = 0; i < 8; i++) {
            m.wrote(typed, meant, true);
            m.learn(Text.context("away "), meant);
            other.learn(Text.context("away "), meant);
        }
        assertEquals("both are words", typed, space(other, before, typed));
        LanguageModel copy = model("en");
        copy.loadUser(new StringReader(m.snapshot()));
        assertEquals(meant, space(copy, before, typed));
        copy.refuse(Text.context("away "), meant, typed);
        copy.insist(typed, meant, true);
        assertEquals(typed, space(copy, before, typed));
        copy.wrote(typed, meant, true);
        assertEquals("starts over", typed, space(copy, before, typed));
    }

    @Test public void aWordCutShortIsNotASlip() throws Exception {
        LanguageModel m = model("en");
        for (int i = 0; i < 10; i++) m.wrote("keyb", "keyboard", true);
        assertFalse(m.snapshot().contains("keyb"));
    }

    @Test public void habitsAreForgottenAndBounded() throws Exception {
        LanguageModel m = model("en");
        write(m, "Zorbex", 3);
        m.wrote("zorbx", "zorbex", true);
        m.remove("zorbex");
        assertEquals("FREEKEY1\n", m.snapshot().replaceAll("(?m)^u\tthe\t.*\n", ""));
        for (char a = 'a'; a <= 'z'; a++) for (char b = 'a'; b <= 'z'; b++) for (char c = 'a'; c <= 'z'; c++)
            m.wrote("zz" + a + b + c, "the", true);
        assertEquals(2000, m.snapshot().split("\nh\t").length - 1);
    }

    @Test public void theLastTwoWordsSayMoreThanTheLast() throws Exception {
        LanguageModel m = model("en");
        String[] green = Text.context("green chair "), red = Text.context("red chair ");
        for (int i = 0; i < 4; i++) { m.learn(green, "zorbex"); m.learn(red, "blonk"); }
        assertEquals("zorbex", m.predictNext(green, 3).get(0));
        assertEquals("blonk", m.predictNext(red, 3).get(0));
        assertTrue("falls back to the last word", m.predictNext(Text.context("blue chair "), 3).contains("zorbex"));
    }

    @Test public void recentUseWeighsMore() throws Exception {
        LanguageModel m = model("en");
        String[] hello = Text.context("Hello ");
        for (String w : new String[]{"zorbex", "blonk", "zorbex"}) {
            for (int i = 0; i < 100; i++) m.learn(hello, w);
            assertEquals("used as much as the other, but later", w, m.predictNext(hello, 3).get(0));
        }
    }

    @Test public void oneMistakeIsTakenBackEntirely() throws Exception {
        LanguageModel m = model("en");
        m.learn(Text.context("see you "), "zorbex blonk");
        m.unlearn(Text.context("see you "), "zorbex blonk");
        assertEquals("FREEKEY1\n", m.snapshot());
    }

    @Test public void whatIsLearnedOrReadPredictsTheSame() throws Exception {
        LanguageModel m = model("it", "en");
        for (String w : "house house house zorbex zorbex zorbex blonk casa casa don't don't".split(" "))
            m.learn(START, w);
        m.unlearn(START, "house");
        m.remove("blonk");
        // where only the words count: the uses of sequences are saved rounded
        String[] chair = Text.context("green chair ");
        LanguageModel copy = model("it", "en");
        copy.loadUser(new StringReader(m.snapshot()));
        for (String w : "hous,zorbe,cas,don".split(",")) {
            assertEquals(w, m.nextChar(chair, w), copy.nextChar(chair, w));
            assertEquals(w, m.suggest(chair, w, centres(w), touch).ranked,
                    copy.suggest(chair, w, centres(w), touch).ranked);
        }
        assertTrue(m.suggest(chair, "zorbe", centres("zorbe"), touch).ranked.contains("zorbex"));
    }

    @Test public void readsTheFileOfTheFirstVersion() throws Exception {
        LanguageModel m = model("en");
        m.loadUser(new StringReader("FREEKEY1\nu\thello\t3\nu\tzorbex\t12\nb\thello\tzorbex\t12\nx\ttomorrow\n"));
        assertEquals("zorbex", m.predictNext(Text.context("Hello "), 3).get(0));
        assertEquals("FREEKEY1\nu\thello\t3\nu\tzorbex\t12\nb\thello\tzorbex\t12.0\nx\ttomorrow\n", m.snapshot());
    }

    @Test public void theLeastUsefulIsDroppedFirst() throws Exception {
        StringBuilder file = new StringBuilder("FREEKEY1\n");
        for (int i = 0; i < 50000; i++) {
            String w = "";
            for (int n = i; w.length() < 4; n /= 26) w += (char) ('a' + n % 26);
            int uses = i == 10000 ? 90 : 1; // an old word, but often used
            file.append("u\tq").append(w).append('\t').append(uses).append("\nb\tq").append(w).append("\tq").append(w)
                    .append('\t').append(uses).append('\n');
            if (i == 0 || i == 10000 || i == 49999) file.append("#").append(w).append('\n');
        }
        LanguageModel m = model("en");
        m.loadUser(new StringReader(file.toString()));
        String saved = m.snapshot();
        assertEquals(20000, saved.lines().filter(l -> l.startsWith("u\t")).count());
        assertEquals(40000, saved.lines().filter(l -> l.startsWith("b\t")).count());
        String[] marked = file.toString().lines().filter(l -> l.startsWith("#"))
                .map(l -> "u\tq" + l.substring(1) + "\t").toArray(String[]::new);
        assertFalse("used once, long ago", saved.contains(marked[0]));
        assertTrue("used often", saved.contains(marked[1]));
        assertTrue("used last", saved.contains(marked[2]));
    }
}
