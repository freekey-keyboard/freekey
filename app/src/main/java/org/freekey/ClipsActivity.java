package org.freekey;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Bundle;
import android.provider.Settings;
import android.security.keystore.KeyPermanentlyInvalidatedException;
import android.text.format.DateUtils;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.Toast;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.List;

/** The clipboard history, behind the phone's screen lock. Nothing stays readable once the page is left. */
public final class ClipsActivity extends MenuActivity {
    /** Set by the keyboard: a tapped text is typed in the field the user came from, instead of copied. */
    static final String PASTE = "paste";

    private List<ClipStore.Clip> clips; // null while locked
    private boolean started;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE); // no screenshots, no preview in the recent apps
        if (state == null && Prefs.clips(this)) unlock();
    }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        build(); // the screen lock may have been set up in the meantime
    }

    @Override protected void onStop() {
        super.onStop();
        started = false;
        if (asking != null) asking.dismiss();
        if (clips != null) finish(); // asks again next time
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        build();
    }

    @Override String title() { return getString(R.string.clipboard); }
    @Override Runnable back() { return this::finish; }

    @Override void content(LinearLayout root) {
        if (!keyguard().isDeviceSecure()) {
            message(R.string.lock_needed, getString(R.string.lock_needed_help), R.string.open_settings,
                    () -> startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS)));
        } else if (!Prefs.clips(this)) {
            message(R.string.history, getString(R.string.history_help, ClipStore.MAX_CLIPS), R.string.turn_on, () -> {
                Prefs.setClips(this, true);
                unlock();
            });
        } else if (clips == null) {
            message(R.string.history_locked, getString(R.string.locked_help), R.string.unlock, this::unlock);
        } else {
            list();
        }
    }

    private void list() {
        boolean paste = getIntent().getBooleanExtra(PASTE, false);
        kit.label(box, clips.isEmpty() ? R.string.no_clips : paste ? R.string.tap_to_paste : R.string.tap_to_copy);
        if (clips.isEmpty()) kit.note(kit.card(box), R.string.no_clips_help);
        for (ClipStore.Clip clip : clips) {
            String s = clip.text.trim().replaceAll("\\s+", " ");
            LinearLayout r = kit.row(kit.card(box), 0, s.length() > 160 ? s.substring(0, 160) + "…" : s,
                    DateUtils.getRelativeTimeSpanString(clip.time).toString(), kit.look.text,
                    () -> pick(clip.text, paste));
            View delete = kit.icon(r, R.drawable.ic_trash, 48, 20, kit.look.sub);
            delete.setContentDescription(getString(R.string.delete));
            kit.tap(delete, 24, () -> {
                try {
                    ClipStore.remove(this, clip);
                    clips.remove(clip);
                    build();
                } catch (IOException e) {
                    failed(e);
                }
            });
        }
        kit.label(box, R.string.manage);
        LinearLayout c = kit.card(box);
        if (!clips.isEmpty())
            kit.row(c, R.drawable.ic_trash, getString(R.string.clear_history), null, kit.look.bad,
                    () -> confirmClear(false));
        kit.row(c, R.drawable.ic_close, getString(R.string.turn_off_history), getString(R.string.turn_off_help),
                kit.look.bad,
                () -> confirmClear(true));
    }

    private void pick(String text, boolean paste) {
        if (paste) {
            FreeKeyService.pendingPaste = text;
            finish();
        } else {
            getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("FreeKey", text));
            Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show();
        }
    }

    private void confirmClear(boolean disable) {
        int title = disable ? R.string.turn_off_history : R.string.clear_history;
        confirm(title, getString(R.string.clear_history_ask), disable ? R.string.turn_off : R.string.clear, () -> {
            try {
                if (disable) Prefs.setClips(this, false); // first, so that nothing is added in between
                ClipStore.clear(this);
                clips = disable ? null : new ArrayList<>();
            } catch (GeneralSecurityException | IOException e) {
                failed(e);
            }
            build();
        });
    }

    // ---------------------------------------------------------------- lock

    private KeyguardManager keyguard() { return getSystemService(KeyguardManager.class); }

    private void unlock() {
        if (!unlock(getString(R.string.clipboard), getString(R.string.unlock_reason))) build(); // no screen lock
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != UNLOCK || result != Activity.RESULT_OK) return;
        new Thread(() -> { // the key store takes a while
            try {
                List<ClipStore.Clip> l = ClipStore.read(this);
                runOnUiThread(() -> {
                    if (!started) return;
                    clips = l;
                    build();
                });
            } catch (KeyPermanentlyInvalidatedException e) {
                runOnUiThread(this::lockChanged);
            } catch (GeneralSecurityException | IOException | RuntimeException e) { // unchecked for a damaged file
                runOnUiThread(() -> unreadable(e));
            }
        }).start();
    }

    /**
     * Trying again may help; if it never does, clearing is the only way out, and this locked page
     * has no other button for it.
     */
    private void unreadable(Exception e) {
        failed(e);
        if (started) confirmClear(false);
    }

    /** Android destroys the key when the screen lock is removed: the old texts cannot be read by anyone any more. */
    private void lockChanged() {
        try {
            ClipStore.clear(this);
            Toast.makeText(this, R.string.lock_removed, Toast.LENGTH_LONG).show();
        } catch (GeneralSecurityException | IOException e) {
            failed(e);
        }
    }

    private void failed(Exception e) {
        Log.e("FreeKey", "clipboard history", e);
        Toast.makeText(this, R.string.failed, Toast.LENGTH_SHORT).show();
    }
}
