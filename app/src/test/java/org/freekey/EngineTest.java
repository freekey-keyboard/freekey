package org.freekey;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.BeforeClass;
import org.junit.Test;

/** The keys. */
public class EngineTest {
    static List<List<Key>> rows;
    static List<Key> keys = new ArrayList<>();

    @BeforeClass
    public static void setUp() {
        rows = Key.page(Key.PAGE_LETTERS, false, Key.NUMBERS_ROW);
        Key.layout(rows, 0, 1080, 0, 150);
        for (List<Key> r : rows) keys.addAll(r);
    }

    static Key key(char c) {
        for (Key k : keys) if (k.code == c) return k;
        throw new AssertionError(c);
    }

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
}
