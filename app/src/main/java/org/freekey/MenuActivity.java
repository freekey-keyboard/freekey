package org.freekey;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** A page of the menus: title bar, scrolling column, system bars and dialogs. */
abstract class MenuActivity extends Activity {
    Prefs prefs;
    Kit kit;
    ScrollView scroll;
    LinearLayout box;

    abstract String title();

    /** What the arrow in the title bar does; null for no arrow. */
    abstract Runnable back();

    /** Fills {@link #box}, or adds to the page itself. */
    abstract void content(LinearLayout root);

    // ---------------------------------------------------------------- frame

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
        content(root);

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

    // ---------------------------------------------------------------- dialogs

    /** Asks before something that cannot be undone. */
    final void confirm(int title, String question, int ok, Runnable action) {
        Dialog d = dialog(title);
        LinearLayout sheet = d.findViewById(android.R.id.custom);
        kit.text(sheet, question, 16, kit.look.sub, false);
        buttons(d, sheet, ok, Look.DANGER, () -> {
            d.dismiss();
            action.run();
        });
        d.show();
    }

    /** An empty sheet with a title; its content goes in the view with id android.R.id.custom. */
    final Dialog dialog(int title) {
        Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout sheet = kit.flow(null, true, 24, 24, 16, 24);
        sheet.setId(android.R.id.custom);
        sheet.setBackground(kit.shape(kit.look.sheet, 28));
        kit.text(sheet, getString(title), 20, kit.look.text, true).setPadding(0, 0, 0, kit.dp(12));
        d.setContentView(sheet);
        d.setTitle(title);
        Window w = d.getWindow();
        w.setBackgroundDrawable(new ColorDrawable(0));
        w.setDimAmount(0.6f);
        DisplayMetrics m = getResources().getDisplayMetrics();
        // fits a turned screen too
        w.setLayout(Math.min(Math.min(m.widthPixels, m.heightPixels) - kit.dp(56), kit.dp(480)), WRAP_CONTENT);
        return d;
    }

    final void buttons(Dialog d, LinearLayout sheet, int ok, int fill, Runnable action) {
        LinearLayout r = kit.flow(sheet, false, 20, 0, 0, 0);
        kit.pill(r, R.string.cancel, kit.look.faint, kit.look.text, 48, d::dismiss)
                .setLayoutParams(new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1);
        lp.setMarginStart(kit.dp(8));
        kit.pill(r, ok, fill, Look.on(fill), 48, action).setLayoutParams(lp);
    }

    /** A one-line text field, in the look of the dialogs. */
    final EditText field(LinearLayout sheet, int inputType) {
        EditText f = new EditText(this);
        f.setTextColor(kit.look.text);
        f.setTextSize(18);
        f.setSingleLine();
        f.setInputType(inputType);
        f.setMinHeight(kit.dp(56));
        f.setPadding(kit.dp(16), 0, kit.dp(16), 0);
        f.setBackground(kit.shape(kit.look.faint, 18));
        sheet.addView(f, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        return f;
    }

    /** Shows a dialog with the keyboard open on one of its fields. */
    static void showTyping(Dialog d, EditText field) {
        field.requestFocus();
        d.getWindow().setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        d.show();
    }
}
