package org.freekey;

import java.io.BufferedReader;
import java.io.IOException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/**
 * The list of emoji, the recent ones and the chosen skin tones. Plain Java (no Android types) so it can
 * be unit-tested on the JVM.
 */
final class Emojis {
    static final int MAX_RECENT = 30;
    private static final String NOT_WORD = "[^\\p{L}\\p{N}'+]+";

    /**
     * Reads res/raw/emoji.txt: groups of emoji, each followed by its skin-tone variants, without what cannot be drawn.
     * What each one is searched by goes into {@code names}, under the emoji's first form.
     */
    static List<List<List<String>>> parse(BufferedReader in, Predicate<String> drawable,
            Map<String, Names> names) throws IOException {
        List<List<List<String>>> groups = new ArrayList<>();
        for (String line; (line = in.readLine()) != null; ) {
            if (line.equals("#") || line.startsWith("# ")) continue; // an emoji starts with # too
            if (line.isEmpty()) {
                groups.add(new ArrayList<>());
                continue;
            }
            String[] f = line.split("\t");
            List<String> emoji = new ArrayList<>();
            for (String s : f[0].split(" ")) if (drawable.test(s)) emoji.add(s);
            if (emoji.isEmpty()) continue;
            groups.get(groups.size() - 1).add(emoji);
            if (f.length > 2) names.put(emoji.get(0), new Names(fold(f[1]), fold(f[2])));
        }
        groups.removeIf(List::isEmpty);
        return groups;
    }

    /** Lowercase, without accents, with plain apostrophes: "Caffè d’orzo" and "caffe d'orzo" are the same. */
    static String fold(String s) {
        return Normalizer.normalize(s.toLowerCase(Locale.ROOT), Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .replace('’', '\'');
    }

    /** What an emoji is searched by, folded: its spoken names, one per language, and its keywords. */
    static final class Names {
        private final List<String> said, keys;
        private final String[] words; // of both, those of the spoken names first
        private final int spoken;     // how many words the spoken names have

        Names(String said, String keys) {
            this.said = Arrays.asList(said.split("\\|"));
            this.keys = Arrays.asList(keys.split("\\|"));
            String[] a = said.split(NOT_WORD), b = keys.split(NOT_WORD);
            words = Arrays.copyOf(a, a.length + b.length);
            System.arraycopy(b, 0, words, a.length, b.length);
            spoken = a.length;
        }

        /** How well they match the folded query: -1 if one of its words begins none of them. */
        private int match(String query) {
            int sum = said.contains(query) ? 6 : keys.contains(query) ? 4 : 0;
            for (String asked : query.split(NOT_WORD)) {
                int best = -1;
                for (int i = 0; i < words.length; i++)
                    if (words[i].startsWith(asked))
                        best = Math.max(best, (words[i].length() == asked.length() ? 2 : 0) + (i < spoken ? 1 : 0));
                if (best < 0) return -1;
                sum += best;
            }
            return sum;
        }
    }

    /**
     * The emoji with a name in which every word of the query begins a word, the best first: the recent ones, newest
     * first; then a name that is the query, whole words before beginnings, a word of the spoken name before a
     * keyword; then as in the panel.
     */
    static List<List<String>> find(List<List<List<String>>> groups, Map<String, Names> names, String query,
            List<String> recent) {
        String q = fold(query).trim().replaceAll("\\s+", " ");
        List<List<String>> found = new ArrayList<>();
        if (q.replaceAll(NOT_WORD, "").isEmpty()) return found;
        Map<List<String>, Integer> score = new HashMap<>();
        for (List<List<String>> group : groups)
            for (List<String> emoji : group) {
                Names n = names.get(emoji.get(0));
                int match = n == null ? -1 : n.match(q);
                if (match < 0) continue;
                found.add(emoji);
                int used = 0; // how many recent ones are newer
                while (used < recent.size() && !emoji.contains(recent.get(used))) used++;
                score.put(emoji, 100 * (recent.size() - used) + match);
            }
        found.sort((a, b) -> score.get(b) - score.get(a)); // stable: the panel's order among equals
        return found;
    }

    /** All the forms of the emoji that has this one; null if there are no others. */
    static List<String> variants(List<List<List<String>>> groups, String s) {
        for (List<List<String>> group : groups)
            for (List<String> emoji : group) if (emoji.size() > 1 && emoji.contains(s)) return emoji;
        return null;
    }

    /** The variant to show: the one chosen last, or the plain one. */
    static String shown(List<String> emoji, List<String> chosen) {
        for (String s : emoji) if (chosen.contains(s)) return s;
        return emoji.get(0);
    }

    /** The chosen variants, after choosing this one. */
    static List<String> choose(List<String> chosen, List<String> emoji, String variant) {
        List<String> out = new ArrayList<>(chosen);
        out.removeAll(emoji);
        if (!variant.equals(emoji.get(0))) out.add(variant);
        return out;
    }

    /** The first emoji {@link #find finds} that is called exactly so, with all its skin tones, or null. */
    static List<String> called(List<List<List<String>>> groups, Map<String, Names> names, String word,
            List<String> recent) {
        String w = fold(word);
        List<List<String>> exact = new ArrayList<>(); // first, because to search them all at every key is slow
        for (List<List<String>> group : groups)
            for (List<String> e : group) {
                Names n = names.get(e.get(0));
                if (n != null && (n.said.contains(w) || n.keys.contains(w))) exact.add(e);
            }
        List<List<String>> found = find(Collections.singletonList(exact), names, word, recent);
        return found.isEmpty() ? null : found.get(0);
    }

    /** The recent emoji, newest first, after using this one. */
    static List<String> use(List<String> recent, String s) {
        List<String> out = new ArrayList<>(recent);
        out.remove(s);
        out.add(0, s);
        return out.subList(0, Math.min(MAX_RECENT, out.size()));
    }
}
