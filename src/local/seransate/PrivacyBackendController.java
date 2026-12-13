package local.seransate;

import java.util.EnumMap;

/** Main-thread selection, single-flight launches, and cancellation of stale callbacks. */
final class PrivacyBackendController {
    private final EnumMap<PrivacyBackend.Kind, PrivacyBackend> backends =
            new EnumMap<>(PrivacyBackend.Kind.class);
    private PrivacyBackend.Kind selected;
    private boolean launching;
    private long generation;

    PrivacyBackendController(String savedId, PrivacyBackend... implementations) {
        for (PrivacyBackend backend : implementations) {
            if (backends.put(backend.kind(), backend) != null) {
                throw new IllegalArgumentException("Duplicate privacy backend " + backend.kind().id);
            }
        }
        if (backends.size() != PrivacyBackend.Kind.values().length) {
            throw new IllegalArgumentException("Missing privacy backend");
        }
        PrivacyBackend.Kind saved = PrivacyBackend.Kind.fromId(savedId);
        selected = saved == null ? PrivacyBackend.Kind.WIRELESS : saved;
    }

    PrivacyBackend.Kind selected() {
        return selected;
    }

    PrivacyBackend.Status status(PrivacyBackend.Kind kind) {
        return backends.get(kind).status();
    }

    boolean launching() {
        return launching;
    }

    void refresh() {
        for (PrivacyBackend backend : backends.values()) {
            backend.refresh();
        }
    }

    void select(PrivacyBackend.Kind next) {
        if (next == null || next == selected) {
            return;
        }
        generation++;
        launching = false;
        backends.get(selected).release();
        selected = next;
        backends.get(next).refresh();
    }

    boolean launch(PrivacyLaunch request, PrivacyBackend.LaunchListener listener) {
        if (request.backend != selected || launching) {
            return false;
        }
        launching = true;
        long attempt = ++generation;
        try {
            backends.get(selected).launch(request, failure -> {
                if (generation != attempt) {
                    return;
                }
                launching = false;
                generation++;
                listener.complete(failure);
            });
        } catch (RuntimeException error) {
            if (generation != attempt) {
                throw error;
            }
            cancelLaunch();
            return false;
        }
        return true;
    }

    void cancelLaunch() {
        if (launching) {
            generation++;
            launching = false;
            backends.get(selected).release();
        }
    }

    void close() {
        generation++;
        launching = false;
        for (PrivacyBackend backend : backends.values()) {
            backend.release();
        }
    }
}
