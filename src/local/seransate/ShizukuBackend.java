package local.seransate;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.ResultReceiver;

import rikka.shizuku.Shizuku;

/** The external Shizuku service is owned by the user. Only our UserService is unbound. */
final class ShizukuBackend implements PrivacyBackend {
    static final String APP_PACKAGE = "moe.shizuku.privileged.api";
    private static final int LAUNCH_TIMEOUT_MS = 30_000;
    private static int nextPermissionRequest = 0x5100;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable onStatusChanged;
    private final Shizuku.UserServiceArgs serviceArgs;
    private final Shizuku.OnBinderReceivedListener binderReceived = this::readStatus;
    private final Shizuku.OnBinderDeadListener binderDead = this::serverDisconnected;
    private final Shizuku.OnRequestPermissionResultListener permissionResult = this::onPermissionResult;

    private volatile Status observed = Status.SHIZUKU_STOPPED;
    private boolean observing;
    private Attempt attempt;

    ShizukuBackend(Context context, Runnable onStatusChanged) {
        this.onStatusChanged = onStatusChanged;
        serviceArgs = new Shizuku.UserServiceArgs(new ComponentName(context, ShizukuPrivacyUserService.class))
                .processNameSuffix("strict-privacy")
                .daemon(true)
                .version(1);
    }

    @Override
    public Kind kind() {
        return Kind.SHIZUKU;
    }

    @Override
    public Status status() {
        return observed;
    }

    @Override
    public void refresh() {
        if (!observing) {
            observing = true;
            Shizuku.addBinderReceivedListener(binderReceived, main);
            Shizuku.addBinderDeadListener(binderDead, main);
            Shizuku.addRequestPermissionResultListener(permissionResult, main);
        }
        readStatus();
    }

    @Override
    public void launch(PrivacyLaunch request, LaunchListener listener) {
        if (attempt != null || request.backend != Kind.SHIZUKU) {
            listener.complete(Failure.START_REJECTED);
            return;
        }
        refresh();
        if (observed == Status.SHIZUKU_STOPPED || observed == Status.ERROR) {
            listener.complete(Failure.SHIZUKU_STOPPED);
            return;
        }
        Attempt next = new Attempt(request, listener);
        attempt = next;
        main.postDelayed(next.timeout, LAUNCH_TIMEOUT_MS);
        try {
            if (observed == Status.CONNECTED) {
                bind(next);
            } else {
                next.permissionRequest = ++nextPermissionRequest;
                Shizuku.requestPermission(next.permissionRequest);
            }
        } catch (RuntimeException error) {
            finish(next, Failure.SHIZUKU_STOPPED);
        }
    }

    @Override
    public void release() {
        Attempt current = attempt;
        attempt = null;
        if (current != null) {
            main.removeCallbacks(current.timeout);
            unbind(current, true);
        }
        if (observing) {
            observing = false;
            Shizuku.removeBinderReceivedListener(binderReceived);
            Shizuku.removeBinderDeadListener(binderDead);
            Shizuku.removeRequestPermissionResultListener(permissionResult);
        }
        readStatus();
    }

    private void bind(Attempt current) {
        setStatus(Status.CONNECTING);
        current.bound = true;
        try {
            Shizuku.bindUserService(serviceArgs, current);
        } catch (RuntimeException error) {
            finish(current, Failure.UNREACHABLE);
        }
    }

    private void onPermissionResult(int requestCode, int result) {
        Attempt current = attempt;
        if (current == null || current.permissionRequest != requestCode) {
            readStatus();
            return;
        }
        if (result == PackageManager.PERMISSION_GRANTED) {
            bind(current);
        } else {
            finish(current, Failure.SHIZUKU_PERMISSION);
        }
    }

    private void serverDisconnected() {
        Attempt current = attempt;
        if (current == null) {
            setStatus(Status.SHIZUKU_STOPPED);
        } else {
            finish(current, Failure.SHIZUKU_STOPPED);
        }
    }

    private void readStatus() {
        try {
            if (!Shizuku.pingBinder() || Shizuku.isPreV11()) {
                setStatus(Status.SHIZUKU_STOPPED);
            } else if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                setStatus(Status.SHIZUKU_PERMISSION);
            } else {
                setStatus(attempt != null && attempt.bound ? Status.CONNECTING : Status.CONNECTED);
            }
        } catch (RuntimeException error) {
            setStatus(Status.SHIZUKU_STOPPED);
        }
    }

    private void setStatus(Status next) {
        if (observed != next) {
            observed = next;
            onStatusChanged.run();
        }
    }

    private void finish(Attempt current, Failure failure) {
        if (attempt != current) {
            return;
        }
        attempt = null;
        main.removeCallbacks(current.timeout);
        unbind(current, failure != null);
        readStatus();
        current.listener.complete(failure);
    }

    private void unbind(Attempt current, boolean cancel) {
        if (!current.bound) {
            return;
        }
        current.bound = false;
        if (cancel && current.remote != null) {
            Parcel data = Parcel.obtain();
            try {
                data.writeInterfaceToken(ShizukuPrivacyUserService.DESCRIPTOR);
                current.remote.transact(ShizukuPrivacyUserService.CANCEL, data, null, IBinder.FLAG_ONEWAY);
            } catch (RemoteException | RuntimeException ignored) {
                // The UserService may already have disconnected.
            } finally {
                data.recycle();
            }
        }
        try {
            // First clear the local callback, then remove only this app's UserService on cancellation.
            Shizuku.unbindUserService(serviceArgs, current, false);
        } catch (RuntimeException ignored) {
            // This is also called after Binder death.
        }
        if (cancel && Shizuku.pingBinder()) {
            try {
                Shizuku.unbindUserService(serviceArgs, current, true);
            } catch (RuntimeException ignored) {
                // The service can stop between ping and unbind.
            }
        }
    }

    private final class Attempt implements ServiceConnection {
        final PrivacyLaunch request;
        final LaunchListener listener;
        final Runnable timeout = () -> finish(this, Failure.TIMEOUT);
        boolean bound;
        int permissionRequest;
        IBinder remote;

        Attempt(PrivacyLaunch request, LaunchListener listener) {
            this.request = request;
            this.listener = listener;
        }

        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            main.post(() -> sendLaunch(service));
        }

        private void sendLaunch(IBinder service) {
            if (attempt != this) {
                return;
            }
            remote = service;
            ResultReceiver result = new ResultReceiver(main) {
                @Override
                protected void onReceiveResult(int resultCode, Bundle data) {
                    finish(Attempt.this, resultCode == ShizukuPrivacyUserService.ACCEPTED
                            ? null : Failure.START_REJECTED);
                }
            };
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(ShizukuPrivacyUserService.DESCRIPTOR);
                data.writeString(request.token);
                result.writeToParcel(data, 0);
                if (service == null || !service.transact(ShizukuPrivacyUserService.START, data, reply, 0)) {
                    finish(this, Failure.UNREACHABLE);
                    return;
                }
                reply.readException();
                if (reply.readInt() != ShizukuPrivacyUserService.ACCEPTED) {
                    finish(this, Failure.START_REJECTED);
                }
            } catch (RemoteException | RuntimeException error) {
                finish(this, Failure.UNREACHABLE);
            } finally {
                data.recycle();
                reply.recycle();
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            main.post(() -> finish(this, Failure.UNREACHABLE));
        }
    }
}
