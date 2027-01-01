package org.freekey;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;

import android.app.Activity;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** A page of the menus: title bar, scrolling column and system bars. */
abstract class MenuActivity extends Activity {
    Prefs prefs;
    Kit kit;
    ScrollView scroll;
    LinearLayout box;

    abstract String title();

    /** What the arrow in the title bar does; null for no arrow. */
    abstract Runnable back();

    /** Fills {@link #box}. */
    abstract void content();

    @SuppressWarnings("deprecation") // the old window flags are the only ones that work from Android 7
    final void build() {
        int y = scroll == null ? 0 : scroll.getScrollY();
        prefs = new Prefs(this);
        kit = new Kit(this, new Look(prefs));
        Look look = kit.look;

        LinearLayout root = kit.flow(null, true, 0, 0, 0, 0);
        root.setBackgroundColor(look.veil);
        LinearLayout bar = kit.flow(root, false, 8, 16, 8, 8);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setMinimumHeight(kit.dp(64));
        Runnable back = back();
        if (back != null) {
            View arrow = kit.icon(bar, R.drawable.ic_back, 48, 24, look.text);
            arrow.setContentDescription(getString(R.string.back));
            kit.tap(arrow, 24, back);
        }
        TextView title = kit.text(bar, title(), 28, look.text, true);
        title.setPadding(kit.dp(8), 0, 0, 0);
        setTitle(title());

        scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        root.addView(scroll, new LinearLayout.LayoutParams(MATCH_PARENT, 0, 1));
        box = kit.flow(scroll, true, 12, 16, 24, 16);
        content();

        root.setOnApplyWindowInsetsListener((v, in) -> {
            v.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(),
                    in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
            return in.consumeSystemWindowInsets();
        });
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        Look.systemBars(getWindow(), look.light);
        // its icons are always white
        if (Build.VERSION.SDK_INT < 26 && look.light) getWindow().setNavigationBarColor(0xFF000000);
        setContentView(root);
        ScrollView s = scroll;
        s.post(() -> s.scrollTo(0, y));
    }
}
