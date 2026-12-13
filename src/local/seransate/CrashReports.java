package local.seransate;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Process;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

final class CrashReports {
    private static final int MAX_REPORTS = 10;
    private static final int LOG_LINES = 200;
    private static final String EXCEPTION = "Exception: ";
    private static final String LOGCAT_UNAVAILABLE = "(No app logs available)";
    private static final String LEGACY_REPORT = "last-crash.json";
    private static final String LEGACY_SEEN = "last-crash-seen";
    private static final String SEEN = "seen";
    private static final Pattern REPORT_NAME = Pattern.compile("crash-\\d{8}-\\d{6}(?:-\\d+|-legacy)?\\.txt");
    private static final DateTimeFormatter FILE_DATE = DateTimeFormatter
            .ofPattern("yyyyMMdd-HHmmss", Locale.ROOT).withZone(ZoneOffset.UTC);
    private static boolean installed;

    private CrashReports() {}

    static synchronized void install(Context context) {
        if (installed) return;
        File directory = directory(context);
        String app = appInfo(context);
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            private boolean captured;

            @Override
            public void uncaughtException(Thread thread, Throwable failure) {
                try {
                    captureOnce(thread, failure);
                } catch (Throwable ignored) {
                    // Crash reporting is best effort. Always hand the original failure back to Android.
                } finally {
                    if (previous != null) {
                        previous.uncaughtException(thread, failure);
                    } else {
                        Process.killProcess(Process.myPid());
                    }
                }
            }

            private synchronized void captureOnce(Thread thread, Throwable failure) throws IOException {
                if (captured) return;
                captured = true;
                Instant time = Instant.now();
                StringWriter stack = new StringWriter();
                failure.printStackTrace(new PrintWriter(stack));
                String exception = failure.getClass().getName();
                String summary = firstLine(stack.toString());
                if (!summary.startsWith(exception)) summary = exception + ": " + summary;
                String report = EXCEPTION + summary + "\nTime: " + time + "\n" + app
                        + "Thread: " + thread.getName() + "\n"
                        + "Build.MANUFACTURER: " + Build.MANUFACTURER + "\n"
                        + "Build.BRAND: " + Build.BRAND + "\n"
                        + "Build.MODEL: " + Build.MODEL + "\n"
                        + "Build.DEVICE: " + Build.DEVICE + "\n"
                        + "Build.PRODUCT: " + Build.PRODUCT + "\n"
                        + "Build.ID: " + Build.ID + "\n"
                        + "Build.FINGERPRINT: " + Build.FINGERPRINT + "\n"
                        + "Build.VERSION.RELEASE: " + Build.VERSION.RELEASE + "\n"
                        + "Build.VERSION.SDK_INT: " + Build.VERSION.SDK_INT + "\n"
                        + "\nStack trace:\n" + stack
                        + "\nLogcat (up to " + LOG_LINES + " lines):\n" + recentLogcat() + "\n";
                ensureDirectory(directory);
                String name = "crash-" + FILE_DATE.format(time);
                File target = new File(directory, name + ".txt");
                for (int suffix = 1; target.exists(); suffix++) {
                    target = new File(directory, name + "-" + suffix + ".txt");
                }
                write(target, AnalysisProvider.withoutLoadedCredential(report), time.toEpochMilli());
                prune(directory);
            }
        });
        installed = true;
    }

    private static String appInfo(Context context) {
        String versionName = "";
        long versionCode = 0;
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            versionName = info.versionName;
            versionCode = info.getLongVersionCode();
        } catch (PackageManager.NameNotFoundException ignored) {
            // Keep reporting even when the package version is unavailable.
        }
        return "Version name: " + versionName + "\nVersion code: " + versionCode
                + "\nChannel: " + channel(context) + "\nPackage: " + context.getPackageName() + "\n";
    }

    static String channel(Context context) {
        switch (context.getPackageName()) {
            case "local.seransate.b1qa": return "X";
            case "local.seransate.ci": return "CI";
            default: return "release";
        }
    }

    private static String recentLogcat() {
        java.lang.Process logcat = null;
        try {
            logcat = new ProcessBuilder("/system/bin/logcat", "-d", "-t", Integer.toString(LOG_LINES),
                    "-b", "main", "--pid=" + Process.myPid(), "-v", "threadtime", "-s", "CaptureProbe:V",
                    "SeransVision:V", "SeransAnalysisJob:V", "SeransCaptions:V", "ScreenAudioCapture:V",
                    "ScreenRootAccess:V", "FloatingCard:V", "SeransFloatingIsland:V", "FollowUp:V",
                    "SeransPrivacySession:V", "OverlayWindowHost:V", "StrictSurfaceProtection:V",
                    "UiTreeWindow:V", "UiTreeSearchActivity:V", "UiTreeAction:V", "SubtitleStore:V").start();
            java.lang.Process source = logcat;
            FutureTask<String> output = new FutureTask<>(() -> {
                ArrayDeque<String> lines = new ArrayDeque<>(LOG_LINES);
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                        source.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.startsWith("--------- ")) continue;
                        if (lines.size() == LOG_LINES) lines.removeFirst();
                        lines.addLast(line);
                    }
                }
                return lines.isEmpty() ? LOGCAT_UNAVAILABLE : String.join("\n", lines);
            });
            Thread reader = new Thread(output, "crash-logcat");
            reader.setDaemon(true);
            reader.start();
            return output.get(1500, TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return LOGCAT_UNAVAILABLE;
        } catch (IOException | ExecutionException | TimeoutException | RuntimeException unavailable) {
            return LOGCAT_UNAVAILABLE;
        } finally {
            if (logcat != null) logcat.destroyForcibly();
        }
    }

    // Older builds saved one summary with fixed exception and component identifiers.
    static void importLegacy(Context context) {
        File noBackup = context.getNoBackupFilesDir();
        File source = new File(noBackup, LEGACY_REPORT);
        if (!source.isFile() || source.length() > 4096) return;
        try {
            JSONObject legacy = new JSONObject(read(source));
            long at = legacy.optLong("at");
            String kind = legacy.optString("kind");
            if (legacy.optInt("schema") != 1 || at <= 0 || !kind.matches("[A-Z_]{1,32}")) return;
            Instant time = Instant.ofEpochMilli(at);
            File directory = directory(context);
            ensureDirectory(directory);
            File target = new File(directory, "crash-" + FILE_DATE.format(time) + "-legacy.txt");
            if (!target.isFile()) {
                StringBuilder report = new StringBuilder(EXCEPTION).append(kind)
                        .append("\nTime: ").append(time).append("\nVersion code: ").append(legacy.optLong("versionCode"))
                        .append("\nChannel: ").append(channel(context)).append("\nThread: ")
                        .append(legacy.optBoolean("mainThread") ? "main" : "(background)")
                        .append("\nBuild.VERSION.SDK_INT: ").append(legacy.optInt("sdk"))
                        .append("\n\nLegacy stack summary:\n");
                JSONArray frames = legacy.optJSONArray("frames");
                if (frames != null) {
                    for (int i = 0; i < frames.length(); i++) {
                        JSONObject frame = frames.optJSONObject(i);
                        if (frame == null) continue;
                        report.append("    at ").append(frame.optString("component"))
                                .append(':').append(frame.optInt("line")).append('\n');
                    }
                }
                write(target, report.toString(), at);
            }
            File seen = new File(noBackup, LEGACY_SEEN);
            if (seen.isFile() && seen.length() <= 64 && legacy.optString("id").equals(read(seen))) {
                Record latest = latest(context);
                if (latest != null && latest.id.equals(target.getName()) && !markSeen(context, latest)) return;
            }
            Files.deleteIfExists(source.toPath());
            Files.deleteIfExists(seen.toPath());
            prune(directory);
        } catch (IOException | JSONException ignored) {
            // A failed conversion can be retried on the next launch.
        }
    }

    static Record latest(Context context) {
        File[] files = reportFiles(directory(context));
        return files.length == 0 ? null : summary(context, files[0]);
    }

    static JSONArray list(Context context) throws JSONException {
        JSONArray result = new JSONArray();
        for (File file : reportFiles(directory(context))) {
            Record record = summary(context, file);
            if (record != null) result.put(new JSONObject().put("id", record.id)
                    .put("at", record.at).put("summary", record.summary));
        }
        return result;
    }

    static String text(Context context, String id) throws IOException {
        if (id == null || !REPORT_NAME.matcher(id).matches()) return "";
        return redact(read(new File(directory(context), id)));
    }

    static boolean markSeen(Context context, Record record) {
        return state(context).edit().putString(SEEN, record.id + ":" + record.at).commit();
    }

    static boolean clear(Context context) {
        try {
            for (File file : reportFiles(directory(context))) Files.deleteIfExists(file.toPath());
            File noBackup = context.getNoBackupFilesDir();
            Files.deleteIfExists(new File(noBackup, LEGACY_REPORT).toPath());
            Files.deleteIfExists(new File(noBackup, LEGACY_SEEN).toPath());
            return state(context).edit().remove(SEEN).commit();
        } catch (IOException failure) {
            return false;
        }
    }

    static void writeBundle(Context context, OutputStream output, JSONObject settings)
            throws IOException, JSONException {
        try (ZipOutputStream zip = new ZipOutputStream(output)) {
            for (File file : reportFiles(directory(context))) {
                addEntry(zip, "crashes/" + file.getName(), redact(read(file)));
            }
            addEntry(zip, "settings.json", redact(settings.toString(2)));
        }
    }

    private static void addEntry(ZipOutputStream zip, String name, String contents) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(contents.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static File directory(Context context) {
        return new File(context.getFilesDir(), "crashes");
    }

    private static SharedPreferences state(Context context) {
        return context.getSharedPreferences("crash-reports", Context.MODE_PRIVATE);
    }

    private static File[] reportFiles(File directory) {
        File[] files = directory.listFiles(file -> file.isFile() && REPORT_NAME.matcher(file.getName()).matches());
        if (files == null) return new File[0];
        Arrays.sort(files, Comparator.comparingLong(File::lastModified).thenComparing(File::getName).reversed());
        return files;
    }

    private static Record summary(Context context, File file) {
        try (BufferedReader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            String line = reader.readLine();
            if (line == null || !line.startsWith(EXCEPTION)) return null;
            String id = file.getName();
            long at = file.lastModified();
            boolean unread = !(id + ":" + at).equals(state(context).getString(SEEN, ""));
            return new Record(id, at, redact(line.substring(EXCEPTION.length())), unread);
        } catch (IOException failure) {
            return null;
        }
    }

    private static void ensureDirectory(File directory) throws IOException {
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Crash directory unavailable");
    }

    private static void prune(File directory) throws IOException {
        File[] files = reportFiles(directory);
        for (int i = MAX_REPORTS; i < files.length; i++) Files.deleteIfExists(files[i].toPath());
    }

    private static String firstLine(String text) {
        int end = text.indexOf('\n');
        return (end < 0 ? text : text.substring(0, end)).trim();
    }

    private static String read(File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    private static String redact(String text) {
        return UiTreeDigest.redact(text, true).text;
    }

    private static void write(File target, String report, long at) throws IOException {
        byte[] safe = redact(report).getBytes(StandardCharsets.UTF_8);
        AtomicFile file = new AtomicFile(target);
        FileOutputStream stream = file.startWrite();
        try {
            stream.write(safe);
            file.finishWrite(stream);
        } catch (IOException | RuntimeException failure) {
            file.failWrite(stream);
            throw failure;
        }
        target.setLastModified(at);
    }

    static final class Record {
        final String id;
        final long at;
        final String summary;
        final boolean unread;

        Record(String id, long at, String summary, boolean unread) {
            this.id = id;
            this.at = at;
            this.summary = summary;
            this.unread = unread;
        }
    }
}
