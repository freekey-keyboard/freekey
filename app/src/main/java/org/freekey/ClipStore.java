package org.freekey;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyPermanentlyInvalidatedException;
import android.security.keystore.KeyProperties;
import android.security.keystore.UserNotAuthenticatedException;
import android.util.Base64;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.KeyStoreException;
import java.security.PrivateKey;
import java.security.ProviderException;
import java.security.PublicKey;
import java.security.UnrecoverableKeyException;
import java.security.cert.Certificate;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import javax.crypto.spec.SecretKeySpec;

/**
 * The clipboard history, encrypted. Anyone holding the public key can add to it, so the keyboard can always save;
 * reading needs the private key, which the system releases only just after the phone's PIN, pattern or password.
 *
 * One line per text: time|wrapped AES key|IV|ciphertext. The AES key is new at every start of the process, so
 * opening the history costs one slow private-key operation per start, not one per text.
 */
final class ClipStore {
    static final int MAX_CLIPS = 30, MAX_LENGTH = 20_000;
    /** How long the system lets the private key work after an unlock. */
    private static final int UNLOCK_SECONDS = 60;
    private static final String ALIAS = "clips", KEYSTORE = "AndroidKeyStore";
    private static final OAEPParameterSpec OAEP =
            new OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT);
    private static final String UNWRAP = "RSA/ECB/OAEPWithSHA-256AndMGF1Padding", SEAL = "AES/GCM/NoPadding";

    private static SecretKey session;
    private static String wrappedSession;

    static final class Clip {
        final String text;
        final long time;
        final List<String> lines = new ArrayList<>(); // every copy of this text in the file

        Clip(String text, long time) { this.text = text; this.time = time; }
    }

    static File file(Context c) { return new File(c.getFilesDir(), "clips.txt"); }

    /**
     * Does nothing if the history is off: checked under the lock, or a text could slip in
     * after the last {@link #clear}.
     */
    static synchronized void add(Context c, String text) throws GeneralSecurityException, IOException {
        if (!Prefs.clips(c)) return;
        KeyStore store = keyStore();
        if (dead(store)) {
            clear(c); // whatever is there can no longer be opened
            createKey();
        }
        Certificate cert = store.getCertificate(ALIAS);
        if (cert == null) throw new KeyStoreException("no certificate"); // it may work at the next copy
        if (session == null) {
            KeyGenerator g = KeyGenerator.getInstance("AES");
            g.init(256);
            SecretKey k = g.generateKey();
            // Taken out of the key store: there, even the public key would ask for the unlock.
            PublicKey pub = KeyFactory.getInstance("RSA")
                    .generatePublic(new X509EncodedKeySpec(cert.getPublicKey().getEncoded()));
            Cipher rsa = Cipher.getInstance("RSA/ECB/OAEPPadding");
            rsa.init(Cipher.ENCRYPT_MODE, pub, OAEP);
            wrappedSession = encode(rsa.doFinal(k.getEncoded()));
            session = k;
        }
        Cipher aes = Cipher.getInstance(SEAL);
        aes.init(Cipher.ENCRYPT_MODE, session);
        byte[] data = aes.doFinal(text.getBytes(StandardCharsets.UTF_8));
        List<String> lines = lines(c);
        lines.add(System.currentTimeMillis() + "|" + wrappedSession + "|" + encode(aes.getIV()) + "|" + encode(data));
        save(c, lines.subList(Math.max(0, lines.size() - MAX_CLIPS), lines.size()));
    }

    /** Newest first, without repetitions. Call right after the user has confirmed the screen lock. */
    static synchronized List<Clip> read(Context c) throws GeneralSecurityException, IOException {
        List<String> lines = lines(c);
        if (lines.isEmpty()) return new ArrayList<>();
        PrivateKey key = null;
        try {
            key = (PrivateKey) keyStore().getKey(ALIAS, null);
        } catch (UnrecoverableKeyException e) {
            if (e.getCause() != null) throw e; // it may work later; without a cause the key is gone
        }
        if (key == null) throw new KeyPermanentlyInvalidatedException();
        Map<String, SecretKey> keys = new HashMap<>();
        Map<String, Clip> clips = new LinkedHashMap<>();
        for (int i = lines.size() - 1; i >= 0; i--) {
            String[] f = lines.get(i).split("\\|");
            SecretKey k = keys.get(f[1]);
            if (k == null) {
                Cipher rsa = Cipher.getInstance(UNWRAP);
                rsa.init(Cipher.DECRYPT_MODE, key, OAEP);
                k = new SecretKeySpec(rsa.doFinal(decode(f[1])), "AES");
                keys.put(f[1], k);
            }
            Cipher aes = Cipher.getInstance(SEAL);
            aes.init(Cipher.DECRYPT_MODE, k, new GCMParameterSpec(128, decode(f[2])));
            String text = new String(aes.doFinal(decode(f[3])), StandardCharsets.UTF_8);
            Clip clip = clips.get(text);
            if (clip == null) clips.put(text, clip = new Clip(text, Long.parseLong(f[0])));
            clip.lines.add(lines.get(i));
        }
        return new ArrayList<>(clips.values());
    }

    static synchronized void remove(Context c, Clip clip) throws IOException {
        List<String> lines = lines(c);
        lines.removeAll(clip.lines);
        save(c, lines);
    }

    /** Deletes the texts and the keys that could open them. */
    static synchronized void clear(Context c) throws GeneralSecurityException, IOException {
        File f = file(c);
        if (!SafeFile.delete(f)) throw new IOException("cannot delete " + f);
        session = null;
        KeyStore store = keyStore();
        try {
            store.deleteEntry(ALIAS);
        } catch (KeyStoreException e) { // up to Android 11 also when the system had already destroyed a part of it
            if (store.containsAlias(ALIAS)) throw e;
        }
    }

    /**
     * The screen lock was removed since the key was made: Android has voided it, and what it seals
     * now could never be opened.
     */
    private static boolean dead(KeyStore store) throws GeneralSecurityException {
        PrivateKey key;
        try {
            key = (PrivateKey) store.getKey(ALIAS, null);
        } catch (UnrecoverableKeyException e) {
            return e.getCause() == null; // as in read()
        }
        if (key == null) return true;
        try {
            Cipher.getInstance(UNWRAP).init(Cipher.DECRYPT_MODE, key, OAEP);
        } catch (KeyPermanentlyInvalidatedException e) {
            return true;
        } catch (UserNotAuthenticatedException e) { // alive, only waiting for the unlock
            return false;
        }
        return false;
    }

    private static void createKey() throws GeneralSecurityException {
        KeyPairGenerator g = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, KEYSTORE);
        g.initialize(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(2048)
                .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA1)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
                .setUserAuthenticationRequired(true)
                .setUserAuthenticationValidityDurationSeconds(UNLOCK_SECONDS)
                .build());
        try {
            g.generateKeyPair();
        } catch (ProviderException e) { // how the key store reports its own failures: unchecked
            throw new GeneralSecurityException(e);
        }
    }

    private static KeyStore keyStore() throws GeneralSecurityException, IOException {
        KeyStore s = KeyStore.getInstance(KEYSTORE);
        s.load(null);
        return s;
    }

    private static List<String> lines(Context c) throws IOException {
        List<String> lines = new ArrayList<>();
        if (file(c).exists())
            try (BufferedReader in = new BufferedReader(new InputStreamReader(new FileInputStream(file(c)),
                    StandardCharsets.UTF_8))) {
                for (String l; (l = in.readLine()) != null; ) lines.add(l);
            }
        return lines;
    }

    private static void save(Context c, List<String> lines) throws IOException {
        SafeFile.write(file(c), lines.isEmpty() ? "" : String.join("\n", lines) + "\n");
    }

    private static String encode(byte[] b) { return Base64.encodeToString(b, Base64.NO_WRAP); }
    private static byte[] decode(String s) { return Base64.decode(s, Base64.NO_WRAP); }
}
