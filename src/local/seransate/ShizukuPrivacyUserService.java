package local.seransate;

import android.content.Context;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.ResultReceiver;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Runs the fixed instrumentation command on behalf of the app that owns this UserService. */
public final class ShizukuPrivacyUserService extends Binder {
    static final String DESCRIPTOR = "local.seransate.ShizukuPrivacyUserService";
    static final int START = IBinder.FIRST_CALL_TRANSACTION;
    static final int CANCEL = IBinder.FIRST_CALL_TRANSACTION + 1;
    static final int ACCEPTED = 0;
    private static final int REJECTED = 1;
    private static final int DESTROY = 16777115;
    private static final int PER_USER_RANGE = 100_000;
    private static final int SHELL_UID = 2000;
    private static final File NULL_OUTPUT = new File("/dev/null");

    private final String ownerPackage;
    private final int ownerUid;
    private final int user;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
    private boolean submitted;
    private boolean closed;
    private Process process;

    public ShizukuPrivacyUserService(Context context) {
        ownerPackage = context.getPackageName();
        ownerUid = context.getApplicationInfo().uid;
        user = ownerUid / PER_USER_RANGE;
        if (ownerUid % PER_USER_RANGE < 10_000
                || !ownerPackage.matches("local\\.seransate(?:\\.[a-z][a-z0-9]*)?")) {
            throw new IllegalArgumentException("Invalid privacy UserService owner");
        }
        attachInterface(null, DESCRIPTOR);
        worker.schedule(this::shutdown, 40, TimeUnit.SECONDS);
    }

    @Override
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (code == START) {
            requireOwner();
            data.enforceInterface(DESCRIPTOR);
            String token = data.readString();
            PrivacyLaunch launch = new PrivacyLaunch(PrivacyBackend.Kind.SHIZUKU, ownerPackage, user, token);
            ResultReceiver result = ResultReceiver.CREATOR.createFromParcel(data);
            if (data.dataAvail() != 0 || reply == null) {
                throw new IllegalArgumentException("Invalid privacy launch request");
            }
            reply.writeNoException();
            reply.writeInt(submit(launch, result) ? ACCEPTED : REJECTED);
            return true;
        }
        if (code == CANCEL) {
            requireOwner();
            data.enforceInterface(DESCRIPTOR);
            if (data.dataAvail() != 0) {
                throw new IllegalArgumentException("Unknown cancellation data");
            }
            shutdown();
            return true;
        }
        if (code == DESTROY) {
            int caller = Binder.getCallingUid();
            if (caller != 0 && caller != SHELL_UID && caller != ownerUid) {
                throw new SecurityException("Unexpected privacy UserService controller");
            }
            if (reply != null) {
                reply.writeNoException();
            }
            shutdown();
            return true;
        }
        return super.onTransact(code, data, reply, flags);
    }

    private void requireOwner() {
        if (Binder.getCallingUid() != ownerUid) {
            throw new SecurityException("Only the owning application can start or cancel its privacy session");
        }
    }

    private synchronized boolean submit(PrivacyLaunch launch, ResultReceiver result) {
        if (closed || submitted) {
            return false;
        }
        submitted = true;
        worker.execute(() -> runLaunch(launch, result));
        return true;
    }

    private void runLaunch(PrivacyLaunch launch, ResultReceiver result) {
        int outcome = REJECTED;
        try {
            Process child;
            synchronized (this) {
                if (closed) {
                    return;
                }
                child = new ProcessBuilder(launch.arguments())
                        .redirectErrorStream(true)
                        .redirectOutput(NULL_OUTPUT)
                        .start();
                process = child;
            }
            if (child.waitFor(12, TimeUnit.SECONDS) && child.exitValue() == 0) {
                outcome = ACCEPTED;
            }
        } catch (IOException ignored) {
            // The client receives a scoped error. Command arguments are never logged.
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } finally {
            synchronized (this) {
                destroyChild();
                if (!closed) {
                    result.send(outcome, null);
                    worker.schedule(this::shutdown, 500, TimeUnit.MILLISECONDS);
                }
            }
        }
    }

    private synchronized void shutdown() {
        if (closed) {
            return;
        }
        closed = true;
        destroyChild();
        // Delay shutdown of this isolated UserService long enough to finish any Binder reply.
        worker.schedule(() -> System.exit(0), 150, TimeUnit.MILLISECONDS);
    }

    private void destroyChild() {
        if (process != null) {
            process.destroyForcibly();
            process = null;
        }
    }
}
