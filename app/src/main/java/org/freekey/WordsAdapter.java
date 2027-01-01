package org.freekey;

import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The personal dictionary. A tap forgets a word or gives it back; the box at the end of a row chooses several,
 * for the bar below the list.
 */
final class WordsAdapter extends ArrayAdapter<String> {
    final LinearLayout bar; // shown while words are chosen
    private final MenuActivity page;
    private final Kit kit;
    private final LanguageModel lm;
    private final Map<String, Integer> own;
    private final Set<String> picked = new LinkedHashSet<>();

    WordsAdapter(MenuActivity page, LanguageModel lm, Map<String, Integer> own, List<String> words) {
        super(page, 0, words);
        this.page = page;
        kit = page.kit;
        this.lm = lm;
        this.own = own;
        bar = kit.flow(null, false, 8, 16, 8, 16);
        bar.setVisibility(View.GONE);
    }

    @Override public View getView(int i, View old, ViewGroup parent) {
        String w = getItem(i);
        Integer uses = own.get(w);
        LinearLayout row = kit.row(null, 0, w, uses == null ? page.getString(R.string.removed_word)
                : page.getResources().getQuantityString(R.plurals.uses, uses, uses),
                uses == null ? kit.look.sub : kit.look.text,
                () -> { if (picked.isEmpty()) ask(Collections.singletonList(w), uses != null); else pick(w); });
        boolean on = picked.contains(w);
        ImageView tick = kit.icon(row, R.drawable.ic_check, 48, 18, on ? page.prefs.onAccent : 0);
        GradientDrawable square = kit.shape(on ? page.prefs.accent : 0, 6);
        if (!on) square.setStroke(kit.dp(2), kit.look.sub);
        tick.setBackground(new InsetDrawable(square, kit.dp(13)));
        tick.setContentDescription(w);
        kit.tap(tick, 24, () -> pick(w));
        Kit.announce(tick, CheckBox.class, () -> picked.contains(w));
        return row;
    }

    private void pick(String w) {
        if (!picked.remove(w)) picked.add(w);
        shown();
    }

    private void shown() {
        notifyDataSetChanged();
        bar.removeAllViews();
        bar.setVisibility(picked.isEmpty() ? View.GONE : View.VISIBLE);
        List<String> mine = new ArrayList<>(), gone = new ArrayList<>();
        for (String w : picked) (own.containsKey(w) ? mine : gone).add(w);
        button(page.getString(R.string.cancel), kit.look.faint, kit.look.text, () -> { picked.clear(); shown(); });
        if (!gone.isEmpty())
            button(counted(R.string.restore, gone), page.prefs.accent, page.prefs.onAccent, () -> ask(gone, false));
        if (!mine.isEmpty())
            button(counted(R.string.delete, mine), Look.DANGER, Look.on(Look.DANGER), () -> ask(mine, true));
    }

    private String counted(int action, List<String> words) {
        return page.getString(R.string.with_count, page.getString(action), words.size());
    }

    private void button(String title, int fill, int ink, Runnable action) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1);
        if (bar.getChildCount() > 0) lp.setMarginStart(kit.dp(8));
        kit.pill(bar, title, fill, ink, 48, action).setLayoutParams(lp);
    }

    /** Forgotten or given back, the words leave the page. */
    private void ask(List<String> words, boolean mine) {
        int n = words.size();
        String one = words.get(0);
        String question = mine
                ? n == 1 ? page.getString(R.string.forget_word_ask, one)
                : page.getResources().getQuantityString(R.plurals.forget_words_ask, n, n)
                : n == 1 ? page.getString(R.string.restore_ask, one)
                        : page.getResources().getQuantityString(R.plurals.restore_words_ask, n, n);
        page.confirm(mine ? R.string.forget : R.string.suggest_again, question,
                mine ? R.string.delete : R.string.restore, () -> {
            for (String w : words) {
                if (mine) lm.remove(w);
                else lm.restore(w);
                remove(w);
            }
            FreeKeyService.save(page, lm);
            picked.removeAll(words);
            if (isEmpty() || !bar.isAttachedToWindow()) page.build(); // the page was drawn again behind the question
            else shown();
        });
    }
}
