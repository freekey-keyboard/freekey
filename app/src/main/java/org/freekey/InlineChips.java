package org.freekey;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.drawable.Icon;
import android.os.Bundle;
import android.util.Size;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup.LayoutParams;
import android.view.inputmethod.InlineSuggestion;
import android.view.inputmethod.InlineSuggestionsRequest;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.inline.InlinePresentationSpec;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** The chips of password managers and other autofill services, over the words of the strip. From Android 11. */
final class InlineChips {
    private static final String UI_VERSIONS = "androidx.autofill.inline.ui.version:key",
            UI_V1 = "androidx.autofill.inline.ui.version:v1";

    private final Context context;
    private KeyboardView keyboard; // null until its view is made
    private HorizontalScrollView scroll;
    private LinearLayout row;
    private boolean room = true; // the words of the strip are in sight
    private int asked; // a newer answer wins over chips still being drawn

    InlineChips(Context c) { context = c; }

    /** The view to lay over the keyboard, hidden while there are no chips. */
    View over(KeyboardView view) {
        keyboard = view;
        row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        scroll = new HorizontalScrollView(context);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.addView(row, new FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT));
        scroll.setVisibility(View.GONE);
        return scroll;
    }

    /** Asks password managers and other autofill services for chips in the strip. */
    @SuppressLint("NewApi") // only Android 11 and later get here
    InlineSuggestionsRequest request() {
        Prefs prefs = new Prefs(context); // the request may come before the keyboard reads them again
        // The style is the bundle the services read with androidx.autofill, version 1: a chip in the keys' colours.
        Bundle v1 = new Bundle(), style = new Bundle(), chip = new Bundle(), title = new Bundle(),
                subtitle = new Bundle();
        float dp = context.getResources().getDisplayMetrics().density;
        int pad = Math.round(12 * dp);
        chip.putBoolean("view_style", true);
        chip.putParcelable("background", Icon.createWithResource(context, R.drawable.chip).setTint(prefs.key));
        chip.putIntArray("padding", new int[] {pad, 0, pad, 0});
        title.putBoolean("text_view_style", true);
        title.putInt("text_color", prefs.text);
        subtitle.putBoolean("text_view_style", true);
        subtitle.putInt("text_color", Look.alpha(prefs.text, 0xA0));
        v1.putBoolean("style_v1", true);
        v1.putBundle("chip_style", chip);
        v1.putBundle("title_style", title);
        v1.putBundle("subtitle_style", subtitle);
        style.putStringArrayList(UI_VERSIONS, new ArrayList<>(Collections.singletonList(UI_V1)));
        style.putBundle(UI_V1, v1);
        Size min = new Size(Math.round(48 * dp), Math.round(32 * dp)),
                max = new Size(Math.round(320 * dp), Math.round(40 * dp));
        return new InlineSuggestionsRequest.Builder(Collections.singletonList(new InlinePresentationSpec.Builder(min,
                max).setStyle(style).build()))
                .setMaxSuggestionCount(InlineSuggestionsRequest.SUGGESTION_COUNT_UNLIMITED).build();
    }

    /** Draws the chips of an answer, and shows them together when the last one is ready. */
    @SuppressLint("NewApi") // only Android 11 and later get here
    void show(List<InlineSuggestion> all) {
        if (all.isEmpty()) { clear(); return; }
        int answer = ++asked;
        View[] chips = new View[all.size()];
        int[] waiting = {all.size()};
        Size wrap = new Size(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        for (int i = 0; i < chips.length; i++) {
            int at = i;
            all.get(i).inflate(context, wrap, context.getMainExecutor(), chip -> { // null when it cannot be drawn
                chips[at] = chip;
                if (--waiting[0] == 0 && answer == asked) place(Arrays.asList(chips));
            });
        }
    }

    void clear() {
        asked++;
        place(Collections.emptyList());
    }

    /** Puts the chips over the words of the strip, or takes them away. */
    private void place(List<View> chips) {
        if (scroll == null) return;
        row.removeAllViews();
        int gap = Math.round(4 * context.getResources().getDisplayMetrics().density);
        for (View c : chips) {
            if (c == null) continue;
            // The size the service drew the chip at: a scrolling row would measure a wrapped chip as nothing.
            LayoutParams drawn = c.getLayoutParams();
            LinearLayout.LayoutParams p = drawn == null
                    ? new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
                    : new LinearLayout.LayoutParams(drawn);
            p.setMargins(gap, 0, gap, 0);
            row.addView(c, p);
        }
        scroll.setBackgroundColor(new Prefs(context).background);
        arrange(room);
    }

    /** Lays the chips where the words of the strip are now, or hides them while the words are not in sight. */
    void arrange(boolean room) {
        this.room = room;
        if (scroll == null) return;
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(Math.round(keyboard.wordsWidth()),
                keyboard.stripHeight());
        p.leftMargin = Math.round(keyboard.wordsLeft());
        scroll.setLayoutParams(p);
        scroll.setVisibility(room && row.getChildCount() > 0 ? View.VISIBLE : View.GONE);
    }
}
