package org.freekey;

import android.graphics.Color;
import android.os.Build;
import android.view.View;
import android.view.Window;
import android.view.WindowInsetsController;

/** Colours of the menus for the current theme, and the arithmetic of colours. */
final class Look {
    static final int INK = 0xFF1B1820, WHITE = 0xFFFFFFFF, DANGER = 0xFFF28B82;

    final boolean light;
    final int veil;                 // over the wallpaper; opaque for AMOLED
    final int card, sheet, text, sub, faint, line, thumb;
    final int accent;               // fills
    final int accentText, bad, good; // text and icons on a card, always at least 4.6:1

    Look(Prefs p) {
        light = p.theme.equals(Prefs.LIGHT);
        switch (p.theme) {
            case Prefs.LIGHT:  veil = 0xEBF1F2F5; card = 0xF2FFFFFF; sheet = 0xFFFFFFFF; thumb = 0xFF6B6E76; break;
            case Prefs.GRAY:   veil = 0xD91B1C1F; card = 0xF22C2E33; sheet = 0xFF2C2E33; thumb = 0xFFCDCFD4; break;
            case Prefs.VIOLET: veil = 0x99000000; card = 0xCC1E1A2E; sheet = 0xFF161322; thumb = 0xFFCFCBD8; break;
            default:           veil = 0xFF000000; card = 0xFF1A1A1A; sheet = 0xFF1F1F1F; thumb = 0xFFCFCFCF;
        }
        text = light ? INK : WHITE;
        sub = light ? 0xCC1B1820 : 0xB3FFFFFF;
        faint = light ? 0x14000000 : 0x14FFFFFF;
        line = light ? 0x33000000 : 0x33FFFFFF;
        // The least favourable wallpaper: black behind the white theme, white behind the dark ones.
        int ground = over(card, over(veil, light ? 0xFF000000 : WHITE));
        accentText = readable(p.accent, ground, 4.6);
        accent = readable(p.accent, ground, 2.5); // only rescues custom colours that would vanish on the card
        bad = readable(DANGER, ground, 4.6);
        good = readable(0xFF9FD3C7, ground, 4.6);
    }

    /** Dark or light system-bar icons, following the chosen theme rather than the phone's. Keeps the other flags. */
    @SuppressWarnings("deprecation") // the old flags are the only way before Android 11
    static void systemBars(Window w, boolean light) {
        View decor = w.getDecorView();
        int icons = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        int flags = decor.getSystemUiVisibility();
        decor.setSystemUiVisibility(light ? flags | icons : flags & ~icons);
        if (Build.VERSION.SDK_INT >= 29) w.setNavigationBarContrastEnforced(false);
        if (Build.VERSION.SDK_INT >= 30 && w.getInsetsController() != null) {
            int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            w.getInsetsController().setSystemBarsAppearance(light ? mask : 0, mask);
        }
    }

    static int alpha(int c, int a) { return c & 0xFFFFFF | a << 24; }

    /** The first colour moved towards the second by a fraction {@code t}; opaque. */
    static int mix(int a, int b, float t) {
        int r = 0xFF000000;
        for (int sh = 0; sh <= 16; sh += 8) {
            int ca = (a >> sh) & 0xFF, cb = (b >> sh) & 0xFF;
            r |= Math.round(ca + (cb - ca) * t) << sh;
        }
        return r;
    }

    /** Black or white, whichever reads better on a fill. */
    static int on(int fill) { return contrast(INK, fill) >= contrast(WHITE, fill) ? INK : WHITE; }

    private static double contrast(int a, int b) {
        double x = Color.luminance(a), y = Color.luminance(b);
        return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
    }

    private static int over(int c, int under) {
        int a = c >>> 24;
        return Color.rgb((Color.red(c) * a + Color.red(under) * (255 - a)) / 255,
                (Color.green(c) * a + Color.green(under) * (255 - a)) / 255,
                (Color.blue(c) * a + Color.blue(under) * (255 - a)) / 255);
    }

    /** The colour, lightened or darkened until it reaches the given contrast. */
    private static int readable(int c, int ground, double min) {
        int target = contrast(0xFF000000, ground) > contrast(WHITE, ground) ? 0 : 255;
        while (contrast(c, ground) < min)
            c = Color.rgb(step(Color.red(c), target), step(Color.green(c), target), step(Color.blue(c), target));
        return c;
    }

    private static int step(int v, int target) {
        return target == 0 ? v * 3 / 4 : Math.min(255, v + (255 - v) / 4 + 1);
    }
}
