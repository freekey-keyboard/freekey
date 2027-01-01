package org.freekey;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import android.app.Activity;
import android.app.Dialog;
import android.app.KeyguardManager;
import android.content.Intent;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** A page of the menus: title bar, scrolling column, system bars and dialogs. */
abstract class MenuActivity extends Activity {
    Prefs prefs;
    Kit kit;
    ScrollView scroll;
    FrameLayout stage; // holds the scrolling column, and what floats over it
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
        stage = new FrameLayout(this);
        stage.addView(scroll);
        root.addView(stage, new LinearLayout.LayoutParams(MATCH_PARENT, 0, 1));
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

    /** A card with a title, a few words and one button. */
    final void message(int title, String body, int action, Runnable run) {
        LinearLayout c = kit.flow(kit.card(box), true, 14, 20, 12, 20);
        kit.text(c, getString(title), 20, kit.look.text, true);
        kit.text(c, body, 14, kit.look.sub, false).setPadding(0, kit.dp(6), 0, kit.dp(16));
        kit.pill(c, action, kit.look.accent, Look.on(kit.look.accent), 52, run);
    }

    // ---------------------------------------------------------------- lock

    static final int UNLOCK = 1;

    /**
     * Asks for the phone's PIN, pattern or password: the answer comes to onActivityResult as {@link #UNLOCK}.
     * False if the phone has none.
     */
    @SuppressWarnings("deprecation") // its replacement, BiometricPrompt, needs a permission: FreeKey has none
    final boolean unlock(String title, String reason) {
        Intent i = getSystemService(KeyguardManager.class).createConfirmDeviceCredentialIntent(title, reason);
        if (i != null) startActivityForResult(i, UNLOCK);
        return i != null;
    }

    // ---------------------------------------------------------------- dialogs

    Dialog asking; // the last question of confirm()

    /** Asks before something that cannot be undone. */
    final void confirm(int title, String question, int ok, Runnable action) {
        Dialog d = asking = dialog(title);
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
        w.addFlags(getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE); // as secret as its page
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

    /** A one-line text field, in the look of the dialogs. No hint: 0. */
    final EditText field(LinearLayout sheet, int inputType, int hint) {
        EditText f = new EditText(this);
        f.setTextColor(kit.look.text);
        f.setHintTextColor(kit.look.sub);
        if (hint != 0) f.setHint(hint);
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
