package org.freekey;

import android.app.Activity;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.autofill.AutofillManager;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.widget.EditText;

/** Debug builds only: a text field for the instrumented tests. */
public final class TestActivity extends Activity {
    static final String INPUT_TYPE = "inputType", IME_OPTIONS = "imeOptions", QUIRKY = "quirky";
    EditText field;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        boolean quirky = getIntent().getBooleanExtra(QUIRKY, false);
        // Like some chat apps: the start tells nothing of the cursor, and the text is restyled after the delete key,
        // which loses the mark of the word being typed.
        boolean[] key = {false};
        field = !quirky ? new EditText(this) : new EditText(this) {
            @Override public InputConnection onCreateInputConnection(EditorInfo info) {
                InputConnection ic = super.onCreateInputConnection(info);
                info.initialSelStart = info.initialSelEnd = -1;
                return ic;
            }

            @Override public boolean onKeyDown(int code, KeyEvent e) {
                key[0] = code == KeyEvent.KEYCODE_DEL;
                return super.onKeyDown(code, e);
            }
        };
        if (quirky) field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) {
                if (key[0]) BaseInputConnection.removeComposingSpans(s);
                key[0] = false;
            }
        });
        field.setGravity(Gravity.CENTER);
        field.setInputType(getIntent().getIntExtra(INPUT_TYPE, 0));
        field.setImeOptions(getIntent().getIntExtra(IME_OPTIONS, 0));
        setContentView(field);
        field.requestFocus();
    }

    /** A password manager would offer to save what a test typed, in a window over the keyboard of the next test. */
    @Override public void finish() {
        if (Build.VERSION.SDK_INT >= 26) getSystemService(AutofillManager.class).cancel();
        super.finish();
    }
}
