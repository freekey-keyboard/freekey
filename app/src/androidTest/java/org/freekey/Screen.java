package org.freekey;

import android.annotation.SuppressLint;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.inspector.WindowInspector;

import java.lang.reflect.Field;
import java.util.List;
import java.util.function.Predicate;

/** Finds views in all the windows of this process: activities, dialogs and the keyboard. */
final class Screen {
    /**
     * Looks in the topmost window first, so an open dialog wins over the page behind it; null if there
     * is none. Main thread only.
     */
    static View find(Predicate<View> p) {
        List<View> roots = windows();
        for (int i = roots.size() - 1; i >= 0; i--) {
            View f = roots.get(i).isShown() ? find(roots.get(i), p) : null;
            if (f != null) return f;
        }
        return null;
    }

    @SuppressLint("PrivateApi") @SuppressWarnings("unchecked")
    private static List<View> windows() {
        if (Build.VERSION.SDK_INT >= 29) return WindowInspector.getGlobalWindowViews();
        try { // the public way came with Android 10; before, nothing forbids the private one
            Class<?> global = Class.forName("android.view.WindowManagerGlobal");
            Field views = global.getDeclaredField("mViews");
            views.setAccessible(true);
            return (List<View>) views.get(global.getMethod("getInstance").invoke(null));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static View find(View v, Predicate<View> p) {
        if (p.test(v)) return v;
        if (v instanceof ViewGroup)
            for (int i = ((ViewGroup) v).getChildCount() - 1; i >= 0; i--) {
                View f = find(((ViewGroup) v).getChildAt(i), p);
                if (f != null) return f;
            }
        return null;
    }
}
