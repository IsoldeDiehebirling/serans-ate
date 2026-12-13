package local.seransate;

import android.content.Context;
import android.os.Handler;
import android.provider.Settings;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Checks the real caption coordinator with a manually driven projection and provider. */
public final class LiveCaptionsSmoke {
    private final Context application = new Context();
    private final AnalysisProvider.Profile profile = new AnalysisProvider.Profile();
    private final LiveCaptions captions = new LiveCaptions();
    private int assertions;
    private int updates;

    public static void main(String[] args) {
        int exitCode = 0;
        try {
            LiveCaptionsSmoke suite = new LiveCaptionsSmoke();
            suite.run();
            System.out.println("LiveCaptions: " + suite.assertions + " assertions passed.");
        } catch (Throwable failure) {
            failure.printStackTrace();
            exitCode = 1;
        }
        System.exit(exitCode);
    }

    private void run() throws Exception {
        Runnable observer = () -> updates++;
        captions.addListener(observer);
        check(!captions.start(application, profile, false), "Projection is required");
        check(!captions.snapshot().active && updates == 0, "Rejected start publishes no state");
        ScreenCaptureService.projection = true;
        check(captions.start(application, profile, false), "App-page session starts");
        ScreenCaptureService.SubtitleCallback original = ScreenCaptureService.receiver;
        check(captions.snapshot().active && updates == 1 && ScreenCaptureService.starts == 1,
                "Start publishes one active session");
        check(!captions.start(application, profile, true) && ScreenCaptureService.receiver == original,
                "Second start cannot replace the current session");
        captions.stopForWindow();
        check(captions.snapshot().active && ScreenCaptureService.stops == 0,
                "Closing a window preserves app-page captions");

        original.onChunk(new byte[]{1});
        AnalysisProvider.Call first = call(1, "");
        original.onChunk(new byte[]{2});
        original.onChunk(new byte[]{3});
        first.reply.complete(" first\nline ");
        Handler.takeDelivery().run();
        AnalysisProvider.Call recent = call(3, "first line");
        Handler.takeDelivery().run();
        check("first line".equals(captions.snapshot().text) && "first line".equals(captions.snapshot().preview),
                "A completed nonblank chunk updates the bounded transcript and preview");
        check(SubtitleStore.lines.equals(Arrays.asList("first line")), "One nonblank line is stored");
        recent.reply.complete("   ");
        deliverReplyAndStorage();
        check("first line".equals(captions.snapshot().text) && SubtitleStore.lines.size() == 1,
                "A blank reply leaves the transcript and subtitle store intact");
        check(AnalysisHistory.answers.equals(Arrays.asList(" first\nline ", "   ")),
                "Both successful responses contribute one usage record, including the blank response");

        original.onChunk(new byte[]{4});
        AnalysisProvider.Call late = call(4, "first line");
        original.onChunk(new byte[]{5});
        captions.stop();
        captions.stop();
        check(!captions.snapshot().active && ScreenCaptureService.stops == 1 && late.scope.isCancelled(),
                "Stopping cancels the transport once");
        check("first line".equals(captions.snapshot().text), "Stopping keeps the finished transcript");
        check(captions.start(application, profile, true), "Window-bound session can restart");
        ScreenCaptureService.SubtitleCallback replacement = ScreenCaptureService.receiver;
        original.onError("stale error");
        original.onChunk(new byte[]{6});
        late.reply.complete("late result");
        deliverReplyAndStorage();
        check(captions.snapshot().active && captions.snapshot().text.isEmpty() && captions.snapshot().error.isEmpty(),
                "Old error, audio and returned result cannot change the replacement session");
        check(AnalysisHistory.answers.equals(Arrays.asList(" first\nline ", "   ", "late result"))
                        && SubtitleStore.lines.equals(Arrays.asList("first line")),
                "A response already returned is accounted for once and never becomes stale transcript text");

        replacement.onChunk(new byte[]{7});
        AnalysisProvider.Call window = call(7, "");
        Settings.overlayAllowed = false;
        window.reply.complete("permission already lost");
        deliverReplyAndStorage();
        check(captions.snapshot().text.isEmpty() && SubtitleStore.lines.size() == 1,
                "Permission loss before completion prevents window subtitle delivery and storage");
        captions.stopForWindow();
        check(!captions.snapshot().active && ScreenCaptureService.stops == 2 && window.scope.isCancelled(),
                "Window-bound captions stop and cancel when their owner closes");
        check(AnalysisHistory.answers.size() == 4 && OverlayService.historyRefreshes == 4,
                "Each returned response has one usage write and one refresh");

        int priorUpdates = updates;
        captions.removeListener(observer);
        Settings.overlayAllowed = true;
        check(captions.start(application, profile, false), "Detached observers do not prevent a future session");
        ScreenCaptureService.receiver.onError("projection stopped");
        check(!captions.snapshot().active && "projection stopped".equals(captions.snapshot().error)
                        && updates == priorUpdates,
                "Current capture error stops captions even without observers");
    }

    private AnalysisProvider.Call call(int index, String context) throws InterruptedException {
        AnalysisProvider.Call call = AnalysisProvider.calls.poll(5, TimeUnit.SECONDS);
        check(call != null && call.index == index && call.context.equals(context),
                "Expected provider call " + index + " with its current context");
        return call;
    }

    private static void deliverReplyAndStorage() throws InterruptedException {
        Handler.takeDelivery().run();
        Handler.takeDelivery().run();
    }

    private void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        assertions++;
    }
}

final class ScreenCaptureService {
    interface SubtitleCallback {
        void onChunk(byte[] audio);
        void onError(String message);
    }

    static boolean projection;
    static int starts;
    static int stops;
    static SubtitleCallback receiver;

    static boolean isActive() { return projection; }

    static void startSubtitles(Context context, int seconds, SubtitleCallback callback) {
        if (seconds != 3) throw new AssertionError("Unexpected audio window");
        starts++;
        receiver = callback;
    }

    static void stopSubtitles() {
        stops++;
        receiver = null;
    }
}

final class AnalysisProvider {
    static final LinkedBlockingQueue<Call> calls = new LinkedBlockingQueue<>();

    static final class Profile {}

    static final class AnalysisResult {
        final String answer;
        AnalysisResult(String answer) { this.answer = answer; }
    }

    static final class RequestScope {
        private volatile boolean cancelled;
        boolean isCancelled() { return cancelled; }
        void cancel() { cancelled = true; }
    }

    static final class Call {
        final int index;
        final String context;
        final RequestScope scope;
        final CompletableFuture<String> reply = new CompletableFuture<>();

        Call(int index, String context, RequestScope scope) {
            this.index = index;
            this.context = context;
            this.scope = scope;
        }
    }

    static AnalysisResult transcribeChunkResult(Profile profile, byte[] wav, String context, RequestScope scope)
            throws IOException {
        Call call = new Call(wav[0], context, scope);
        calls.add(call);
        try {
            return new AnalysisResult(call.reply.get(5, TimeUnit.SECONDS));
        } catch (ExecutionException | TimeoutException failure) {
            throw new IOException(failure);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IOException(failure);
        }
    }
}

final class AnalysisHistory {
    private static final AnalysisHistory HISTORY = new AnalysisHistory();
    static final List<String> answers = new CopyOnWriteArrayList<>();

    static AnalysisHistory get(Context application) { return HISTORY; }

    void recordUsageOnly(long time, AnalysisProvider.Profile profile, AnalysisProvider.AnalysisResult result) {
        answers.add(result.answer);
    }
}

final class SubtitleStore {
    static final List<String> lines = new CopyOnWriteArrayList<>();
    static boolean isBlank(String text) { return text == null || text.trim().isEmpty(); }
    static void append(Context context, long time, String text) { lines.add(text); }
}

final class OverlayService {
    static int historyRefreshes;
    static void announceAnalysisHistoryChanged() { historyRefreshes++; }
}

final class R {
    static final class string {
        static final int analysis_job_unavailable = 1;
    }
}
