package local.seransate;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

final class ScreenRootAccess {
    private static final String TAG = "ScreenRootAccess";
    private static final int MAGISK_31_1 = 31100;
    private static final int FIRST_APP_UID = 10_000;
    private static final int TIMEOUT_MS = 8_000;
    private static final int OUTPUT_LIMIT = 4_096;
    private static final int NOT_ROOT = 41;
    private static final int MAGISK_PERMISSION_DENIED = 13;
    private static final String ROOT_MARKER = "serans-root-ok";

    private enum Status { UNKNOWN, CHECKING, AUTHORIZED, DENIED, MISSING, ERROR }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Context context;
    private final int uid;
    private final Runnable onChange;
    private volatile State state = new State(Status.UNKNOWN, null, false);
    private boolean closed;
    private boolean refreshPending;

    ScreenRootAccess(Context context, Runnable onChange) {
        this.context = context.getApplicationContext();
        this.uid = context.getApplicationInfo().uid;
        this.onChange = onChange;
    }

    void refresh() {
        if (closed) return;
        if (state.updating || state.status == Status.CHECKING) {
            refreshPending = true;
        } else {
            run(null);
        }
    }

    void setNotification(boolean enabled) {
        State current = state;
        if (!closed && !current.updating && current.status == Status.AUTHORIZED
                && current.notification != null && current.notification != enabled) {
            run(enabled);
        }
    }

    boolean isAuthorized() {
        return state.status == Status.AUTHORIZED;
    }

    JSONObject snapshot() throws JSONException {
        State current = state;
        return new JSONObject()
                .put("status", current.status.name().toLowerCase(Locale.ROOT))
                .put("notificationSupported", current.notification != null)
                .put("notificationEnabled", current.notification)
                .put("message", current.message == 0 ? "" : context.getString(current.message))
                .put("updating", current.updating);
    }

    void close() {
        closed = true;
        worker.shutdownNow();
    }

    private void run(Boolean requested) {
        state = requested == null ? new State(Status.CHECKING, null, false)
                : new State(Status.AUTHORIZED, state.notification, true);
        onChange.run();
        worker.execute(() -> {
            State result = readPolicy(requested);
            main.post(() -> {
                if (closed) return;
                state = result;
                onChange.run();
                if (refreshPending) {
                    refreshPending = false;
                    refresh();
                }
            });
        });
    }

    private State readPolicy(Boolean requested) {
        File su = RootPrivacySession.findSu();
        if (su == null) return new State(Status.MISSING, null, false);
        try {
            Response response = execute(su, command(su, requested));
            boolean root = false;
            Boolean notification = null;
            for (String line : response.output.split("\\R")) {
                String entry = line.trim();
                if (ROOT_MARKER.equals(entry)) root = true;
                if ("notification=0".equals(entry)) notification = false;
                if ("notification=1".equals(entry)) notification = true;
            }
            if (root) {
                boolean failed = response.exitCode != 0 || (requested != null && !requested.equals(notification));
                if (failed) {
                    Log.w(TAG, "Magisk did not confirm the app notification policy");
                }
                return new State(Status.AUTHORIZED, response.exitCode == 0 ? notification : null, false,
                        failed ? R.string.screen_root_notification_failed : 0);
            }
            Status status = response.exitCode == NOT_ROOT || response.exitCode == MAGISK_PERMISSION_DENIED
                    || response.exitCode == 1 ? Status.DENIED : Status.ERROR;
            return new State(status, null, false);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return new State(Status.ERROR, null, false);
        } catch (IOException error) {
            Log.w(TAG, "Unable to check the Magisk policy", error);
            return new State(Status.ERROR, null, false);
        }
    }

    private String command(File su, Boolean requested) {
        String checkRoot = "if [ \"$(/system/bin/id -u)\" != 0 ]; then exit " + NOT_ROOT
                + "; fi; printf '%s\\n' " + ROOT_MARKER + "; ";
        if (uid < FIRST_APP_UID) return checkRoot;
        String magisk = quote(new File(su.getParentFile(), "magisk").getAbsolutePath());
        String policy = "policies WHERE uid=" + uid + " AND policy=2";
        String select = "SELECT notification FROM " + policy;
        String sql = requested == null ? select
                : "UPDATE policies SET notification=" + (requested ? 1 : 0)
                        + " WHERE uid=" + uid + " AND policy=2; " + select;
        // The policy table is internal. Only use the schema verified on Magisk 31.1.
        return checkRoot + "if [ \"$(" + magisk + " -V 2>/dev/null)\" = " + MAGISK_31_1 + " ]; then exec "
                + magisk + " --sqlite " + quote(sql) + "; fi";
    }

    private static String quote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private static Response execute(File su, String command) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(su.getAbsolutePath(), "-c", command).redirectErrorStream(true).start();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        long deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS;
        try (InputStream input = process.getInputStream()) {
            byte[] buffer = new byte[512];
            while (SystemClock.elapsedRealtime() < deadline) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                int available = input.available();
                if (available > 0) {
                    int count = input.read(buffer, 0, Math.min(available, buffer.length));
                    if (count > OUTPUT_LIMIT - output.size()) throw new IOException("Unexpected Magisk response size");
                    if (count > 0) output.write(buffer, 0, count);
                } else if (process.waitFor(40, TimeUnit.MILLISECONDS) && input.available() == 0) {
                    return new Response(process.exitValue(), new String(output.toByteArray(), StandardCharsets.UTF_8));
                }
            }
            throw new IOException("Magisk policy check timed out");
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    private static final class State {
        final Status status;
        final Boolean notification;
        final boolean updating;
        final int message;

        State(Status status, Boolean notification, boolean updating) {
            this(status, notification, updating, 0);
        }

        State(Status status, Boolean notification, boolean updating, int message) {
            this.status = status;
            this.notification = notification;
            this.updating = updating;
            this.message = message;
        }
    }

    private static final class Response {
        final int exitCode;
        final String output;

        Response(int exitCode, String output) {
            this.exitCode = exitCode;
            this.output = output;
        }
    }
}
