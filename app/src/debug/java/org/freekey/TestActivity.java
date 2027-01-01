package org.freekey;

import android.app.Activity;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.autofill.AutofillManager;
import android.widget.EditText;

/** Debug builds only: a text field for the instrumented tests. */
public final class TestActivity extends Activity {
    static final String INPUT_TYPE = "inputType", IME_OPTIONS = "imeOptions";
    EditText field;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        field = new EditText(this);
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
