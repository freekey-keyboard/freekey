package org.freekey;

import static org.junit.Assert.*;

import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.SystemClock;
import android.text.InputType;
import android.view.inputmethod.EditorInfo;

import org.junit.Test;

/** What the keyboard learns and stores, what it must not, and how the user sees it and forgets it. */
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

    // ------------------------------------------------------------ helpers

    /** Closes the field and waits until what was learned is on the disk. */
    private void closeAndSave() throws Exception {
        close();
        until("model saved", () -> UserData.file(app).exists());
    }

    private String saved() throws Exception {
        return read(UserData.file(app));
    }
}
