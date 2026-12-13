package local.seransate;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONException;
import org.json.JSONObject;

final class PrivacySessionManager {
    private final Context app;
    private final SharedPreferences preferences;
    private final Runnable update;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final PrivacyBackendController controller;
    private final WirelessBackend wireless;
    private final RootBackend root;
    private PrivacyBackend.Failure failure;
    private PrivacyLaunch pending;
    private boolean disposed;
    private volatile JSONObject snapshot = new JSONObject();

    PrivacySessionManager(Context context, SharedPreferences preferences, Runnable update) {
        app = context.getApplicationContext();
        this.preferences = preferences;
        this.update = update;
        wireless = new WirelessBackend(app, this::publish);
        root = new RootBackend(app);
        ShizukuBackend shizuku = new ShizukuBackend(app, this::publish);
        controller = new PrivacyBackendController(preferences.getString(RootPrivacySession.SELECTED, ""),
                wireless, root, shizuku);
        main.post(this::refresh);
    }

    JSONObject snapshot() {
        return snapshot;
    }

    boolean canDisplayStrict() {
        return RootPrivacyInstrumentation.hasSession(controller.selected());
    }

    boolean isPending() {
        return pending != null;
    }

    boolean isSelected(PrivacyBackend.Kind backend) {
        return controller.selected() == backend;
    }

    void refresh() {
        if (!disposed) {
            controller.refresh();
            publish();
        }
    }

    void confirmSession() {
        pending = null;
        failure = null;
        if (isSelected(PrivacyBackend.Kind.ROOT)) {
            root.markSessionReady();
        }
        publish();
    }

    void unsupportedSession() {
        abandonLaunch();
        RootPrivacyInstrumentation.invalidateSession();
        failure = PrivacyBackend.Failure.START_REJECTED;
        publish();
    }

    boolean select(PrivacyBackend.Kind backend) {
        if (disposed || isSelected(backend)) {
            return false;
        }
        if (!preferences.edit().putString(RootPrivacySession.SELECTED, backend.id).commit()) {
            failure = PrivacyBackend.Failure.START_REJECTED;
            publish();
            return false;
        }
        abandonLaunch();
        RootPrivacyInstrumentation.invalidateSession();
        failure = null;
        controller.select(backend);
        publish();
        return true;
    }

    void launch() {
        if (disposed || pending != null || canDisplayStrict()) {
            return;
        }
        PrivacyLaunch request = RootPrivacySession.prepare(app, controller.selected());
        if (request == null) {
            failure = PrivacyBackend.Failure.START_REJECTED;
            publish();
            return;
        }
        pending = request;
        failure = null;
        publish();
        if (!controller.launch(request, result -> {
            if (result == null) {
                main.postDelayed(() -> failIfPending(request, PrivacyBackend.Failure.START_REJECTED), 10_000L);
            } else {
                failIfPending(request, result);
            }
        })) {
            failIfPending(request, PrivacyBackend.Failure.START_REJECTED);
        }
        main.postDelayed(() -> failIfPending(request, PrivacyBackend.Failure.TIMEOUT), 105_000L);
    }

    void pair(char[] code, java.util.function.Consumer<PrivacyBackend.Failure> result) {
        if (disposed || !isSelected(PrivacyBackend.Kind.WIRELESS)) {
            java.util.Arrays.fill(code, '\0');
            result.accept(PrivacyBackend.Failure.PAIR_REQUIRED);
            return;
        }
        failure = null;
        char[] reply = code.clone();
        wireless.pair(reply, issue -> {
            java.util.Arrays.fill(reply, '\0');
            if (!disposed && isSelected(PrivacyBackend.Kind.WIRELESS)) {
                failure = issue;
                publish();
                result.accept(issue);
            }
        });
        publish();
    }

    private void failIfPending(PrivacyLaunch request, PrivacyBackend.Failure result) {
        if (!disposed && pending == request) {
            abandonLaunch();
            controller.cancelLaunch();
            failure = result;
            publish();
        }
    }

    private void abandonLaunch() {
        PrivacyLaunch cancelled = pending;
        pending = null;
        if (cancelled != null) {
            RootPrivacySession.consume(app, cancelled.token);
        }
    }

    void close() {
        disposed = true;
        abandonLaunch();
        controller.close();
        main.removeCallbacksAndMessages(null);
    }

    private void publish() {
        if (disposed || controller == null) {
            return;
        }
        JSONObject next = new JSONObject();
        try {
            JSONObject statuses = new JSONObject();
            for (PrivacyBackend.Kind kind : PrivacyBackend.Kind.values()) {
                statuses.put(kind.id, controller.status(kind).id);
            }
            next.put("selected", controller.selected().id);
            next.put("statuses", statuses);
            next.put("sessionReady", canDisplayStrict());
            next.put("pending", pending != null);
            next.put("failure", failure == null ? "" : failure.name());
        } catch (JSONException ignored) {
            // Keys and values are typed constants.
        }
        snapshot = next;
        update.run();
    }
}
