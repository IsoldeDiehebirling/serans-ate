package local.seransate;

import local.seransate.ScreenAnalysisDecision.Reason;

import android.content.ComponentName;
import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

final class ImageStructureContext {
    private static final int TIMEOUT_MS = 6_000;
    private static final int MAX_CHARS = 3_000;

    final String summary;
    final Reason fallback;
    final ComponentName page;
    private final String imageHeader;
    private final int lines;

    private ImageStructureContext(String summary, Reason fallback, String imageHeader, int lines,
            ComponentName page) {
        this.summary = summary;
        this.fallback = fallback;
        this.imageHeader = imageHeader;
        this.lines = lines;
        this.page = page;
    }

    static ImageStructureContext absent(Reason reason) {
        return new ImageStructureContext("", reason, "", 0, null);
    }

    static ImageStructureContext read(Context context, boolean enabled,
            AnalysisProvider.RequestScope request) throws IOException {
        request.check();
        if (!enabled) return absent(Reason.DISABLED);

        FutureTask<ImageStructureContext> task = new FutureTask<>(() -> {
            UiTreeReader.Result tree = UiTreeReader.read(context);
            return summarize(context, tree.rows, UiTreeWindow.redactionEnabled(context), tree.page());
        });
        long deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS;
        new Thread(task, "image-structure").start();
        try {
            while (true) {
                request.check();
                long remaining = deadline - SystemClock.elapsedRealtime();
                if (remaining <= 0) return absent(Reason.TIMEOUT);
                try {
                    return task.get(Math.min(remaining, 100), TimeUnit.MILLISECONDS);
                } catch (TimeoutException waiting) {
                    // Check request cancellation before the next wait.
                }
            }
        } catch (ExecutionException error) {
            Throwable cause = error.getCause();
            if (cause instanceof UiTreeReader.EmptyTree) return absent(Reason.EMPTY);
            return absent(Reason.READ_FAILED);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            request.check();
            throw new IOException(error);
        } finally {
            task.cancel(true);
        }
    }

    static ImageStructureContext summarize(Context context, List<String> rows, boolean redact) {
        return summarize(context, rows, redact, null);
    }

    private static ImageStructureContext summarize(Context context, List<String> rows, boolean redact,
            ComponentName page) {
        StringBuilder summary = new StringBuilder();
        int lines = 0;
        for (String row : rows) {
            if (row.trim().isEmpty()) continue;
            String safe = UiTreeDigest.redact(row, redact).text;
            if (summary.length() + (lines == 0 ? 0 : 1) + safe.length() > MAX_CHARS) {
                String notice = context.getString(R.string.analysis_structure_truncated);
                while (lines > 0 && summary.length() + 1 + notice.length() > MAX_CHARS) {
                    summary.setLength(Math.max(0, summary.lastIndexOf("\n")));
                    lines--;
                }
                if (lines > 0) summary.append('\n');
                summary.append(notice);
                break;
            }
            if (lines > 0) summary.append('\n');
            summary.append(safe);
            lines++;
        }
        if (lines == 0) return new ImageStructureContext("", Reason.EMPTY, "", 0, page);
        return new ImageStructureContext(summary.toString(), Reason.NONE,
                context.getString(R.string.analysis_structure_source), lines, page);
    }

    boolean available() {
        return !summary.isEmpty();
    }

    String imageText() {
        return available() ? imageHeader + "\n" + summary : "";
    }

    void logRequest(ScreenAnalysisDecision input) {
        Log.i("SeransVision", "request source=" + input.source + " structure=" + available()
                + " lines=" + lines + " chars=" + summary.length() + " image=" + input.imageStatus()
                + " reason=" + input.reason().key());
    }
}
