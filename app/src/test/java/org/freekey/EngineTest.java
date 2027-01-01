package org.freekey;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.List;

import org.junit.BeforeClass;
import org.junit.Test;

/** The keys. */
public class EngineTest {
    static List<List<Key>> rows;
    static List<Key> keys = new ArrayList<>();

    @BeforeClass
    public static void setUp() {
        rows = Key.page(Key.PAGE_LETTERS);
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
}
