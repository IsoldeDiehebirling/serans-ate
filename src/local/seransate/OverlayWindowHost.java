package local.seransate;

import android.util.Log;
import android.view.View;
import android.view.WindowManager;

import java.util.function.Consumer;

/** Owns one overlay attachment and its last presented protection mode. Writes run on the UI thread. */
final class OverlayWindowHost<V extends View> {
    private final int inactive;
    private volatile State<V> state;

    OverlayWindowHost(int inactive) {
        this.inactive = inactive;
        state = new State<>(null, inactive);
    }

    V view() {
        Attachment<V> attachment = state.attachment;
        return attachment == null ? null : attachment.view;
    }

    boolean owns(View candidate) {
        return candidate != null && view() == candidate;
    }

    int protection() {
        return state.protection;
    }

    void attach(V view, WindowManager manager, WindowManager.LayoutParams layout) {
        Attachment<V> attachment = new Attachment<>(view, manager);
        state = new State<>(attachment, inactive);
        manager.addView(view, layout);
    }

    boolean update(V view, WindowManager.LayoutParams layout) {
        Attachment<V> attachment = state.attachment;
        if (attachment == null || attachment.view != view || !view.isAttachedToWindow()) return false;
        attachment.manager.updateViewLayout(view, layout);
        return true;
    }

    boolean present(V view, int protection) {
        State<V> current = state;
        if (current.attachment == null || current.attachment.view != view || !view.isAttachedToWindow()
                || protection == inactive || current.protection != inactive) return false;
        state = new State<>(current.attachment, protection);
        return true;
    }

    boolean suspend(V view) {
        State<V> current = state;
        if (current.attachment == null || current.attachment.view != view || current.protection == inactive) {
            return false;
        }
        state = new State<>(current.attachment, inactive);
        return true;
    }

    Attachment<V> retire() {
        Attachment<V> closing = state.attachment;
        state = new State<>(null, inactive);
        return closing;
    }

    private static final class State<V extends View> {
        final Attachment<V> attachment;
        final int protection;

        State(Attachment<V> attachment, int protection) {
            this.attachment = attachment;
            this.protection = protection;
        }
    }

    static final class Attachment<V extends View> {
        private final V view;
        private final WindowManager manager;

        Attachment(V view, WindowManager manager) {
            this.view = view;
            this.manager = manager;
        }

        void remove(Consumer<V> releaseControls) {
            releaseControls.accept(view);
            try {
                manager.removeViewImmediate(view);
            } catch (IllegalArgumentException alreadyDetached) {
                Log.d("OverlayWindowHost", "Floating window already detached");
            }
        }
    }
}
