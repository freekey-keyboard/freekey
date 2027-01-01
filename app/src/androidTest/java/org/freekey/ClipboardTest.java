package org.freekey;

import static org.junit.Assert.*;

import android.content.ClipData;
import android.content.ClipboardManager;

import org.junit.Test;

/** Pasting from the toolbar. */
public class ClipboardTest extends KeyboardHarness {
    @Test public void toolbarPastesTheClipboard() throws Exception {
        openText();
        ClipData clip = ClipData.newPlainText("test", "from the lawyer");
        instr.runOnMainSync(() -> activity.getSystemService(ClipboardManager.class).setPrimaryClip(clip));
        openTool(KeyboardView.TOOL_PASTE);
        expect("from the lawyer");
    }
}
