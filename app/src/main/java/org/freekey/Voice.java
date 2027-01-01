package org.freekey;

import android.Manifest;
import android.app.ActivityOptions;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;

/**
 * FreeKey Dictation, the separate app that turns speech into text on the phone. It holds the microphone permission and
 * the speech model, so the keyboard keeps neither. The messages are the contract in FreeKey Dictation's CONTRACT.md.
 */
final class Voice {
    static final String PACKAGE = "org.freekey.dictation.it";
    private static final String CODE = "org.freekey.dictation."; // the same classes in every language's app
    static final String DOWNLOAD = "https://github.com/freekey-keyboard/freekey-dictation/releases";
    static final int MISSING = 0, FOREIGN = 1, READY = 2;
    static final int IDLE = 0, RECORDING = 1, WRITING = 2;

    // The contract: what the keyboard sends, what FreeKey Dictation answers
    private static final int START = 1, STOP = 2, CANCEL = 3, TEXT = 10, PART = 12, SEGMENT = 13;
    private static final long WRITING_LIMIT = 60_000; // milliseconds

    interface Listener {
        void onVoicePart(String text); // the phrase being said, so far
        void onVoiceText(String text); // a phrase for good; null: it failed
        void onVoiceState(); // started, stopped or failed: read state()
    }

    /** Installed, and signed by the same key as the keyboard: another key could be anyone's app listening. */
    static int installed(Context c) {
        PackageManager pm = c.getPackageManager();
        try { pm.getPackageInfo(PACKAGE, 0); } catch (PackageManager.NameNotFoundException e) { return MISSING; }
        return pm.checkSignatures(c.getPackageName(), PACKAGE) == PackageManager.SIGNATURE_MATCH ? READY : FOREIGN;
    }

    static boolean hearing(Context c) {
        return c.getPackageManager()
                .checkPermission(Manifest.permission.RECORD_AUDIO, PACKAGE) == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * What FreeKey Dictation must do itself: ask for the microphone or, with uninstall, ask the system to remove it.
     */
    static void ask(Context c, boolean uninstall) {
        Intent i = new Intent().setClassName(PACKAGE, CODE + "Ask").putExtra("uninstall", uninstall)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        // It answers only FreeKey, and from Android 14 knows who asks only if told.
        Bundle who = Build.VERSION.SDK_INT >= 34 ? ActivityOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
                : null;
        try { c.startActivity(i, who); } catch (ActivityNotFoundException ignored) { } // removed meanwhile
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Context context;
    private final Listener listener;
    private final Messenger replies;
    private Messenger service;
    private boolean bound, startWhenBound;
    private int voiceUid = -1;
    private int state = IDLE, request; // request: answers to an earlier one are dropped

    Voice(Context c, Listener l) {
        context = c;
        listener = l;
        replies = new Messenger(new Handler(Looper.getMainLooper(), m -> {
            // Only FreeKey Dictation may write into the field: whoever else got hold of this messenger is ignored.
            if (m.sendingUid != voiceUid || m.arg1 != request || state == IDLE) return true;
            String text = m.getData().getString("text", "");
            if (m.what == PART) listener.onVoicePart(text);
            else if (m.what == SEGMENT) listener.onVoiceText(text);
            else {
                state = IDLE;
                listener.onVoiceText(m.what == TEXT ? text : null);
                listener.onVoiceState();
            }
            return true;
        }));
    }

    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName n, IBinder b) {
            service = new Messenger(b);
            if (startWhenBound) send(START);
            startWhenBound = false;
        }

        @Override public void onServiceDisconnected(ComponentName n) {
            service = null;
            lost();
        }

        // FreeKey Dictation was updated or removed while bound: this binding will never connect again.
        @Override public void onBindingDied(ComponentName n) { unbind(); lost(); }

        @Override public void onNullBinding(ComponentName n) { unbind(); lost(); }
    };

    int state() { return state; }

    /** Starts listening. Only the first time, or after Android needed the memory, waits for the model. */
    void start() {
        state = RECORDING;
        request++;
        if (service != null) send(START);
        else {
            startWhenBound = true;
            if (!bound) { // else still connecting
                try { voiceUid = context.getPackageManager().getPackageUid(PACKAGE, 0); }
                // removed meanwhile: the bind fails too
                catch (PackageManager.NameNotFoundException e) { voiceUid = -1; }
                // The visible keyboard lends FreeKey Dictation its right to the microphone: without
                // it Android records silence.
                int flags = Context.BIND_AUTO_CREATE
                        | (Build.VERSION.SDK_INT >= 29 ? Context.BIND_INCLUDE_CAPABILITIES : 0);
                bound = context.bindService(new Intent().setClassName(PACKAGE, CODE + "Listen"), connection, flags);
                if (!bound) { // a failed bind must be undone as well
                    context.unbindService(connection);
                    state = IDLE;
                    startWhenBound = false;
                    listener.onVoiceText(null);
                }
            }
        }
        listener.onVoiceState();
    }

    /** Stops listening and asks for the last phrase. */
    void stop() {
        if (state != RECORDING) return;
        if (service == null) { cancel(); return; } // not yet connected: nothing has been heard
        state = WRITING;
        send(STOP);
        int asked = request;
        // A phrase is read in seconds: an answer that never comes must not leave the keyboard writing for ever.
        main.postDelayed(() -> { if (state == WRITING && request == asked) lost(); }, WRITING_LIMIT);
        listener.onVoiceState();
    }

    void cancel() {
        if (state == IDLE) return;
        state = IDLE;
        startWhenBound = false;
        send(CANCEL);
        listener.onVoiceState();
    }

    /** The keyboard is hidden: FreeKey Dictation frees the microphone, and keeps the model while memory allows. */
    void release() {
        cancel();
        unbind();
    }

    private void unbind() {
        if (bound) context.unbindService(connection);
        bound = false;
        service = null;
    }

    private void send(int what) {
        if (service == null) return;
        Message m = Message.obtain(null, what, request, 0);
        m.replyTo = replies;
        try { service.send(m); } catch (RemoteException e) {
            service = null;
            lost();
        }
    }

    /** FreeKey Dictation has died or gone mid-dictation: as if it failed. */
    private void lost() {
        if (state == IDLE) return;
        state = IDLE;
        listener.onVoiceText(null);
        listener.onVoiceState();
    }
}
