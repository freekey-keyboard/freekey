package org.freekey;

import static org.junit.Assert.*;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

import org.junit.Test;

public class BackupTest {
    private static final int FEW = 1000; // the real count is for people, not for tests

    @Test public void pbkdf2MatchesKnownAnswers() {
        assertEquals("55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc",
                hex(Backup.pbkdf2(bytes("passwd"), bytes("salt"), 1)));
        assertEquals("120fb6cffcf8b32c43e7225256c4f837a86548c92ccc35480805987cb70be17b",
                hex(Backup.pbkdf2(bytes("password"), bytes("salt"), 1)));
        assertEquals("c5e478d59288c841aa530db6845c4c8d962893a001ce4e11a4963873aa98134a",
                hex(Backup.pbkdf2(bytes("password"), bytes("salt"), 4096)));
    }

    @Test public void pbkdf2MatchesTheJdk() throws Exception {
        String password = "pàsswörd😀";
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        byte[] jdk = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(new PBEKeySpec(password.toCharArray(), salt, FEW, 256)).getEncoded();
        assertArrayEquals(jdk, Backup.pbkdf2(bytes(password), salt, FEW));
    }

    @Test public void sealedTextOpensWithItsPassword() throws Exception {
        String text = "perché 😀\nzorbex\t3\n";
        assertEquals(text, Backup.open(Backup.seal(text, "correct horse", FEW), "correct horse"));
    }

    @Test public void theSamePasswordComposedOrNotOpensIt() throws Exception {
        assertEquals("x", Backup.open(Backup.seal("x", "perché sicura", FEW), "perché sicura"));
    }

    @Test(expected = GeneralSecurityException.class)
    public void wrongPasswordIsRefused() throws Exception {
        Backup.open(Backup.seal("secret", "correct horse", FEW), "correct hors");
    }

    @Test public void anyChangedByteIsRefused() throws Exception {
        byte[] file = Backup.seal("some learned words", "correct horse", FEW);
        for (int i = 9; i < file.length; i++) { // the magic and the version are checked by isBackup
            byte[] bad = file.clone();
            bad[i] ^= 1;
            try {
                Backup.open(bad, "correct horse");
                fail("byte " + i);
            } catch (GeneralSecurityException expected) {
                // as it should
            }
        }
    }

    @Test public void onlyFreeKeyFilesLookLikeBackups() throws Exception {
        byte[] file = Backup.seal("", "correct horse", FEW);
        assertTrue(Backup.isBackup(file));
        assertFalse(Backup.isBackup(new byte[0]));
        assertFalse(Backup.isBackup(Arrays.copyOf(file, file.length - 1)));
        byte[] random = new byte[200];
        new SecureRandom().nextBytes(random);
        assertFalse(Backup.isBackup(random));
        byte[] later = file.clone();
        later[8] = 2;
        assertFalse("a version this one cannot read", Backup.isBackup(later));
    }

    @Test(timeout = 5000) public void absurdIterationCountsAreRefusedAtOnce() throws Exception {
        byte[] file = Backup.seal("x", "correct horse", FEW);
        for (int count : new int[]{0, Integer.MAX_VALUE}) {
            byte[] bad = file.clone();
            for (int i = 0; i < 4; i++) bad[9 + i] = (byte) (count >>> 24 - 8 * i);
            try {
                Backup.open(bad, "correct horse");
                fail("count " + count);
            } catch (GeneralSecurityException expected) {
                // as it should
            }
        }
    }

    @Test public void packKeepsTheSettingsTypesAndTheWords() {
        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("theme", "violet");
        settings.put("swipe", false);
        settings.put("left", 0.125f);
        settings.put("clear_stamp", 1234567890123L);
        settings.put("broken", "a\tb");
        String words = "FREEKEY1\nu\tzorbex\t3\nb\tvery\tgood\t2.0\n";
        String plain = Backup.pack(settings, words);
        settings.remove("broken"); // a tab could not be told from the next field
        assertEquals(settings, Backup.settings(plain));
        assertEquals(words, Backup.words(plain));
    }

    @Test public void unreadableSettingsAreLeftOut() {
        String plain = "p\n" + "p\tf\tleft\n" + "p\tf\tleft\twide\n" + "p\tl\tstamp\t1.5\n" + "p\tz\ttheme\tgray\n"
                + "p\ts\ttheme\tgray\tviolet\n" + "\u0000\n\n" + "p\tb\tswipe\ttrue\n";
        assertEquals(Map.of("swipe", true), Backup.settings(plain));
        assertEquals(Map.of(), Backup.settings(""));
    }

    private static byte[] bytes(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    private static String hex(byte[] b) { return String.format("%064x", new BigInteger(1, b)); }
}
