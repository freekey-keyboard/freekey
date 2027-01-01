package org.freekey;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.Switch;
import android.widget.TextView;

import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

/** The building blocks of the menus: labels, cards, rows, switches, tiles. */
final class Kit {
    private final Context context;
    final Look look;
    private final float density;

    Kit(Context context, Look look) {
        this.context = context;
        this.look = look;
        density = context.getResources().getDisplayMetrics().density;
    }

    int dp(float v) { return Math.round(v * density); }

    private String string(int res) { return res == 0 ? null : context.getString(res); }

    // ---------------------------------------------------------------- basics

    /** A LinearLayout; padding in dp: top, right, bottom, left. */
    LinearLayout flow(ViewGroup parent, boolean vertical, float t, float r, float b, float l) {
        LinearLayout f = new LinearLayout(context);
        f.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        f.setPaddingRelative(dp(l), dp(t), dp(r), dp(b));
        if (parent != null) parent.addView(f, new ViewGroup.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        return f;
    }

    TextView text(ViewGroup parent, String s, float sp, int color, boolean medium) {
        TextView v = new TextView(context);
        style(v, s, sp, color, medium);
        parent.addView(v);
        return v;
    }

    private static void style(TextView v, String s, float sp, int color, boolean medium) {
        v.setText(s);
        v.setTextSize(sp);
        v.setTextColor(color);
        if (medium) v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    }

    ImageView icon(ViewGroup parent, int res, float box, float size, int color) {
        ImageView v = new ImageView(context);
        v.setImageResource(res);
        v.setImageTintList(ColorStateList.valueOf(color));
        int p = dp((box - size) / 2);
        v.setPadding(p, p, p, p);
        parent.addView(v, new LinearLayout.LayoutParams(dp(box), dp(box)));
        return v;
    }

    GradientDrawable shape(int fill, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radius));
        return d;
    }

    /** Makes a view tappable, with a ripple clipped to the given radius. */
    void tap(View v, float radius, Runnable action) {
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(look.line), v.getBackground(),
                shape(Look.WHITE, radius)));
        v.setOnClickListener(x -> action.run());
    }

    /** Tells screen readers that a row or tile is really a switch or a radio button. */
    static void announce(View v, Class<?> as, BooleanSupplier checked) {
        v.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(as.getName());
                info.setCheckable(true);
                info.setChecked(checked.getAsBoolean());
            }
        });
    }

    // ---------------------------------------------------------------- page parts

    void label(ViewGroup box, int title) {
        LinearLayout f = flow(box, true, 16, 8, 8, 8);
        TextView v = text(f, string(title).toUpperCase(Locale.ROOT), 13, look.text, true);
        v.setLetterSpacing(0.12f);
        if (Build.VERSION.SDK_INT >= 28) v.setAccessibilityHeading(true);
    }

    LinearLayout card(ViewGroup box) {
        LinearLayout c = flow(box, true, 6, 0, 6, 0);
        c.setBackground(shape(look.card, 24));
        c.setClipToOutline(true);
        ((ViewGroup.MarginLayoutParams) c.getLayoutParams()).bottomMargin = dp(12);
        return c;
    }

    /** A paragraph of help on its own in a card. */
    void note(ViewGroup card, int s) { text(flow(card, true, 10, 20, 10, 20), string(s), 14, look.sub, false); }

    /** icon: a drawable or 0. Returns the row so a control can be added at its end. */
    LinearLayout row(ViewGroup card, int icon, String title, String summary, int color, Runnable action) {
        LinearLayout r = flow(card, false, 12, 16, 12, 20);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(56));
        if (icon != 0)
            ((ViewGroup.MarginLayoutParams) icon(r, icon, 40, 26, color).getLayoutParams()).setMarginEnd(dp(16));
        texts(r, title, summary, color);
        if (action != null) tap(r, 0, action);
        return r;
    }

    private void texts(LinearLayout row, String title, String summary, int color) {
        LinearLayout t = flow(null, true, 0, 0, 0, 0);
        row.addView(t, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1));
        text(t, title, 17, color, false);
        if (summary != null) text(t, summary, 14, look.sub, false).setPadding(0, dp(2), 0, 0);
    }

    /** A row led by a sign in a tinted disc: a number, or a check when done. No summary: 0. */
    LinearLayout step(ViewGroup card, String number, int title, int summary, Runnable action) {
        LinearLayout r = row(card, 0, string(title), string(summary), look.text, action);
        int color = number == null ? look.good : look.accentText;
        FrameLayout disc = new FrameLayout(context);
        disc.setBackground(shape(Look.alpha(color, 0x2E), 20));
        if (number == null) icon(disc, R.drawable.ic_check, 40, 20, color);
        else {
            TextView n = text(disc, number, 17, color, true);
            n.setGravity(Gravity.CENTER);
            n.setLayoutParams(new FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT));
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(40), dp(40));
        lp.setMarginEnd(dp(16));
        r.addView(disc, 0, lp);
        return r;
    }

    LinearLayout link(ViewGroup card, int icon, String title, String summary, Runnable action) {
        LinearLayout r = row(card, icon, title, summary, look.text, action);
        chevron(r);
        return r;
    }

    void chevron(LinearLayout row) { icon(row, R.drawable.ic_next, 24, 20, look.sub); }

    /** No summary: 0. */
    void toggle(ViewGroup card, int title, int summary, boolean on, Consumer<Boolean> changed) {
        Toggle t = new Toggle(on);
        LinearLayout r = row(card, 0, string(title), string(summary), look.text, () -> {
            t.flip();
            changed.accept(t.on);
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(40), dp(24));
        lp.setMarginStart(dp(12));
        r.addView(t, lp);
        announce(r, Switch.class, () -> t.on);
    }

    void radios(ViewGroup card, String[] names, int selected, IntConsumer pick) {
        for (int i = 0; i < names.length; i++) {
            int n = i;
            LinearLayout r = row(card, 0, names[i], null, look.text, () -> pick.accept(n));
            if (i == selected) icon(r, R.drawable.ic_check, 24, 22, look.accentText);
            announce(r, RadioButton.class, () -> n == selected);
        }
    }

    /** Heading of a control inside a card. */
    void heading(ViewGroup card, int title) {
        text(flow(card, false, 14, 20, 6, 20), string(title), 17, look.text, false);
    }

    /** Choices side by side in equal columns, on as many lines as needed. */
    void tiles(ViewGroup card, String[] names, int columns, int selected, IntFunction<View> picture, IntConsumer pick) {
        LinearLayout line = null;
        for (int i = 0; i < names.length; i++) {
            int n = i;
            if (i % columns == 0) line = flow(card, false, 4, 8, i + columns < names.length ? 4 : 12, 8);
            View tile = tile(names[i], columns > 4 ? 11 : 12, i == selected, picture == null ? null : picture.apply(i),
                    () -> pick.accept(n));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, MATCH_PARENT, 1);
            if (i % columns > 0) lp.setMarginStart(dp(5));
            line.addView(tile, lp);
        }
    }

    /** The selected one gets an accent border. picture: null for none. */
    private View tile(String name, float sp, boolean on, View picture, Runnable action) {
        LinearLayout tile = flow(null, true, 10, 3, 8, 3);
        tile.setGravity(picture == null ? Gravity.CENTER : Gravity.CENTER_HORIZONTAL);
        tile.setMinimumHeight(dp(48));
        GradientDrawable d = shape(on ? Look.alpha(look.accent, 0x33) : look.faint, 18);
        if (on) d.setStroke(dp(2), look.accent);
        tile.setBackground(d);
        tap(tile, 18, action);
        announce(tile, RadioButton.class, () -> on);
        if (picture != null) {
            tile.addView(picture);
            ((ViewGroup.MarginLayoutParams) picture.getLayoutParams()).bottomMargin = dp(6);
        }
        TextView label = new FitText(context);
        style(label, name, sp, on ? look.text : look.sub, false);
        label.setGravity(Gravity.CENTER);
        tile.addView(label, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        return tile;
    }

    /** A filled, pill-shaped button. */
    TextView pill(ViewGroup parent, int title, int fill, int ink, float height, Runnable action) {
        return pill(parent, string(title), fill, ink, height, action);
    }

    TextView pill(ViewGroup parent, String title, int fill, int ink, float height, Runnable action) {
        TextView b = text(parent, title, height > 48 ? 16 : 15, ink, true);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(height));
        b.setPadding(dp(12), dp(8), dp(12), dp(8));
        b.setBackground(shape(fill, height / 2));
        tap(b, height / 2, action);
        return b;
    }

    // ---------------------------------------------------------------- small views

    private final class Toggle extends View {
        boolean on;
        private float at;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        Toggle(boolean on) { super(context); this.on = on; at = on ? 1 : 0; }

        void flip() {
            on = !on;
            ValueAnimator a = ValueAnimator.ofFloat(at, on ? 1 : 0).setDuration(150);
            a.addUpdateListener(v -> { at = (float) v.getAnimatedValue(); invalidate(); });
            a.start();
        }

        @Override protected void onDraw(Canvas c) {
            paint.setColor(on ? Look.alpha(look.accent, 0x88) : look.line);
            c.drawRoundRect(dp(3), dp(5), dp(37), dp(19), dp(7), dp(7), paint);
            paint.setColor(on ? look.accent : look.thumb);
            c.drawCircle(dp(10) + at * dp(20), dp(12), dp(10), paint);
        }
    }

    /** Shrinks its text until the longest word fits: tiles are narrow and a word must never break. */
    private static final class FitText extends TextView {
        FitText(Context c) { super(c); }

        @Override protected void onMeasure(int w, int h) {
            float room = MeasureSpec.getSize(w), longest = 0;
            for (String s : getText().toString().split("\\s"))
                longest = Math.max(longest, getPaint().measureText(s) + 1);
            if (room > 0 && longest > room) setTextSize(TypedValue.COMPLEX_UNIT_PX, getTextSize() * room / longest);
            super.onMeasure(w, h);
        }
    }
}
