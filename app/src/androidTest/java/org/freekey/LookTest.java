package org.freekey;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.res.Configuration;

import org.junit.Test;

/** The colours of the keyboard. */
public class LookTest extends KeyboardHarness {
    @Test public void automaticThemeFollowsTheSystem() {
        assertEquals("white by day", 0xFFFFFFFF, new Prefs(withNight(Configuration.UI_MODE_NIGHT_NO)).key);
        assertEquals("black by night", 0xFF000000, new Prefs(withNight(Configuration.UI_MODE_NIGHT_YES)).background);
        Prefs.store(app).edit().putString("theme", "violet").commit();
        assertEquals("a chosen theme wins", new Prefs(withNight(Configuration.UI_MODE_NIGHT_YES)).background,
                new Prefs(withNight(Configuration.UI_MODE_NIGHT_NO)).background);
    }

    @Test public void aStoredAccentThatIsNoColourGivesTheDefault() {
        Prefs.store(app).edit().putString("accent", "#12").commit();
        assertEquals(Prefs.DEFAULT_ACCENT, new Prefs(app).accent);
    }

    // ------------------------------------------------------------ helpers

    private Context withNight(int night) {
        Configuration c = new Configuration(app.getResources().getConfiguration());
        c.uiMode = c.uiMode & ~Configuration.UI_MODE_NIGHT_MASK | night;
        return app.createConfigurationContext(c);
    }
}
