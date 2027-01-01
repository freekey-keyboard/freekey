package org.freekey;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * The emoji panel: the search bar, the emoji by group and the groups' tabs. It covers the keyboard down to its last
 * row, which stays: back to the letters and delete. While searching, it is the search bar, with its own blinking caret,
 * and what is found, above the keyboard: its letters type the query.
 */
@SuppressLint("ViewConstructor")
final class EmojiView extends FrameLayout {
    private static final int[] GROUP_ICONS = {R.drawable.ic_emoji, R.drawable.ic_people, R.drawable.ic_nature,
            R.drawable.ic_food, R.drawable.ic_travel, R.drawable.ic_activities, R.drawable.ic_objects,
            R.drawable.ic_symbols, R.drawable.ic_flags};
    private static final int BLINK = 500; // ms

    private final KeyboardView keyboard;
    private final Consumer<String> onEmoji;
    private final Consumer<String> onSearch; // "" starts or clears the search, null ends it
    private final float dp = getResources().getDisplayMetrics().density;
    private final String[] names = getResources().getStringArray(R.array.emoji_groups);
    private final List<List<String>> rows = new ArrayList<>();
    private final List<Integer> starts = new ArrayList<>(); // the first row of the recent ones and of each group
    private List<List<List<String>>> groups = new ArrayList<>(); // see Emojis.parse; empty while loading
    private Prefs prefs;
    private boolean remember; // the recent emoji and the skin tones
    private float textSize;
    private int cell, columns, current, tabSize;
    private LinearLayout tabs;
    private int keysTop = Integer.MAX_VALUE; // below it, beside the tabs, are the keyboard's own keys
    private ListView list;
    private final List<List<String>> found = new ArrayList<>(); // rows of what is searched for
    private TextView query, hint; // null when not searching
    private View caret;
    private final Runnable blink = () -> {
        caret.setVisibility(caret.getVisibility() == VISIBLE ? INVISIBLE : VISIBLE);
        postDelayed(this.blink, BLINK);
    };
    private View picker; // the open choice of skin tones

    EmojiView(Context c, KeyboardView keyboard, Consumer<String> onEmoji, Consumer<String> onSearch) {
        super(c);
        this.keyboard = keyboard;
        this.onEmoji = onEmoji;
        this.onSearch = onSearch;
        setClickable(true); // or touches between the emoji would reach the keys below
    }

    void setGroups(List<List<List<String>>> g) {
        groups = g;
        if (isShown() && keyboard.page == Key.PAGE_EMOJI) open(prefs, remember);
    }

    void open(Prefs p, boolean remember) {
        Key room = keyboard.tabs();
        LinearLayout panel = start(p, remember, Math.round(room.y + room.h), 0);
        keysTop = keyboard.panelHeight();
        int left = getPaddingLeft(), right = getPaddingRight();
        setBackground(new InsetDrawable(new ColorDrawable(prefs.background), 0, 0, 0, Math.round(room.h)));
        setPadding(left, 0, right, 0); // an inset background pads the view by its inset
        LinearLayout bar = bar(false);
        bar.setOnClickListener(v -> onSearch.accept(""));
        bar.addView(icon(R.drawable.ic_search, null), square());
        bar.addView(hint(), new LinearLayout.LayoutParams(0, -1, 1));
        panel.addView(bar, barParams());
        tabs = new LinearLayout(getContext());
        int count = 1 + Math.min(groups.size(), GROUP_ICONS.length);
        tabSize = (int) Math.min(36 * dp, room.w / count - 2 * dp);
        tab(R.drawable.ic_recent, getContext().getString(R.string.emoji_recent), v -> fill());
        for (int i = 0; i < count - 1; i++) {
            int section = i + 1;
            tab(GROUP_ICONS[i], names[i], v -> jump(section));
        }
        list = list(rows, columns);
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView l, int state) { }
            @Override public void onScroll(AbsListView l, int first, int visible, int total) { mark(first); }
        });
        panel.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout.LayoutParams at = new LinearLayout.LayoutParams(Math.round(room.w), Math.round(room.h));
        at.leftMargin = Math.round(room.x - keyboard.boxLeft());
        panel.addView(tabs, at);
        fill();
    }

    /** Searching: the query in the bar and the emoji found, above the keyboard. */
    void search(String typed, List<String> emoji) {
        // The same again, after a pick: another order would put another emoji under the finger.
        if (query != null && typed.contentEquals(query.getText())) return;
        if (query == null) {
            // Up to three rows of emoji, one and no title in landscape: the keys must stay on the screen.
            int room = (int) (getResources().getDisplayMetrics().heightPixels - 24 * dp) // the status bar's
                    - (keyboard.fullHeight() - keyboard.stripHeight()) - barHeight();
            int title = room < labelHeight() + cell ? 0 : labelHeight();
            int height = barHeight() + title + Math.max(1, Math.min(3, (room - title) / cell)) * cell;
            LinearLayout panel = start(prefs, remember, height, height - keyboard.stripHeight());
            LinearLayout bar = bar(true);
            ImageView back = icon(R.drawable.ic_back, getContext().getString(R.string.back)),
                    clear = icon(R.drawable.ic_close, getContext().getString(R.string.clear));
            back.setOnClickListener(v -> onSearch.accept(null));
            clear.setOnClickListener(v -> onSearch.accept(""));
            query = text("", 17 * dp);
            caret = new View(getContext());
            caret.setBackgroundColor(prefs.accent);
            LinearLayout.LayoutParams at = new LinearLayout.LayoutParams((int) (2 * dp), (int) (22 * dp));
            at.gravity = Gravity.CENTER_VERTICAL;
            bar.addView(back, square());
            bar.addView(query, new LinearLayout.LayoutParams(-2, -1));
            bar.addView(caret, at);
            bar.addView(hint = hint(), new LinearLayout.LayoutParams(0, -1, 1));
            bar.addView(clear, square());
            panel.addView(bar, barParams());
            panel.addView(label(getContext().getString(R.string.emoji_results)),
                    new LinearLayout.LayoutParams(-1, title));
            panel.addView(list = list(found, columns), new LinearLayout.LayoutParams(-1, 0, 1));
        }
        query.setText(typed);
        hint.setVisibility(typed.isEmpty() ? VISIBLE : INVISIBLE); // still taking the room up to the clear button
        removeCallbacks(blink); // steady while typing, as in any field
        caret.setVisibility(VISIBLE);
        postDelayed(blink, BLINK);
        found.clear();
        found.addAll(split(emoji, columns));
        changed();
        list.setSelection(0);
    }

    /** Hidden, with the keyboard back in its place. */
    void hide() {
        setVisibility(GONE);
        stopSearch();
        place(keyboard, 0);
    }

    /**
     * A new panel this high, with the keyboard {@code below} lower. Built anew every time: theme, size and
     * recent emoji may have changed.
     */
    private LinearLayout start(Prefs p, boolean remember, int height, int below) {
        prefs = p;
        this.remember = remember;
        float width = keyboard.boxWidth();
        // more only where there is room: in landscape, on a tablet
        columns = Math.max(9, Math.round(width / (56 * dp)));
        cell = (int) (width / columns);
        textSize = cell / 1.55f;
        picker = null;
        stopSearch();
        current = -1;
        removeAllViews();
        keysTop = Integer.MAX_VALUE;
        setBackgroundColor(prefs.background);
        setLayoutParams(new LayoutParams(-1, height));
        place(keyboard, below);
        setVisibility(VISIBLE);
        int side = (int) keyboard.boxLeft();
        setPadding(side, 0, keyboard.getWidth() - side - (int) width, 0);
        LinearLayout panel = new LinearLayout(getContext());
        panel.setOrientation(LinearLayout.VERTICAL);
        addView(panel);
        return panel;
    }

    /** ABC and delete beside the tabs are the keyboard's keys: they work as they always do, held too. */
    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN && e.getY() >= keysTop
                && (e.getX() < tabs.getLeft() + getPaddingLeft()
                        || e.getX() >= tabs.getRight() + getPaddingLeft())) return false;
        return super.dispatchTouchEvent(e);
    }

    private static void place(View v, int top) {
        LayoutParams at = (LayoutParams) v.getLayoutParams();
        if (at.topMargin == top) return;
        at.topMargin = top;
        v.setLayoutParams(at);
    }

    private void stopSearch() {
        removeCallbacks(blink);
        query = hint = null;
        caret = null;
    }

    /** The search bar, lit while it takes the letters. */
    private LinearLayout bar(boolean typing) {
        LinearLayout bar = new LinearLayout(getContext());
        GradientDrawable d = round(Look.mix(prefs.key, prefs.text, 0.08f), barHeight());
        if (typing) d.setStroke(Math.round(1.5f * dp), prefs.accent);
        bar.setBackground(d);
        return bar;
    }

    private TextView hint() {
        TextView v = text(getContext().getString(R.string.search_emoji), 17 * dp);
        v.setTextColor(Look.alpha(prefs.text, 150));
        v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }

    private int barHeight() { return (int) (56 * dp); }

    private LinearLayout.LayoutParams barParams() {
        LinearLayout.LayoutParams at = new LinearLayout.LayoutParams(-1, barHeight() - (int) (12 * dp));
        at.setMargins((int) (4 * dp), (int) (6 * dp), (int) (4 * dp), (int) (6 * dp));
        return at;
    }

    private LinearLayout.LayoutParams square() { return new LinearLayout.LayoutParams((int) (44 * dp), -1); }

    private int labelHeight() { return (int) (30 * dp); }

    private TextView label(String s) {
        TextView v = text(s, 13 * dp);
        v.setTextColor(Look.alpha(prefs.text, 160));
        v.setTypeface(v.getTypeface(), Typeface.BOLD);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setPadding((int) (10 * dp), 0, 0, 0);
        return v;
    }

    private void fill() {
        rows.clear();
        starts.clear();
        section(Prefs.emoji(getContext(), Prefs.RECENT_EMOJI));
        List<String> chosen = Prefs.emoji(getContext(), Prefs.EMOJI_TONES);
        for (List<List<String>> group : groups) {
            List<String> shown = new ArrayList<>();
            for (List<String> emoji : group) shown.add(Emojis.shown(emoji, chosen));
            section(shown);
        }
        changed();
        jump(0);
    }

    private void section(List<String> emoji) {
        starts.add(rows.size());
        rows.addAll(split(emoji, columns));
    }

    private static List<List<String>> split(List<String> emoji, int columns) {
        List<List<String>> out = new ArrayList<>();
        for (int i = 0; i < emoji.size(); i += columns)
            out.add(new ArrayList<>(emoji.subList(i, Math.min(i + columns, emoji.size()))));
        return out;
    }

    private void changed() { ((BaseAdapter) list.getAdapter()).notifyDataSetChanged(); }

    private void jump(int section) {
        list.smoothScrollBy(0, 0); // stops a fling
        list.setSelection(starts.get(section));
    }

    /** Lights up the tab of the row at the top. */
    private void mark(int row) {
        int section = 0;
        for (int i = 0; i < starts.size(); i++) if (starts.get(i) <= row) section = i;
        if (section == current) return;
        current = section;
        for (int i = 0; i < tabs.getChildCount(); i++) {
            ImageView v = (ImageView) ((ViewGroup) tabs.getChildAt(i)).getChildAt(0);
            v.setImageTintList(ColorStateList.valueOf(i == section ? prefs.onAccent : Look.alpha(prefs.text, 150)));
            v.setBackground(i == section ? round(prefs.accent, tabSize / 2f) : null);
        }
    }

    // ---------------------------------------------------------------- choosing

    private void pick(String s) {
        keyboard.feedback(0);
        if (picker != null) { // it covers everything else: this is a skin tone
            closePicker();
            if (remember) {
                List<String> emoji = Emojis.variants(groups, s);
                Prefs.saveEmoji(getContext(), Prefs.EMOJI_TONES,
                        Emojis.choose(Prefs.emoji(getContext(), Prefs.EMOJI_TONES), emoji, s));
                if (query == null) { // after a search the panel is filled again
                    for (List<String> row : rows.subList(starts.get(1), rows.size()))
                        row.replaceAll(e -> emoji.contains(e) ? s : e);
                    changed();
                }
            }
        }
        onEmoji.accept(s);
        // Shown from the next opening: moving them now would put another emoji under the finger.
        if (remember)
            Prefs.saveEmoji(getContext(), Prefs.RECENT_EMOJI,
                    Emojis.use(Prefs.emoji(getContext(), Prefs.RECENT_EMOJI), s));
    }

    private boolean openPicker(TextView pressed) {
        List<String> emoji = Emojis.variants(groups, pressed.getText().toString());
        if (emoji == null || picker != null) return false;
        pressed.getParent().requestDisallowInterceptTouchEvent(true); // the finger still down must not scroll the list
        int across = Math.min(columns, emoji.size());
        List<List<String>> choices = split(emoji, across);
        ListView box = list(choices, across);
        box.setBackground(round(Look.mix(prefs.key, prefs.text, 0.15f), 6 * dp));
        Rect at = new Rect(0, 0, cell, cell);
        offsetDescendantRectToMyCoords(pressed, at);
        LayoutParams place = new LayoutParams(across * cell, Math.min(choices.size() * cell, getHeight()));
        place.leftMargin = Math.max(0,
                Math.min(at.centerX() - getPaddingLeft() - place.width / 2, columns * cell - place.width));
        place.topMargin = Math.max(0, at.top - place.height);
        FrameLayout cover = new FrameLayout(getContext());
        cover.setBackgroundColor(Look.alpha(prefs.background, 150));
        cover.setSoundEffectsEnabled(false);
        cover.setOnClickListener(v -> closePicker());
        cover.addView(box, place);
        addView(cover);
        picker = cover;
        return true;
    }

    private void closePicker() {
        removeView(picker);
        picker = null;
    }

    // ---------------------------------------------------------------- views

    /** A group's tab: its icon in a circle, lit when the group is in view. */
    private void tab(int icon, String name, OnClickListener action) {
        FrameLayout v = new FrameLayout(getContext());
        v.setContentDescription(name);
        v.setOnClickListener(action);
        v.setSoundEffectsEnabled(false);
        v.addView(icon(icon, null), new LayoutParams(tabSize, tabSize, Gravity.CENTER));
        tabs.addView(v, new LinearLayout.LayoutParams(0, -1, 1));
    }

    private ImageView icon(int drawable, String description) {
        ImageView v = new ImageView(getContext());
        v.setImageResource(drawable);
        v.setImageTintList(ColorStateList.valueOf(Look.alpha(prefs.text, 170)));
        v.setScaleType(ImageView.ScaleType.CENTER);
        v.setContentDescription(description);
        v.setSoundEffectsEnabled(false);
        v.setHapticFeedbackEnabled(prefs.vibrate);
        return v;
    }

    private View emojiCell() {
        TextView v = text("", textSize);
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(Look.alpha(prefs.text, 60)), null,
                round(Look.WHITE, 6 * dp)));
        v.setOnClickListener(x -> pick(v.getText().toString()));
        v.setOnLongClickListener(x -> openPicker(v));
        return v;
    }

    private TextView text(String s, float size) {
        TextView v = new TextView(getContext());
        v.setText(s);
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX, size);
        v.setTextColor(prefs.text);
        v.setGravity(Gravity.CENTER);
        v.setIncludeFontPadding(false);
        v.setSoundEffectsEnabled(false); // the keyboard has its own settings for both
        v.setHapticFeedbackEnabled(prefs.vibrate);
        return v;
    }

    private static GradientDrawable round(int color, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        return d;
    }

    private ListView list(List<List<String>> rows, int columns) {
        ListView l = new ListView(getContext());
        l.setDivider(null);
        l.setSelector(new ColorDrawable(0));
        l.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return rows.size(); }
            @Override public Object getItem(int i) { return rows.get(i); }
            @Override public long getItemId(int i) { return i; }

            @Override public View getView(int i, View old, ViewGroup parent) {
                LinearLayout item = (LinearLayout) old;
                if (item == null) {
                    item = new LinearLayout(getContext());
                    item.setOrientation(LinearLayout.VERTICAL);
                    item.addView(label(""), new LinearLayout.LayoutParams(-1, labelHeight()));
                    LinearLayout row = new LinearLayout(getContext());
                    for (int k = 0; k < columns; k++)
                        row.addView(emojiCell(), new LinearLayout.LayoutParams(cell, cell));
                    item.addView(row);
                }
                TextView name = (TextView) item.getChildAt(0);
                int section = rows == EmojiView.this.rows ? starts.lastIndexOf(i) : -1; // the recent ones may be none
                name.setVisibility(section < 0 ? GONE : VISIBLE);
                if (section >= 0)
                    name.setText(section == 0 ? getContext().getString(R.string.emoji_recent) : names[section - 1]);
                LinearLayout row = (LinearLayout) item.getChildAt(1);
                List<String> emoji = rows.get(i);
                for (int k = 0; k < columns; k++) {
                    TextView v = (TextView) row.getChildAt(k);
                    v.setVisibility(k < emoji.size() ? VISIBLE : INVISIBLE);
                    if (k < emoji.size()) v.setText(emoji.get(k));
                }
                return item;
            }
        });
        return l;
    }
}
