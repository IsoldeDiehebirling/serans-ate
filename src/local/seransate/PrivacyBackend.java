package local.seransate;

interface PrivacyBackend {
    enum Kind {
        WIRELESS("wireless"), ROOT("root"), SHIZUKU("shizuku");

        final String id;

        Kind(String id) {
            this.id = id;
        }

        static Kind fromId(String id) {
            for (Kind kind : values()) {
                if (kind.id.equals(id)) {
                    return kind;
                }
            }
            return null;
        }
    }

    enum Status {
        UNPAIRED("unpaired"), PAIRED("paired"), CONNECTING("connecting"), CONNECTED("connected"),
        EXPIRED("expired"), DEBUGGING_OFF("debuggingOff"), SU_MISSING("suMissing"),
        ROOT_AVAILABLE("rootAvailable"), ROOT_DENIED("rootDenied"),
        SHIZUKU_STOPPED("shizukuStopped"), SHIZUKU_PERMISSION("shizukuPermission"),
        ERROR("error");

        final String id;

        Status(String id) {
            this.id = id;
        }
    }

    enum Failure {
        PAIR_REQUIRED, DEBUGGING_OFF, ROOT_MISSING, ROOT_DENIED, SHIZUKU_STOPPED,
        SHIZUKU_PERMISSION, UNREACHABLE, TIMEOUT, START_REJECTED
    }

    @FunctionalInterface
    interface LaunchListener {
        /** null means the request was accepted and Android is expected to replace this process. */
        void complete(Failure failure);
    }

    Kind kind();

    /** Returns the status already observed by this backend, without blocking or prompting. */
    Status status();

    /** Rechecks capabilities without requesting privileges. Called on the app's main thread. */
    void refresh();

    /** Launches only the app's own session. Results are delivered on the main thread. */
    void launch(PrivacyLaunch request, LaunchListener listener);

    /** Abandons pending work and drops this application's transport. Idempotent. */
    void release();
}
