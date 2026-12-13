package local.seransate;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;

import java.io.IOException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Coordinates playback caption requests for the current screen-sharing session. */
final class LiveCaptions {
    private static final int CHUNK_SECONDS = 3;
    private static final int MAX_TEXT = 8000;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService MODEL = Executors.newSingleThreadExecutor();
    private static final ExecutorService STORAGE = Executors.newSingleThreadExecutor();

    static final class Snapshot {
        final boolean active;
        final String text;
        final String preview;
        final String error;

        Snapshot(boolean active, String text, String error) {
            this.active = active;
            this.text = text;
            this.preview = TextBoundaries.suffix(text, 3000).trim();
            this.error = error;
        }
    }

    private final CopyOnWriteArrayList<Runnable> listeners = new CopyOnWriteArrayList<>();
    private volatile Snapshot snapshot = new Snapshot(false, "", "");
    private Run current;

    Snapshot snapshot() { return snapshot; }

    void addListener(Runnable listener) { listeners.addIfAbsent(listener); }

    void removeListener(Runnable listener) { listeners.remove(listener); }

    boolean start(Context context, AnalysisProvider.Profile profile, boolean windowBound) {
        if (current != null || !ScreenCaptureService.isActive()) return false;
        Run run = new Run(context.getApplicationContext(), profile, windowBound);
        current = run;
        ScreenCaptureService.startSubtitles(context, CHUNK_SECONDS, run);
        publish(new Snapshot(true, "", ""));
        return true;
    }

    void stop() {
        stop(current, "");
    }

    void stopForWindow() {
        if (current != null && current.windowBound) stop(current, "");
    }

    private void stop(Run run, String error) {
        if (run == null || current != run) return;
        current = null;
        run.queued = null;
        run.request.cancel();
        ScreenCaptureService.stopSubtitles();
        publish(new Snapshot(false, snapshot.text, error == null ? "" : error));
    }

    private void publish(Snapshot next) {
        snapshot = next;
        for (Runnable listener : listeners) listener.run();
    }

    private final class Run implements ScreenCaptureService.SubtitleCallback {
        final AnalysisProvider.RequestScope request = new AnalysisProvider.RequestScope();
        final Context application;
        final AnalysisProvider.Profile profile;
        final boolean windowBound;
        boolean requesting;
        byte[] queued;

        Run(Context application, AnalysisProvider.Profile profile, boolean windowBound) {
            this.application = application;
            this.profile = profile;
            this.windowBound = windowBound;
        }

        @Override public void onChunk(byte[] wav) {
            if (current != this || !ScreenCaptureService.isActive()) return;
            if (requesting) {
                queued = wav;
                return;
            }
            requesting = true;
            String previous = TextBoundaries.suffix(snapshot.text, 240).trim();
            MODEL.execute(() -> {
                if (request.isCancelled()) return;
                try {
                    AnalysisProvider.AnalysisResult result =
                            AnalysisProvider.transcribeChunkResult(profile, wav, previous, request);
                    MAIN.post(() -> receive(result));
                } catch (IOException error) {
                    MAIN.post(() -> onError(LocalizedFailure.message(application, error)));
                } catch (RuntimeException error) {
                    Log.w("SeransCaptions", "Caption request stopped unexpectedly");
                    MAIN.post(() -> onError(application.getString(R.string.analysis_job_unavailable)));
                }
            });
        }

        private void receive(AnalysisProvider.AnalysisResult result) {
            String line = "";
            if (current == this && ScreenCaptureService.isActive()
                    && (!windowBound || Settings.canDrawOverlays(application)) && !SubtitleStore.isBlank(result.answer)) {
                line = result.answer.trim().replace('\n', ' ');
                String text = snapshot.text.isEmpty() ? line : snapshot.text + "\n" + line;
                publish(new Snapshot(true, TextBoundaries.suffix(text, MAX_TEXT), ""));
            }
            save(result, line);
            if (current != this) return;
            requesting = false;
            byte[] next = queued;
            queued = null;
            if (next != null) onChunk(next);
        }

        private void save(AnalysisProvider.AnalysisResult result, String line) {
            long time = System.currentTimeMillis();
            STORAGE.execute(() -> {
                try {
                    AnalysisHistory.get(application).recordUsageOnly(time, profile, result);
                } catch (RuntimeException failure) {
                    Log.w("SeransCaptions", "Unable to record caption usage");
                }
                if (!line.isEmpty()) {
                    try {
                        SubtitleStore.append(application, time, line);
                    } catch (RuntimeException failure) {
                        Log.w("SeransCaptions", "Unable to store caption text");
                    }
                }
                MAIN.post(OverlayService::announceAnalysisHistoryChanged);
            });
        }

        @Override public void onError(String message) {
            stop(this, message == null ? application.getString(R.string.analysis_job_unavailable) : message);
        }
    }
}
