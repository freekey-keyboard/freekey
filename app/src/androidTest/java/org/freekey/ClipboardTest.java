package org.freekey;

import static org.junit.Assert.*;
import static org.junit.Assume.*;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.os.PersistableBundle;
import android.os.SystemClock;
import android.security.keystore.KeyPermanentlyInvalidatedException;

import org.junit.Test;

/** Pasting, and the encrypted history of the clipboard. */
public class ClipboardTest extends KeyboardHarness {
    @Test public void toolbarPastesTheClipboard() throws Exception {
        openText();
        copy("from the lawyer", false);
        openTool(KeyboardView.TOOL_PASTE);
        expect("from the lawyer");
        assertFalse("history is off by default", ClipStore.file(app).exists());
    }

    @Test public void whatTheHistoryGivesIsPastedWhereItWasAskedFor() throws Exception {
        openText();
        type("see ");
        openTool(KeyboardView.TOOL_CLIPS);
        until("the history is in front", () -> !activity.hasWindowFocus());
        SystemClock.sleep(1000);
        instr.runOnMainSync(() -> FreeKeyService.pendingPaste = "from the lawyer");
        shell("input keyevent 4");
        expect("See from the lawyer");
    }

    @Test public void clipboardHistoryIsEncryptedAndSkipsSecrets() throws Exception {
        assumeLockCanBeSet();
        setLock();
        try {
            Prefs.setClips(app, true);
            openText();
            copy("secret code", false);
            until("saved", () -> ClipStore.file(app).length() > 0);
            SystemClock.sleep(1000);
            long size = ClipStore.file(app).length();
            String raw = read(ClipStore.file(app));
            assertEquals("saved once", 1, raw.split("\n").length);
            assertFalse(raw.contains("secret"));
            assertFalse(raw.contains(android.util.Base64.encodeToString("secret".getBytes(),
                    android.util.Base64.NO_WRAP)));
            copy("password123", true);
            SystemClock.sleep(500);
            assertEquals("a sensitive clip is not stored", size, ClipStore.file(app).length());
        } finally {
            clearLock();
            ClipStore.clear(app);
        }
    }

    /** Removing the screen lock destroys the key: the old texts are lost, and new ones can be kept again. */
    @Test public void theHistorySurvivesARemovedScreenLock() throws Exception {
        assumeLockCanBeSet();
        Prefs.setClips(app, true);
        setLock();
        try {
            ClipStore.add(app, "old");
            clearLock();
            setLock();
            assertThrows(KeyPermanentlyInvalidatedException.class, () -> ClipStore.read(app));
            ClipStore.add(app, "new");
            assertEquals(1, read(ClipStore.file(app)).split("\n").length);
        } finally {
            clearLock();
            ClipStore.clear(app);
        }
    }

    // ------------------------------------------------------------ helpers

    private void copy(String text, boolean sensitive) {
        ClipData clip = ClipData.newPlainText("test", text);
        PersistableBundle extras = new PersistableBundle();
        extras.putBoolean("android.content.extra.IS_SENSITIVE", sensitive);
        clip.getDescription().setExtras(extras);
        instr.runOnMainSync(() -> activity.getSystemService(ClipboardManager.class).setPrimaryClip(clip));
    }
}
