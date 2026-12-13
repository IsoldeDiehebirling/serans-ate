package local.seransate;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import java.io.IOException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.function.Consumer;

final class WirelessBackend implements PrivacyBackend {
    private static final String WIRELESS_DEBUGGING = "adb_wifi_enabled";
    private static final int DISCOVERY_TIMEOUT_MS = 6000;
    private static final int PAIRING_DISCOVERY_TIMEOUT_MS = 10_000;

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable changed;
    private Status status = Status.UNPAIRED;
    private Operation operation;

    WirelessBackend(Context context, Runnable changed) {
        this.context = context.getApplicationContext();
        this.changed = changed;
    }

    @Override
    public Kind kind() {
        return Kind.WIRELESS;
    }

    @Override
    public Status status() {
        return status;
    }

    @Override
    public void refresh() {
        if (operation != null) {
            return;
        }
        int boot = WirelessAdbIdentity.bootCount(context);
        Status available = available(boot);
        if (available == Status.PAIRED) {
            start(null, worker -> connect(worker, boot, null), ignored -> { });
        } else {
            publish(available);
        }
    }

    @Override
    public void launch(PrivacyLaunch request, LaunchListener listener) {
        if (request.backend != kind() || !context.getPackageName().equals(request.ownerPackage)) {
            listener.complete(Failure.START_REJECTED);
            return;
        }
        release();
        int boot = WirelessAdbIdentity.bootCount(context);
        Status available = available(boot);
        if (available != Status.PAIRED) {
            listener.complete(available == Status.DEBUGGING_OFF ? Failure.DEBUGGING_OFF : Failure.PAIR_REQUIRED);
            return;
        }
        start(null, worker -> connect(worker, boot, request), listener::complete);
    }

    void pair(char[] code, Consumer<Failure> listener) {
        char[] digits = code.clone();
        Arrays.fill(code, '\0');
        if (digits.length != 6) {
            Arrays.fill(digits, '\0');
            listener.accept(Failure.PAIR_REQUIRED);
            return;
        }
        for (char digit : digits) {
            if (digit < '0' || digit > '9') {
                Arrays.fill(digits, '\0');
                listener.accept(Failure.PAIR_REQUIRED);
                return;
            }
        }
        release();
        if (!isDebuggingEnabled()) {
            Arrays.fill(digits, '\0');
            listener.accept(Failure.DEBUGGING_OFF);
            return;
        }
        int boot = WirelessAdbIdentity.bootCount(context);
        if (boot < 0) {
            Arrays.fill(digits, '\0');
            publish(Status.ERROR);
            listener.accept(Failure.START_REJECTED);
            return;
        }
        start(digits, worker -> pair(worker, boot), listener);
    }

    private Result pair(Operation worker, int boot) throws InterruptedException {
        boolean registered = false;
        try {
            WirelessAdbIdentity identity = WirelessAdbIdentity.create();
            int port = LocalAdbDiscovery.find(context, LocalAdbDiscovery.PAIRING, PAIRING_DISCOVERY_TIMEOUT_MS);
            if (port == 0) {
                return new Result(available(boot), Failure.UNREACHABLE);
            }
            try (Socket socket = worker.openSocket()) {
                if (!WirelessAdbTransport.pair(socket, port, worker.code, identity)) {
                    return new Result(available(boot), Failure.PAIR_REQUIRED);
                }
            }
            worker.checkCancelled();
            identity.save(context, boot);
            registered = true;
            return connect(worker, boot, null);
        } catch (SocketTimeoutException timeout) {
            return new Result(available(boot), Failure.TIMEOUT);
        } catch (IOException transportError) {
            return new Result(available(boot), registered ? Failure.UNREACHABLE : Failure.PAIR_REQUIRED);
        } catch (GeneralSecurityException | RuntimeException | LinkageError unavailable) {
            return new Result(Status.ERROR, Failure.START_REJECTED);
        }
    }

    private Result connect(Operation worker, int boot, PrivacyLaunch request) throws InterruptedException {
        if (!isDebuggingEnabled()) {
            return new Result(available(boot), Failure.DEBUGGING_OFF);
        }
        if (!WirelessAdbIdentity.hasCredential(context, boot)) {
            return new Result(available(boot), Failure.PAIR_REQUIRED);
        }
        boolean authenticated = false;
        try {
            int port = LocalAdbDiscovery.find(context, LocalAdbDiscovery.CONNECT, DISCOVERY_TIMEOUT_MS);
            if (port == 0) {
                return new Result(available(boot), Failure.UNREACHABLE);
            }
            WirelessAdbIdentity identity = WirelessAdbIdentity.load(context, boot);
            try (Socket socket = worker.openSocket();
                 WirelessAdbTransport transport = WirelessAdbTransport.connect(socket, port, identity)) {
                authenticated = true;
                worker.checkCancelled();
                if (request != null && !transport.launch(request)) {
                    return new Result(Status.CONNECTED, Failure.START_REJECTED);
                }
                return new Result(Status.CONNECTED, null);
            }
        } catch (WirelessAdbTransport.AuthorizationException rejected) {
            worker.checkCancelled();
            if (!isDebuggingEnabled()) {
                return new Result(available(boot), Failure.DEBUGGING_OFF);
            }
            WirelessAdbIdentity.invalidateCredential(context);
            return new Result(Status.EXPIRED, Failure.PAIR_REQUIRED);
        } catch (SocketTimeoutException timeout) {
            return new Result(available(boot), Failure.TIMEOUT);
        } catch (IOException transportError) {
            return new Result(available(boot), authenticated ? Failure.START_REJECTED : Failure.UNREACHABLE);
        } catch (GeneralSecurityException | RuntimeException | LinkageError unavailable) {
            return new Result(Status.ERROR, Failure.START_REJECTED);
        }
    }

    private boolean isDebuggingEnabled() {
        return Settings.Global.getInt(context.getContentResolver(), WIRELESS_DEBUGGING, 0) == 1;
    }

    private Status available(int boot) {
        boolean hasCredential = WirelessAdbIdentity.hasCredential(context, boot);
        if (!hasCredential && WirelessAdbIdentity.wasPaired(context)) {
            return Status.EXPIRED;
        }
        if (!isDebuggingEnabled()) {
            return Status.DEBUGGING_OFF;
        }
        return hasCredential ? Status.PAIRED : Status.UNPAIRED;
    }

    private void start(char[] code, Work task, Consumer<Failure> listener) {
        Operation next = new Operation(code);
        Thread thread = new Thread(() -> {
            Result result;
            try {
                result = task.run(next);
            } catch (InterruptedException cancelled) {
                Thread.currentThread().interrupt();
                return;
            } finally {
                next.clearCode();
            }
            main.post(() -> {
                if (operation == next) {
                    operation = null;
                    publish(result.status);
                    listener.accept(result.failure);
                }
            });
        }, "serans-wireless-adb");
        next.thread = thread;
        operation = next;
        publish(Status.CONNECTING);
        thread.start();
    }

    @Override
    public void release() {
        Operation previous = operation;
        operation = null;
        if (previous != null) {
            previous.cancel();
        }
        publish(available(WirelessAdbIdentity.bootCount(context)));
    }

    private void publish(Status value) {
        if (value != status) {
            status = value;
            changed.run();
        }
    }

    @FunctionalInterface
    private interface Work {
        Result run(Operation worker) throws InterruptedException;
    }

    private static final class Result {
        final Status status;
        final Failure failure;

        Result(Status status, Failure failure) {
            this.status = status;
            this.failure = failure;
        }
    }

    private static final class Operation {
        final char[] code;
        Thread thread;
        private Socket socket;
        private volatile boolean cancelled;

        Operation(char[] code) {
            this.code = code;
        }

        synchronized Socket openSocket() throws InterruptedException {
            checkCancelled();
            socket = new Socket();
            return socket;
        }

        void checkCancelled() throws InterruptedException {
            if (cancelled || Thread.currentThread().isInterrupted()) {
                throw new InterruptedException();
            }
        }

        void clearCode() {
            if (code != null) {
                Arrays.fill(code, '\0');
            }
        }

        synchronized void cancel() {
            cancelled = true;
            thread.interrupt();
            clearCode();
            if (socket != null) {
                try {
                    socket.close();
                } catch (IOException ignored) {
                    // Closing a partially established connection is best effort.
                }
            }
        }
    }
}
