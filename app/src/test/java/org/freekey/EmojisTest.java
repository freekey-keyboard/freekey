package org.freekey;

import static org.junit.Assert.*;

import java.io.BufferedReader;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import org.junit.Test;

public class EmojisTest {
    private static final List<String> WAVE = Arrays.asList("👋", "👋🏻", "👋🏽");

    @Test public void readsGroupsAndSkipsWhatCannotBeDrawn() throws Exception {
        String file = "# licence\n#\n\n😀\n🫠\n\n🫠\n\n👋 👋🏻 👋🏼 👋🏽\n#️⃣\n";
        List<List<List<String>>> groups = Emojis.parse(new BufferedReader(new StringReader(file)),
                s -> !s.equals("🫠") && !s.equals("👋🏼"), new HashMap<>());
        assertEquals(Arrays.asList(Collections.singletonList(Collections.singletonList("😀")),
                Arrays.asList(WAVE, Collections.singletonList("#️⃣"))), groups);
        assertEquals(WAVE, Emojis.variants(groups, "👋🏽"));
        assertNull("only one form", Emojis.variants(groups, "😀"));
    }

    private static List<List<List<String>>> realList(Map<String, Emojis.Names> names) throws Exception {
        try (BufferedReader in = Files.newBufferedReader(Paths.get("src/main/res/raw/emoji.txt"))) {
            return Emojis.parse(in, s -> true, names);
        }
    }

    @Test public void theRealListIsWhole() throws Exception {
        List<List<List<String>>> groups = realList(new HashMap<>());
        assertEquals("the groups of Unicode, without the components", 9, groups.size());
        List<String> all = new ArrayList<>();
        for (List<List<String>> group : groups)
            for (List<String> emoji : group) {
                assertTrue("none, one or two people with a skin tone: " + emoji,
                        Arrays.asList(1, 6, 26).contains(emoji.size()));
                all.addAll(emoji);
            }
        assertTrue(all.size() > 3900);
        assertEquals("each one once", all.size(), new HashSet<>(all).size());
        assertTrue(all.containsAll(Arrays.asList("😀", "👩‍👩‍👧‍👦", "🇮🇹", "👩🏻‍🤝‍👨🏿", "❤️")));
    }

    @Test public void foundByNameInEitherLanguage() throws Exception {
        Map<String, Emojis.Names> names = new HashMap<>();
        List<List<List<String>>> groups = realList(names);
        List<String> none = Collections.emptyList();
        assertEquals("the one so named first", "🐈", Emojis.find(groups, names, "gatto", none).get(0).get(0));
        assertEquals("🐈", Emojis.find(groups, names, " Cat ", none).get(0).get(0));
        assertEquals("accents and case aside", "☕", Emojis.find(groups, names, "CAFFE", none).get(0).get(0));
        assertEquals("every word", Collections.singletonList(Arrays.asList("👍", "👍🏻", "👍🏼", "👍🏽", "👍🏾", "👍🏿")),
                Emojis.find(groups, names, "thumbs up", none));
        assertTrue("a beginning is enough",
                Emojis.find(groups, names, "piz", none).contains(Collections.singletonList("🍕")));
        assertEquals("the recent ones first", "❤️",
                Emojis.find(groups, names, "cuore", Arrays.asList("😀", "❤️")).get(0).get(0));
        assertTrue(Emojis.find(groups, names, "  ", none).isEmpty());
        assertTrue(Emojis.find(groups, names, "zzzz", none).isEmpty());
    }

    @Test public void aWordSuggestsTheEmojiCalledExactlySoTheRecentOneFirst() throws Exception {
        Map<String, Emojis.Names> names = new HashMap<>();
        List<List<List<String>>> all = realList(names);
        assertEquals("🍕", Emojis.called(all, names, "Pizza", Collections.emptyList()).get(0));
        assertEquals("🎂", Emojis.called(all, names, "compleanno", Collections.emptyList()).get(0));
        assertEquals("🎉", Emojis.called(all, names, "compleanno", Collections.singletonList("🎉")).get(0));
        assertNull("only the beginning", Emojis.called(all, names, "pizz", Collections.emptyList()));
    }

    @Test public void recentOnesAreNewestFirstOnceAndLimited() {
        List<String> recent = Collections.emptyList();
        for (String s : new String[]{"😀", "😃", "😀"}) recent = Emojis.use(recent, s);
        assertEquals(Arrays.asList("😀", "😃"), recent);
        for (int i = 0; i < 50; i++) recent = Emojis.use(recent, "e" + i);
        assertEquals(Emojis.MAX_RECENT, recent.size());
        assertEquals("e49", recent.get(0));
    }

    @Test public void theLastSkinToneIsShown() {
        List<String> chosen = Emojis.choose(Collections.singletonList("👍🏿"), WAVE, "👋🏻");
        chosen = Emojis.choose(chosen, WAVE, "👋🏽");
        assertEquals(Arrays.asList("👍🏿", "👋🏽"), chosen);
        assertEquals("👋🏽", Emojis.shown(WAVE, chosen));
        chosen = Emojis.choose(chosen, WAVE, "👋");
        assertEquals("the plain one needs no memory", Collections.singletonList("👍🏿"), chosen);
        assertEquals("👋", Emojis.shown(WAVE, chosen));
    }

    @Test public void thePanelIsAsHighAsTheLetters() {
        for (boolean numberRow : new boolean[]{false, true}) {
            List<List<Key>> rows = Key.page(Key.PAGE_EMOJI, numberRow, Key.NUMBERS_ROW);
            assertEquals(Key.page(Key.PAGE_LETTERS, numberRow, Key.NUMBERS_ROW).size(), rows.size());
            Key.layout(rows, 0, 1080, 0, 150);
            float last = (rows.size() - 0.5f) * 150;
            assertEquals(Key.LETTERS, Key.keyAt(rows, 0, last).code);
            assertEquals(Key.DELETE, Key.keyAt(rows, 1080, last).code);
            assertNull("the panel is there", Key.keyAt(rows, 540, 75));
        }
    }
}
