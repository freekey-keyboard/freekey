package org.freekey;

import android.app.Dialog;
import android.content.Context;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.text.InputType;
import android.util.Log;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.GeneralSecurityException;

/**
 * Asks for the password of a backup, then saves or restores it. Deriving the key takes a second or two: off the main
 * thread.
 */
final class BackupDialog {
    private static final String TAG = "FreeKey";
    private static final int MIN_PASSWORD = 8;

    private final SettingsActivity page;
    private final Context app;
    private final Kit kit;
    private final Uri uri;
    private final byte[] backup; // null when saving
    private final Dialog dialog;
    private final EditText password, again; // again: null when restoring
    private final TextView hint;
    private boolean busy;            // main thread only
    private volatile boolean closed;

    /** To save into the file the picker has just made (backup null), or to restore what was read from it. */
    BackupDialog(SettingsActivity page, Uri uri, byte[] backup) {
        this.page = page;
        this.uri = uri;
        this.backup = backup;
        app = page.getApplicationContext();
        kit = page.kit;
        boolean saving = backup == null;
        dialog = page.dialog(saving ? R.string.backup_save : R.string.backup_restore);
        LinearLayout sheet = dialog.findViewById(android.R.id.custom);
        if (!saving)
            kit.text(sheet, page.getString(R.string.backup_restore_ask), 16, kit.look.sub, false)
                    .setPadding(0, 0, 0, kit.dp(16));
        int hidden = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD;
        password = page.field(sheet, hidden, R.string.backup_password);
        again = saving ? page.field(sheet, hidden, R.string.backup_password_again) : null;
        if (saving) ((LinearLayout.LayoutParams) again.getLayoutParams()).topMargin = kit.dp(8);
        hint = kit.text(sheet, saving ? page.getString(R.string.backup_password_help) : "", 14, kit.look.sub, false);
        hint.setPadding(0, kit.dp(12), 0, 0);
        page.buttons(dialog, sheet, saving ? R.string.save : R.string.restore, kit.look.accent, this::confirmed);
        dialog.setOnDismissListener(d -> {
            closed = true;
            if (saving && !busy) new Thread(this::deleteIfEmpty).start();
        });
    }

    void show() { MenuActivity.showTyping(dialog, password); }

    private void confirmed() {
        if (busy) return; // one at a time on the same file
        String p = password.getText().toString();
        if (backup == null && p.length() < MIN_PASSWORD) wrong(R.string.backup_password_short);
        else if (backup == null && !p.equals(again.getText().toString())) wrong(R.string.backup_password_differ);
        else {
            busy = true;
            new Thread(() -> {
                int message = backup == null ? save(p) : restore(p);
                page.runOnUiThread(() -> finished(message));
            }).start();
        }
    }

    private void wrong(int message) {
        hint.setText(message);
        hint.setTextColor(kit.look.bad);
    }

    private void finished(int message) {
        busy = false;
        if (message == 0 || page.isFinishing() || page.isDestroyed()) return;
        if (message == R.string.backup_wrong) { // another try
            wrong(message);
            return;
        }
        dialog.setOnDismissListener(null); // the file is settled
        dialog.dismiss();
        Toast.makeText(page, message, Toast.LENGTH_SHORT).show();
        if (backup != null) page.reload();
    }

    /**
     * Returns the message that tells how it went, or 0 if the dialog was closed before anything was
     * replaced. So does {@link #save}.
     */
    private int restore(String password) {
        try {
            String plain = Backup.open(backup, password);
            if (closed) return 0;
            UserData.restore(app, plain);
            return R.string.backup_restored;
        } catch (GeneralSecurityException e) {
            return R.string.backup_wrong;
        } catch (IOException | RuntimeException e) {
            Log.e(TAG, "cannot restore the backup", e);
            return R.string.failed;
        }
    }

    private int save(String password) {
        boolean opened = false;
        try {
            byte[] sealed = Backup.seal(UserData.backup(app), password, Backup.ITERATIONS);
            if (closed) {
                deleteIfEmpty();
                return 0;
            }
            try (OutputStream out = app.getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null) throw new IOException("no stream for the backup");
                opened = true;
                out.write(sealed);
            }
            return R.string.backup_saved;
        } catch (GeneralSecurityException | IOException | RuntimeException e) {
            Log.e(TAG, "cannot save the backup", e);
            if (opened) delete(); // half a backup is of no use
            else deleteIfEmpty();
            return R.string.failed;
        }
    }

    /**
     * The picker makes an empty file, or gives the older backup the user chose to replace: that one stays
     * until the new one is ready.
     */
    private void deleteIfEmpty() {
        try (InputStream in = app.getContentResolver().openInputStream(uri)) {
            if (in.read() >= 0) return;
        } catch (IOException | RuntimeException e) {
            return; // unreadable: it may hold something
        }
        delete();
    }

    private void delete() {
        try {
            DocumentsContract.deleteDocument(app.getContentResolver(), uri);
        } catch (IOException | RuntimeException ignored) { /* some places cannot delete */ }
    }
}
