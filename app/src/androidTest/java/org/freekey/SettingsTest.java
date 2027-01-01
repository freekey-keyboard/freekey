package org.freekey;

import static org.junit.Assert.*;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import android.widget.TextView;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.function.Predicate;

/** Drives the menus and checks what they store. */
@RunWith(AndroidJUnit4.class)
public class SettingsTest {
    private final Instrumentation instr = InstrumentationRegistry.getInstrumentation();
    private final Context app = instr.getTargetContext();
    private SettingsActivity activity;

    @Before public void setUp() {
        Prefs.store(app).edit().clear().commit();
        activity = (SettingsActivity) instr.startActivitySync(
                new Intent(app, SettingsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        instr.waitForIdleSync();
    }

    @After public void tearDown() {
        instr.runOnMainSync(activity::finish);
        Prefs.store(app).edit().clear().commit();
    }

    @Test public void choosingAThemeAppliesItAtOnce() {
        click(page(SettingsActivity.LOOK));
        assertTrue("automatic is the default", checked(name(R.array.themes, 0)));
        click(name(R.array.themes, 4));
        assertEquals("violet", new Prefs(app).theme);
        assertTrue(checked(name(R.array.themes, 4)));
        assertFalse(checked(name(R.array.themes, 0)));
    }

    @Test public void switchesAreStoredAndAnnounced() {
        click(page(SettingsActivity.TYPING));
        assertTrue(checked(app.getString(R.string.autocorrect)));
        click(app.getString(R.string.autocorrect));
        assertFalse(new Prefs(app).autocorrect);
        assertFalse(checked(app.getString(R.string.autocorrect)));
        back();
        assertNotNull("the home shows the new value",
                text(app.getString(R.string.types_summary, app.getString(R.string.yes), app.getString(R.string.no))));
    }

    @Test public void theFieldToTryTheKeyboardStaysWhileTheThemeChanges() {
        click(page(SettingsActivity.LOOK));
        String label = app.getString(R.string.try_keyboard);
        View button = find(v -> label.contentEquals(String.valueOf(v.getContentDescription())));
        instr.runOnMainSync(button::performClick);
        instr.waitForIdleSync();
        View field = find(v -> v instanceof EditText);
        assertNotNull(field);
        click(name(R.array.themes, 4));
        assertSame(field, find(v -> v instanceof EditText));
    }

    @Test public void everyChoiceIsStored() {
        click(page(SettingsActivity.LOOK));
        click(name(R.array.accents, 5));
        back();
        click(page(SettingsActivity.TYPING));
        click(name(R.array.long_press, 2));
        back();
        click(page(SettingsActivity.HITBOX));
        click(name(R.array.hitbox, 4));
        back();
        click(page(SettingsActivity.DATA));
        click(name(R.array.languages, 2));
        Prefs p = new Prefs(app);
        assertEquals(0xFFE8685F, p.accent);
        assertEquals(500, p.longPress);
        assertEquals(1.3f, p.hitbox, 0.001f);
        assertEquals("it,en", p.langs);
    }

    @Test public void screenReadersCanChangeTheHeight() {
        click(page(SettingsActivity.LOOK));
        View row = row(page(SettingsActivity.SIZE));
        instr.runOnMainSync(() -> row.performAccessibilityAction(android.R.id.button1, null));
        assertEquals(1.1f, new Prefs(app).height, 0.001f);
        assertNotNull(text(app.getString(R.string.size_summary, 110, 100)));
    }

    @Test public void sizePageShowsTheKeyboardReadyToResize() {
        click(page(SettingsActivity.LOOK));
        click(page(SettingsActivity.SIZE));
        assertTrue(((KeyboardView) find(v -> v instanceof KeyboardView)).resizing);
        back();
        assertNotNull("back to the appearance page", text(app.getString(R.string.accent)));
    }

    @Test public void invalidAccentIsRefused() {
        click(page(SettingsActivity.LOOK));
        click(name(R.array.accents, 7));
        type("#12");
        click("OK");
        assertNotNull(text(app.getString(R.string.hex_wrong)));
        assertEquals(Prefs.DEFAULT_ACCENT, new Prefs(app).accent);
        type("#00ff88");
        click("OK");
        assertEquals(0xFF00FF88, new Prefs(app).accent);
        assertTrue(checked(name(R.array.accents, 7)));
    }

    @Test public void clearingDataNeedsConfirmation() throws IOException {
        SafeFile.write(UserData.file(app), "FREEKEY1\nu\tzorbex\t3\n");
        for (String which : new String[]{Prefs.RECENT_EMOJI, Prefs.EMOJI_TONES})
            Prefs.saveEmoji(app, which, Collections.singletonList("👋🏽"));
        click(page(SettingsActivity.DATA));
        click(app.getString(R.string.clear_learned));
        click(app.getString(R.string.cancel));
        assertTrue(UserData.file(app).exists());
        click(app.getString(R.string.clear_learned));
        click(app.getString(R.string.delete));
        assertFalse(UserData.file(app).exists());
        assertTrue(Prefs.emoji(app, Prefs.RECENT_EMOJI).isEmpty());
        assertTrue(Prefs.emoji(app, Prefs.EMOJI_TONES).isEmpty());
    }

    @Test public void backupHasItsOwnPage() {
        click(page(SettingsActivity.BACKUP));
        assertNotNull(text(app.getString(R.string.backup_save)));
        assertNotNull(text(app.getString(R.string.backup_restore)));
    }

    @Test public void anUnknownPageOpensTheHome() {
        SettingsActivity other = (SettingsActivity) instr.startActivitySync(new Intent(app, SettingsActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                .putExtra(SettingsActivity.PAGE, 99));
        instr.waitForIdleSync();
        ArrayList<View> found = new ArrayList<>();
        instr.runOnMainSync(() -> {
            other.getWindow().getDecorView()
                    .findViewsWithText(found, page(SettingsActivity.TYPING), View.FIND_VIEWS_WITH_TEXT);
            other.finish();
        });
        assertFalse(found.isEmpty());
    }

    // ------------------------------------------------------------ harness

    private String name(int array, int i) { return app.getResources().getStringArray(array)[i]; }

    private String page(int page) { return name(R.array.pages, page); }

    private void click(String label) {
        instr.runOnMainSync(row(label)::performClick);
        instr.waitForIdleSync();
    }

    private void back() {
        instr.runOnMainSync(activity::onBackPressed);
        instr.waitForIdleSync();
    }

    private void type(String s) {
        EditText field = (EditText) find(v -> v instanceof EditText);
        instr.runOnMainSync(() -> field.setText(s));
    }

    /** What a screen reader is told about the row or tile with this label. */
    private boolean checked(String label) {
        AccessibilityNodeInfo info = row(label).createAccessibilityNodeInfo();
        assertTrue(info.isCheckable());
        return info.isChecked();
    }

    /** The clickable row, tile or button with this label. */
    private View row(String label) {
        View v = text(label);
        assertNotNull("not on screen: " + label, v);
        while (!v.hasOnClickListeners()) v = (View) v.getParent();
        return v;
    }

    private View text(String s) {
        return find(v -> v instanceof TextView && s.contentEquals(((TextView) v).getText()));
    }

    private View find(Predicate<View> p) {
        View[] found = {null};
        instr.runOnMainSync(() -> found[0] = Screen.find(p));
        return found[0];
    }
}
