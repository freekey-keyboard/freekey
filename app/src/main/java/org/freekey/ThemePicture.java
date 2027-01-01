package org.freekey;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import android.widget.LinearLayout;

/** A tiny keyboard in the theme's real colours; the automatic theme is half white, half AMOLED. */
@SuppressLint("ViewConstructor") // only made in code
final class ThemePicture extends View {
    private final String theme;
    private final int accent;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();

    ThemePicture(Context context, Kit kit, String theme, int accent) {
        super(context);
        this.theme = theme;
        this.accent = accent;
        setLayoutParams(new LinearLayout.LayoutParams(kit.dp(48), kit.dp(40)));
    }

    @Override protected void onDraw(Canvas c) {
        float u = getWidth() / 48f;
        clip.rewind();
        clip.addRoundRect(0, 0, 48 * u, 40 * u, 10 * u, 10 * u, Path.Direction.CW);
        c.save();
        c.clipPath(clip);
        for (int k = 0; k < 4; k++) {
            String name = !theme.equals(Prefs.AUTO) ? theme : k < 2 ? Prefs.LIGHT : Prefs.AMOLED;
            int[] p = Prefs.palette(name);
            paint.setColor(p[0]);
            c.drawRect(k * 12 * u, 0, (k + 1) * 12 * u, 40 * u, paint);
            for (int r = 0; r < 2; r++) {
                paint.setColor(p[1]);
                float x = (k * 12 + 2) * u, y = (7 + r * 10) * u;
                c.drawRoundRect(x, y, x + 8 * u, y + 8 * u, 2 * u, 2 * u, paint);
                if (!name.equals(Prefs.LIGHT)) { // the real key colours are too close to the ground at this size
                    paint.setColor(0x1FFFFFFF);
                    c.drawRoundRect(x, y, x + 8 * u, y + 8 * u, 2 * u, 2 * u, paint);
                }
            }
        }
        paint.setColor(accent);
        c.drawRoundRect(10 * u, 28 * u, 38 * u, 34 * u, 3 * u, 3 * u, paint);
        c.restore();
        paint.setColor(0xFF8A8A8A);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(u);
        c.drawPath(clip, paint);
        paint.setStyle(Paint.Style.FILL);
    }
}
