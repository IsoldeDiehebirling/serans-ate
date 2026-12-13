package local.seransate;

final class PrivacyBackendSmoke {
    public static void main(String[] args) {
        Fake wireless = new Fake(PrivacyBackend.Kind.WIRELESS);
        Fake root = new Fake(PrivacyBackend.Kind.ROOT);
        Fake shizuku = new Fake(PrivacyBackend.Kind.SHIZUKU);
        PrivacyBackendController session = new PrivacyBackendController("", wireless, root, shizuku);
        require(session.selected() == PrivacyBackend.Kind.WIRELESS, "A fresh install must default to wireless");
        require(new PrivacyBackendController("root", wireless, root, shizuku).selected() == PrivacyBackend.Kind.ROOT,
                "A saved backend must be retained");
        PrivacyLaunch wirelessRequest = fixture(PrivacyBackend.Kind.WIRELESS);
        int[] callbacks = new int[1];
        require(session.launch(wirelessRequest, result -> callbacks[0]++), "Default backend starts its session");
        require(!session.launch(wirelessRequest, result -> callbacks[0]++), "Only one launch at a time");
        session.select(PrivacyBackend.Kind.ROOT);
        require(wireless.releases == 1 && !session.launching(), "Switching releases the old transport");
        wireless.listener.complete(null);
        require(callbacks[0] == 0, "A stale backend result cannot open a window");
        require(!session.launch(wirelessRequest, result -> callbacks[0]++), "Other backends cannot launch a session");
        require(session.launch(fixture(PrivacyBackend.Kind.ROOT), result -> {
            require(result == PrivacyBackend.Failure.ROOT_DENIED, "The original failure remains observable");
            callbacks[0]++;
        }), "Selected Root starts");
        root.listener.complete(PrivacyBackend.Failure.ROOT_DENIED);
        require(callbacks[0] == 1 && !session.launching(), "Failure is delivered once without switching");
        require(session.selected() == PrivacyBackend.Kind.ROOT && shizuku.listener == null,
                "An error must not silently fall back");
        require(session.launch(fixture(PrivacyBackend.Kind.ROOT), result -> callbacks[0]++),
                "Root can retry after failure");
        session.cancelLaunch();
        root.listener.complete(null);
        require(callbacks[0] == 1 && root.releases == 1,
                "Cancellation releases the transport and discards the callback");
        root.throwOnLaunch = true;
        require(!session.launch(fixture(PrivacyBackend.Kind.ROOT), result -> callbacks[0]++)
                        && !session.launching(), "A synchronous transport error does not block retry");
        session.close();
        require(root.releases == 3 && shizuku.releases == 1, "Destroy releases the backends");
        require(wirelessRequest.command().startsWith("/system/bin/am instrument --user 0 --no-hidden-api-checks "),
                "Launch uses the fixed Android instrument command");
        try {
            new PrivacyLaunch(PrivacyBackend.Kind.WIRELESS, "some.other.app", 0, wirelessRequest.token);
            throw new AssertionError("A foreign package was accepted");
        } catch (IllegalArgumentException expected) {
            // The transport is restricted to the application it belongs to.
        }
    }

    private static PrivacyLaunch fixture(PrivacyBackend.Kind backend) {
        return new PrivacyLaunch(backend, "local.seransate", 0, "0123456789abcdef0123456789abcdef");
    }

    private static void require(boolean actual, String issue) {
        if (!actual) {
            throw new AssertionError(issue);
        }
    }

    private static final class Fake implements PrivacyBackend {
        final Kind type;
        int releases;
        boolean throwOnLaunch;
        LaunchListener listener;

        Fake(Kind type) {
            this.type = type;
        }

        @Override public Kind kind() { return type; }
        @Override public Status status() { return Status.UNPAIRED; }
        @Override public void refresh() {}
        @Override public void launch(PrivacyLaunch request, LaunchListener listener) {
            if (throwOnLaunch) {
                throw new IllegalStateException("Simulated synchronous transport failure");
            }
            this.listener = listener;
        }
        @Override public void release() { releases++; }
    }
}
