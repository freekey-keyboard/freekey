package org.freekey;

import static org.junit.Assert.*;
import static org.junit.Assume.*;

import android.app.KeyguardManager;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.SystemClock;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.TextView;

import org.junit.Test;

import java.io.File;
import java.io.IOException;

/** What the keyboard learns and stores, what it must not, and how the user sees it, forgets it and backs it up. */
public class LearningTest extends KeyboardHarness {
    // ------------------------------------------------------------ privacy

    @Test public void appRequestsNoPermissions() throws Exception {
        PackageInfo p = app.getPackageManager().getPackageInfo(app.getPackageName(), PackageManager.GET_PERMISSIONS);
        // Android 17 adds some on its own (OTHER_SENSORS): marked implicit, they are not in the APK.
        for (int i = 0; p.requestedPermissions != null && i < p.requestedPermissions.length; i++)
            assertTrue(p.requestedPermissions[i], Build.VERSION.SDK_INT >= 31
                    && (p.requestedPermissionsFlags[i] & PackageInfo.REQUESTED_PERMISSION_IMPLICIT) != 0);
    }

    @Test public void passwordsAreNeitherSuggestedNorLearned() throws Exception {
        openText(); // with the dictionaries still loading nothing would be suggested anyway
        close();
        open(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, 0);
        type("secret ");
        expect("secret ");
        assertEquals("", String.join("", keyboard.strip));
        close();
        SystemClock.sleep(500);
        UserData.DISK.submit(() -> { }).get(); // a save on its way
        assertFalse(UserData.file(app).exists());
    }

    @Test public void shiftAfterADeletionInAPasswordIsForTheNextLetter() throws Exception {
        open(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, 0);
        type("hunterz");
        tap(Key.DELETE);
        tap(Key.SHIFT);
        type("x");
        expect("hunterX");
    }

    @Test public void incognitoFieldsAreNotLearned() throws Exception {
        open(TEXT, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        waitForModel();
        type("hello ");
        expect("Hello ");
        close();
        SystemClock.sleep(500);
        UserData.DISK.submit(() -> { }).get(); // a save on its way
        assertFalse(UserData.file(app).exists());
    }

    // ------------------------------------------------------------ learning

    @Test public void aCorrectionTakenBackByTheNextWordIsNoHabit() throws Exception {
        openText();
        type("were you ");
        expect("Were you ");
        closeAndSave();
        assertFalse(saved().contains("\nh\twere\t"));
    }

    @Test public void aSlipUndoneAndDeletedIsNotLearned() throws Exception {
        openText();
        type("my freind ");
        expect("My friend ");
        tap(Key.DELETE);
        expect("My freind ");
        for (int i = 0; i < 7; i++) tap(Key.DELETE);
        type("friend a freind ");
        expect("My friend a friend ");
    }

    @Test public void normalWordsAreLearnedOnDisk() throws Exception {
        openText();
        type("hello world ");
        expect("Hello world ");
        closeAndSave();
    }

    @Test public void drawnWordIsTheContextOfTheNext() throws Exception {
        openText();
        type("very ");
        swipe("good");
        type("people ");
        expect("Very good people ");
        closeAndSave();
        assertTrue(saved().contains("b\tgood\tpeople\t"));
    }

    @Test public void drawnWordsTeachWhereTheFingerPasses() throws Exception {
        openText();
        swipe("hello");
        type(".");
        closeAndSave();
        assertTrue(saved().contains("\nt\t{\t2.0\t")); // both ends
    }

    @Test public void aWordTakenBackAndLeftAsItWasIsLearnedOnce() throws Exception {
        openText();
        type("the zorbex ");
        tap(Key.DELETE);
        type(" ");
        expect("The zorbex ");
        closeAndSave();
        assertTrue(saved().contains("u\tzorbex\t1\n"));
    }

    @Test public void aSlipRepairedByHandIsNotLearned() throws Exception {
        openText();
        type("the zorbex ");
        tap(Key.DELETE);
        tap(Key.DELETE);
        type("n ");
        expect("The zorben ");
        closeAndSave();
        assertFalse(saved().contains("zorbex"));
        assertTrue(saved().contains("u\tzorben\t1\n"));
    }

    @Test public void aSuggestionInAnAddressLeavesNoSpaceBeforeTheDot() throws Exception {
        openText();
        close();
        open(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, 0);
        type("google");
        tapSuggestion(1);
        until("suggestion typed", () -> activity.field.getText().toString().endsWith(" "));
        type(".com");
        assertFalse(activity.field.getText().toString().contains(" "));
        close();
        openText(); // the same in a message
        type("www.googl");
        tapSuggestion(1);
        until("suggestion typed", () -> activity.field.getText().toString().endsWith(" "));
        type(".com");
        assertFalse(activity.field.getText().toString().contains(" "));
    }

    @Test public void ownCapitalsAreRemembered() throws Exception {
        openText();
        type("the ");
        for (int i = 0; i < 3; i++) {
            tap(Key.SHIFT);
            type("zorbex ");
        }
        type("zorbex ");
        expect("The Zorbex Zorbex Zorbex Zorbex ");
    }

    @Test public void automaticCapitalsAndCapsLockTeachNothing() throws Exception {
        openText();
        type("zorbex. zorbex. zorbex. the ");
        doubleTap(Key.SHIFT);
        type("zorbex zorbex ");
        tap(Key.SHIFT); // off
        type("zorbex ");
        expect("Zorbex. Zorbex. Zorbex. The ZORBEX ZORBEX zorbex ");
        closeAndSave();
        assertFalse(saved().contains("\nh\t"));
    }

    @Test public void anUndoneCapitalDoesNotComeBack() throws Exception {
        openText();
        type("see monday ");
        expect("See Monday ");
        tap(Key.DELETE);
        expect("See monday ");
        type("and monday ");
        expect("See monday and monday ");
    }

    // ------------------------------------------------------------ personal dictionary

    @Test public void thePersonalDictionaryShowsAndForgetsWords() throws Exception {
        assumeFalse("needs a device without a screen lock: the page asks for it",
                app.getSystemService(KeyguardManager.class).isDeviceSecure());
        openText();
        type("zorbex wuxjat plimfo ");
        expect("Zorbex wuxjat plimfo ");
        instr.runOnMainSync(() -> UserData.learned(app, new Prefs(app)).remove("hello"));
        close();
        SettingsActivity page = openWords();
        try {
            click("zorbex");
            click(app.getString(R.string.delete));
            until("gone from the page", () -> text("zorbex") == null);
            until("gone from the disk", () -> !saved().contains("zorbex") && saved().contains("x\thello"));
            instr.runOnMainSync(() -> {
                ViewGroup r = (ViewGroup) row("wuxjat");
                r.getChildAt(r.getChildCount() - 1).performClick(); // its box: then a tap on a row chooses it too
            });
            click("plimfo");
            click(app.getString(R.string.with_count, app.getString(R.string.delete), 2));
            click(app.getString(R.string.delete));
            until("both gone", () -> text("wuxjat") == null && text("plimfo") == null && !saved().contains("plimfo"));
            click("hello");
            click(app.getString(R.string.restore));
            until("the page is empty", () -> text(app.getString(R.string.no_words)) != null);
            until("back", () -> !saved().contains("hello"));
        } finally {
            instr.runOnMainSync(page::finish);
        }
    }

    @Test public void thePersonalDictionaryOpensOnlyWithTheScreenLock() throws Exception {
        assumeLockCanBeSet();
        openText();
        type("zorbex ");
        close();
        setLock();
        SettingsActivity[] page = new SettingsActivity[1];
        try {
            page[0] = openWords();
            SystemClock.sleep(2000);
            assertNull("hidden until unlocked", text("zorbex"));
            shell("input text " + PIN);
            shell("input keyevent 66");
            until("shown once unlocked", () -> text("zorbex") != null);
        } finally {
            clearLock();
            instr.runOnMainSync(() -> UserData.learned(app, new Prefs(app)).remove("zorbex"));
            if (page[0] != null) instr.runOnMainSync(page[0]::finish);
        }
    }

    // ------------------------------------------------------------ backup

    @Test public void aBackupCarriesSettingsAndWordsButNotThisPhonesOwn() throws Exception {
        openText();
        type("zorbex wuxjat ");
        closeAndSave("wuxjat");
        Prefs.store(app).edit().putString("theme", "violet").putString("height", "120").commit();
        String backup = Backup.open(Backup.seal(UserData.backup(app), "correct horse", 1000), "correct horse");
        long stamp = Prefs.clearStamp(app);
        Prefs.store(app).edit().putString("theme", "light").putString("height", "90").putBoolean("clips", true)
                .commit();
        openText();
        type("plimfo ");
        closeAndSave("plimfo");

        UserData.restore(app, backup);
        assertEquals("violet", new Prefs(app).chosenTheme);
        assertEquals("90", Prefs.store(app).getString("height", null));
        assertTrue(Prefs.clips(app));
        assertNotEquals(stamp, Prefs.clearStamp(app));
        openText(); // the running keyboard drops what it had learned since, instead of writing it over the backup
        type("hello world ");
        closeAndSave("hello");
        assertTrue(saved().contains("wuxjat"));
        assertFalse(saved().contains("plimfo"));
    }

    @Test public void aBackupWithASettingThatCannotBeReadChangesNothing() throws Exception {
        String words = "FREEKEY1\nu\tzorbex\t3\n";
        SafeFile.write(UserData.file(app), words);
        Prefs.store(app).edit().putString("theme", "violet").commit();
        String broken = "p\tb\ttheme\ttrue\np\tb\tswipe\tfalse\nFREEKEY1\nu\tplimfo\t3\n"; // a theme is a text
        assertThrows(IOException.class, () -> UserData.restore(app, broken));
        assertEquals("violet", new Prefs(app).chosenTheme);
        assertTrue(new Prefs(app).swipe);
        assertEquals(words, saved());
    }

    @Test public void aBackupWhoseWordsCannotBeWrittenChangesNothing() throws Exception {
        File words = UserData.file(app), inside = new File(words, "in the way");
        words.delete();
        assertTrue(words.mkdir() && inside.createNewFile());
        try {
            Prefs.store(app).edit().putString("theme", "violet").commit();
            String backup = "p\ts\ttheme\tlight\nFREEKEY1\nu\tplimfo\t3\n";
            assertThrows(IOException.class, () -> UserData.restore(app, backup));
            assertEquals("violet", new Prefs(app).chosenTheme);
        } finally {
            assertTrue(inside.delete() && words.delete());
        }
    }

    // ------------------------------------------------------------ helpers

    private void closeAndSave() throws Exception { closeAndSave(""); }

    /** Closes the field and waits until what was learned, with this in it, is on the disk. */
    private void closeAndSave(String learned) throws Exception {
        close();
        until("model saved", () -> UserData.file(app).exists() && saved().contains(learned));
    }

    private String saved() throws Exception {
        return read(UserData.file(app));
    }

    private SettingsActivity openWords() {
        return (SettingsActivity) instr.startActivitySync(new Intent(app, SettingsActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(SettingsActivity.PAGE, SettingsActivity.WORDS));
    }

    /** The button of a dialog comes after its title, which may say the same. */
    private void click(String label) throws Exception {
        until(label, () -> text(label) != null);
        instr.runOnMainSync(() -> row(label).performClick());
        instr.waitForIdleSync();
    }

    private View row(String label) {
        View v = text(label);
        while (!v.hasOnClickListeners()) v = (View) v.getParent();
        return v;
    }

    private static View text(String s) {
        return Screen.find(v -> v instanceof TextView && s.contentEquals(((TextView) v).getText()) && clickable(v));
    }

    private static boolean clickable(View v) {
        for (Object p = v; p instanceof View; p = ((View) p).getParent())
            if (((View) p).hasOnClickListeners()) return true;
        return ((TextView) v).getText().toString().contentEquals(v.getContext().getString(R.string.no_words));
    }
}
