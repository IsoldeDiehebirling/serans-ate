package local.seransate;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

final class RootBackend implements PrivacyBackend {
    private static final int UID_RANGE_PER_USER = 100_000;
    private static final int START_TIMEOUT_SECONDS = 90;
    private static final int MAX_RESPONSE_BYTES = 4_096;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final String ownerPackage;
    private final int ownerUser;
    private Status status;
    private File executable;
    private Attempt active;

    RootBackend(Context context) {
        ownerPackage = context.getPackageName();
        ownerUser = context.getApplicationInfo().uid / UID_RANGE_PER_USER;
        refresh();
    }

    @Override
    public Kind kind() {
        return Kind.ROOT;
    }

    @Override
    public Status status() {
        return status;
    }

    @Override
    public void refresh() {
        if (active != null) {
            return;
        }
        File current = RootPrivacySession.findSu();
        if (current == null) {
            status = Status.SU_MISSING;
        } else if (!current.equals(executable)) {
            status = Status.ROOT_AVAILABLE;
        }
        executable = current;
    }

    void markSessionReady() {
        status = Status.CONNECTED;
    }

    @Override
    public void launch(PrivacyLaunch request, LaunchListener listener) {
        if (request.backend != Kind.ROOT || !ownerPackage.equals(request.ownerPackage)
                || request.user != ownerUser || active != null) {
            listener.complete(Failure.START_REJECTED);
            return;
        }
        refresh();
        File su = executable;
        if (su == null) {
            listener.complete(Failure.ROOT_MISSING);
            return;
        }

        Attempt attempt = new Attempt();
        status = Status.CONNECTING;
        active = attempt;
        attempt.worker = new Thread(() -> {
            Failure failure = run(attempt, su, request);
            main.post(() -> {
                if (active != attempt) {
                    return;
                }
                active = null;
                status = failure == null ? Status.ROOT_AVAILABLE
                        : failure == Failure.ROOT_DENIED ? Status.ROOT_DENIED : Status.ERROR;
                listener.complete(failure);
            });
        }, "SeransRootPrivacy");
        attempt.worker.start();
    }

    @Override
    public void release() {
        Attempt attempt = active;
        active = null;
        if (attempt != null) {
            attempt.worker.interrupt();
            terminate(attempt.process);
        }
        if (status == Status.CONNECTING || status == Status.CONNECTED) {
            status = executable == null ? Status.SU_MISSING : Status.ROOT_AVAILABLE;
        }
    }

    private static Failure run(Attempt attempt, File su, PrivacyLaunch request) {
        try {
            if (Thread.currentThread().isInterrupted()) {
                return Failure.START_REJECTED;
            }
            Process process = new ProcessBuilder(su.getAbsolutePath(), "-c", "exec " + request.command())
                    .redirectErrorStream(true)
                    .start();
            attempt.process = process;
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            Thread reader = new Thread(() -> readResponse(process, output), "SeransRootPrivacyResponse");
            reader.setDaemon(true);
            reader.start();
            if (!process.waitFor(START_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                return Failure.TIMEOUT;
            }
            reader.join(250L);
            return classify(process.exitValue(), new String(output.toByteArray(), StandardCharsets.UTF_8));
        } catch (IOException error) {
            return Failure.START_REJECTED;
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return Failure.START_REJECTED;
        } finally {
            terminate(attempt.process);
        }
    }

    private static void readResponse(Process process, ByteArrayOutputStream output) {
        try (InputStream source = process.getInputStream()) {
            byte[] buffer = new byte[512];
            int count;
            while ((count = source.read(buffer)) != -1) {
                int remaining = MAX_RESPONSE_BYTES - output.size();
                if (remaining > 0) {
                    output.write(buffer, 0, Math.min(count, remaining));
                }
            }
        } catch (IOException ignored) {
            // A cancelled process can close its pipe while this thread is reading.
        }
    }

    static Failure classify(int exitCode, String response) {
        String normalized = response.toLowerCase(Locale.ROOT);
        for (String line : normalized.split("\\r?\\n")) {
            String trimmed = line.trim();
            if (trimmed.equals("permission denied") || trimmed.equals("su: permission denied")
                    || trimmed.startsWith("su: request rejected")) {
                return Failure.ROOT_DENIED;
            }
        }
        if (exitCode != 0 || normalized.contains("instrumentation_failed")
                || normalized.contains("instrumentation_abort") || normalized.contains("securityexception")) {
            return Failure.START_REJECTED;
        }
        return null;
    }

    private static void terminate(Process process) {
        if (process != null && process.isAlive()) {
            process.destroyForcibly();
        }
    }

    private static final class Attempt {
        Thread worker;
        volatile Process process;
    }
}
