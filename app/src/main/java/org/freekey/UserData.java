package org.freekey;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** What is learned from the typing: its file, and the model made from it. */
final class UserData {
    private static final String TAG = "FreeKey"; // never log typed text

    /**
     * Guards the user's file only: whoever clears it, on the main thread, must not wait for the dictionaries to load.
     */
    private static final Object FILE = new Object();

    /** For all that is slow, in the order asked: of two saves the later one must win. */
    static final ExecutorService DISK = Executors.newSingleThreadExecutor();

    // since the model was loaded, a part of the file could not be read: a save would lose it
    private static boolean unreadable;

    private UserData() { }

    /** What is learned, with the dictionaries of {@code p}. Slow: not on the main thread. */
    static LanguageModel learned(Context c, Prefs p) {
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
        return m;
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
}
