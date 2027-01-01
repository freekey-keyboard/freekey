package org.freekey;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * The settings and the learned words in one file, sealed with a password: "FKBACKUP", version, PBKDF2-HMAC-SHA256
 * iterations, salt, nonce, then AES-256-GCM with the header as associated data.
 */
final class Backup {
    static final int ITERATIONS = 600_000;
    private static final byte[] MAGIC = "FKBACKUP".getBytes(StandardCharsets.US_ASCII);
    private static final int VERSION = 1, SALT = 16, NONCE = 12, TAG = 16, HEADER = MAGIC.length + 1 + 4 + SALT + NONCE;

    private Backup() {}

    static boolean isBackup(byte[] file) {
        return file.length >= HEADER + TAG && Arrays.equals(Arrays.copyOf(file, MAGIC.length), MAGIC)
                && file[MAGIC.length] == VERSION;
    }

    static byte[] seal(String plain, String password, int iterations) throws GeneralSecurityException {
        SecureRandom random = new SecureRandom();
        byte[] salt = new byte[SALT], nonce = new byte[NONCE];
        random.nextBytes(salt);
        random.nextBytes(nonce);
        ByteBuffer header = ByteBuffer.allocate(HEADER).put(MAGIC).put((byte) VERSION).putInt(iterations).put(salt)
                .put(nonce);
        Cipher c = cipher(Cipher.ENCRYPT_MODE, password, salt, iterations, nonce, header.array());
        byte[] sealed = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
        return ByteBuffer.allocate(HEADER + sealed.length).put(header.array()).put(sealed).array();
    }

    /** Throws if the password is wrong or the file was changed: GCM cannot tell the two apart. */
    static String open(byte[] file, String password) throws GeneralSecurityException {
        if (!isBackup(file)) throw new GeneralSecurityException("not a backup");
        ByteBuffer in = ByteBuffer.wrap(file, MAGIC.length + 1, HEADER - MAGIC.length - 1);
        int iterations = in.getInt();
        // or it would take hours
        if (iterations < 1 || iterations > 10 * ITERATIONS) throw new GeneralSecurityException("damaged");
        byte[] salt = new byte[SALT], nonce = new byte[NONCE];
        in.get(salt).get(nonce);
        Cipher c = cipher(Cipher.DECRYPT_MODE, password, salt, iterations, nonce, Arrays.copyOf(file, HEADER));
        return new String(c.doFinal(file, HEADER, file.length - HEADER), StandardCharsets.UTF_8);
    }

    private static Cipher cipher(int mode, String password, byte[] salt, int iterations, byte[] nonce, byte[] header)
            throws GeneralSecurityException {
        // è typed either way
        byte[] secret = Normalizer.normalize(password, Normalizer.Form.NFC).getBytes(StandardCharsets.UTF_8);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(mode, new SecretKeySpec(pbkdf2(secret, salt, iterations), "AES"), new GCMParameterSpec(TAG * 8, nonce));
        c.updateAAD(header);
        return c;
    }

    /** RFC 8018, for one block of 32 bytes: Android 7 has HmacSHA256 but not the PBKDF2 that uses it. */
    static byte[] pbkdf2(byte[] password, byte[] salt, int iterations) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            // an empty key is refused; HMAC pads keys with zeros
            mac.init(new SecretKeySpec(password.length > 0 ? password : new byte[1], "HmacSHA256"));
            mac.update(salt);
            byte[] u = mac.doFinal(new byte[]{0, 0, 0, 1}), t = u.clone();
            for (int i = 1; i < iterations; i++) {
                u = mac.doFinal(u);
                for (int j = 0; j < t.length; j++) t[j] ^= u[j];
            }
            return t;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e); // every Java and Android has it
        }
    }

    /**
     * One line per setting, "p", its type, key and value; then the words file as it is. A value with a tab
     * or a newline is left out.
     */
    static String pack(Map<String, ?> settings, String words) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, ?> e : settings.entrySet()) {
            Object v = e.getValue();
            String type = v instanceof String ? "s" : v instanceof Boolean ? "b" : v instanceof Float ? "f"
                    : v instanceof Long ? "l" : null;
            String line = e.getKey() + "\t" + v;
            if (type != null && line.indexOf('\n') < 0 && line.indexOf('\t') == line.lastIndexOf('\t'))
                sb.append("p\t").append(type).append('\t').append(line).append('\n');
        }
        return sb.append(words).toString();
    }

    static Map<String, Object> settings(String plain) {
        Map<String, Object> settings = new LinkedHashMap<>();
        for (String line : plain.split("\n")) {
            String[] f = line.split("\t", -1);
            if (f.length != 4 || !f[0].equals("p")) continue;
            try {
                switch (f[1]) {
                    case "s": settings.put(f[2], f[3]); break;
                    case "b": settings.put(f[2], Boolean.parseBoolean(f[3])); break;
                    case "f": settings.put(f[2], Float.parseFloat(f[3])); break;
                    case "l": settings.put(f[2], Long.parseLong(f[3])); break;
                }
            } catch (NumberFormatException ignored) { /* skip a damaged line */ }
        }
        return settings;
    }

    static String words(String plain) {
        StringBuilder sb = new StringBuilder();
        for (String line : plain.split("\n")) if (!line.startsWith("p\t")) sb.append(line).append('\n');
        return sb.toString();
    }
}
