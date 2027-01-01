package org.freekey;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** What is learned from the typing: its file, the copy in memory, and the backup that carries it with the settings. */
final class UserData {
    private static final String TAG = "FreeKey"; // never log typed text

    // Read once for the process: the keyboard and the settings change the same copy, whichever starts first.
    private static LanguageModel shared;
    private static String sharedFor;

    /**
     * Guards the user's file only: whoever clears it, on the main thread, must not wait for the dictionaries to load.
     */
    private static final Object FILE = new Object();

    /** For all that is slow, in the order asked: of two saves the later one must win. */
    static final ExecutorService DISK = Executors.newSingleThreadExecutor();

    // since the model was loaded, a part of the file could not be read: a save would lose it
    private static boolean unreadable;

    private UserData() { }

    /** What is learned, with the dictionaries of {@code p}. Slow the first time: not on the main thread. */
    static synchronized LanguageModel learned(Context c, Prefs p) {
        String key = p.clearStamp + p.langs;
        if (shared != null && key.equals(sharedFor)) return shared;
        LanguageModel m = new LanguageModel();
        for (String l : p.langs.split(",")) {
            boolean en = l.equals("en");
            try (InputStream in = c.getResources().openRawResource(en ? R.raw.en : R.raw.it);
                 InputStream net = c.getResources().openRawResource(en ? R.raw.en_net : R.raw.it_net)) {
                m.addBase(new BaseModel(in), new NeuralModel(net));
            } catch (IOException e) {
                Log.e(TAG, "cannot read dictionary " + l, e);
            }
        }
        try (InputStream in = c.getResources().openRawResource(R.raw.swipe)) {
            m.swiper(new SwipeModel(in));
        } catch (IOException e) {
            Log.e(TAG, "cannot read the swipe network", e);
        }
        try {
            synchronized (FILE) {
                unreadable = false;
                m.loadUser(new StringReader(read(c)));
            }
        } catch (IOException e) {
            Log.e(TAG, "cannot read the learned words", e);
        }
        m.predictNext(Text.context(""), 3); // the first time is slow
        shared = m;
        sharedFor = key;
        return m;
    }

    /** Saves the words as the settings changed them, without the keyboard. */
    static void save(Context c, LanguageModel m) {
        long stamp = Prefs.clearStamp(c); // before the words: a restore in between makes them stale
        String data = m.snapshot();
        DISK.execute(() -> {
            synchronized (FILE) {
                TouchModel touch = new TouchModel(); // its part of the file stays as the keyboard left it
                touch.load(read(c));
                write(c, stamp, data + touch.snapshot(), m);
            }
        });
    }

    /** Writes what was learned, but never after "clear typing data" (same lock). */
    static void write(Context c, long stamp, String data, LanguageModel m) {
        synchronized (FILE) {
            if (unreadable || Prefs.clearStamp(c) != stamp) return; // or cleared in the meantime
            try {
                SafeFile.write(file(c), data);
            } catch (IOException e) {
                Log.e(TAG, "cannot save the learned words", e);
                m.unsaved(); // saved at the next chance
            }
        }
    }

    /** Waits for a restore to end: its stamp comes before its words, and the old ones must not be taken for them. */
    static String read(Context c) {
        StringBuilder user = new StringBuilder();
        synchronized (FILE) {
            File f = file(c);
            if (f.exists())
                try (InputStreamReader in = new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8)) {
                    char[] buffer = new char[8192];
                    for (int n; (n = in.read(buffer)) > 0; ) user.append(buffer, 0, n);
                } catch (IOException e) {
                    unreadable = true;
                    user.setLength(0);
                    Log.e(TAG, "cannot read the learned words", e);
                }
        }
        return user.toString();
    }

    static File file(Context c) { return new File(c.getFilesDir(), "user_model.txt"); }

    /** Forgets what was learned, and the emoji used. False if any of it is still there. */
    static boolean clear(Context c) {
        synchronized (FILE) { // a save in progress would bring it back
            // Stamp first: a running keyboard stops saving and drops its in-memory copy when it sees it.
            boolean stamped = Prefs.store(c).edit().putLong(Prefs.CLEAR_STAMP, System.currentTimeMillis())
                    .remove(Prefs.RECENT_EMOJI).remove(Prefs.EMOJI_TONES).commit();
            return SafeFile.delete(file(c)) && stamped;
        }
    }

    /** What a backup carries: the settings that are not this phone's, and the learned words. */
    static String backup(Context c) throws IOException {
        Map<String, Object> settings = new TreeMap<>(Prefs.store(c).getAll());
        settings.keySet().removeAll(Prefs.HERE);
        synchronized (FILE) {
            String words = read(c);
            if (unreadable) throw new IOException("learned words not read");
            return Backup.pack(settings, words);
        }
    }

    /** Puts a backup in place of the settings and the learned words; a running keyboard reloads them. */
    static void restore(Context c, String plain) throws IOException {
        SharedPreferences store = Prefs.store(c);
        Map<String, ?> old = store.getAll();
        synchronized (FILE) {
            // Stamp first, as when clearing: a running keyboard drops its copy instead of writing it over these words.
            if (!put(store, Backup.settings(plain), System.currentTimeMillis()))
                throw new IOException("settings not written");
            try {
                new Prefs(c); // with a value this version cannot read the keyboard would never start
                String words = Backup.words(plain);
                if (!words.isEmpty()) SafeFile.write(file(c), words);
                else if (!SafeFile.delete(file(c))) throw new IOException("learned words not deleted");
                unreadable = false;
            } catch (IOException | RuntimeException e) {
                put(store, old, System.currentTimeMillis());
                throw new IOException("backup not restored", e);
            }
        }
    }

    /** All the settings that are not this phone's become these, at once. */
    private static boolean put(SharedPreferences store, Map<String, ?> settings, long stamp) {
        SharedPreferences.Editor e = store.edit();
        for (String k : store.getAll().keySet()) if (!Prefs.HERE.contains(k)) e.remove(k);
        for (Map.Entry<String, ?> s : settings.entrySet()) {
            Object v = s.getValue();
            if (Prefs.HERE.contains(s.getKey())) continue;
            if (v instanceof String) e.putString(s.getKey(), (String) v);
            else if (v instanceof Boolean) e.putBoolean(s.getKey(), (Boolean) v);
            else if (v instanceof Float) e.putFloat(s.getKey(), (Float) v);
            else if (v instanceof Long) e.putLong(s.getKey(), (Long) v);
        }
        return e.putLong(Prefs.CLEAR_STAMP, stamp).commit();
    }
}
