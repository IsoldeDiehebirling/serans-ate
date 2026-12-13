package local.seransate;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A submitted provider request, with one terminal delivery and one local history transaction. */
final class AnalysisJob {
    interface Work {
        AnalysisProvider.AnalysisResult run() throws IOException;
    }

    interface Owner {
        boolean completed(AnalysisJob job, AnalysisProvider.AnalysisResult result);
        void failed(AnalysisJob job, String message);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService REQUESTS = Executors.newSingleThreadExecutor();
    private static final ExecutorService HISTORY = Executors.newSingleThreadExecutor();

    final AnalysisProvider.RequestScope request;
    final AnalysisHistory.Source source;
    private final Context application;
    private final AnalysisProvider.Profile profile;
    private final CompletionGate terminal = new CompletionGate();
    private Owner owner;
    private long completedAt;

    AnalysisJob(Context context, AnalysisProvider.RequestScope request, AnalysisHistory.Source source,
            AnalysisProvider.Profile profile) {
        application = context.getApplicationContext();
        this.request = request;
        this.source = source;
        this.profile = profile;
    }

    void start(Work work, Owner receiver) {
        if (!terminal.start()) throw new IllegalStateException("Analysis already submitted");
        owner = receiver;
        REQUESTS.execute(() -> {
            if (request.isCancelled()) return;
            try {
                AnalysisProvider.AnalysisResult result = work.run();
                MAIN.post(() -> finish(current -> {
                    completedAt = System.currentTimeMillis();
                    if (current.completed(this, result) && result.answer != null && !result.answer.trim().isEmpty()) {
                        save(result);
                    }
                }));
            } catch (IOException error) {
                String message = LocalizedFailure.message(application, error);
                MAIN.post(() -> finish(current -> current.failed(this, message)));
            } catch (RuntimeException error) {
                Log.w("SeransAnalysisJob", "Model request stopped unexpectedly", error);
                String message = application.getString(R.string.analysis_job_unavailable);
                MAIN.post(() -> finish(current -> current.failed(this, message)));
            }
        });
    }

    void cancel() {
        if (terminal.finish()) {
            owner = null;
            request.setProgress(null);
            request.cancel();
        }
    }

    private void finish(java.util.function.Consumer<Owner> deliver) {
        if (!terminal.finish()) return;
        Owner receiver = owner;
        owner = null;
        request.setProgress(null);
        deliver.accept(receiver);
    }

    private void save(AnalysisProvider.AnalysisResult result) {
        long time = completedAt;
        String question = result.question == null ? "" : result.question.trim();
        HISTORY.execute(() -> {
            try {
                AnalysisHistory.get(application).append(time, source, question, profile, result, request);
            } catch (RuntimeException failure) {
                Log.w("SeransAnalysisJob", "Unable to store local analysis history");
            }
            MAIN.post(OverlayService::announceAnalysisHistoryChanged);
        });
    }

    long completedAt() {
        return completedAt;
    }
}
