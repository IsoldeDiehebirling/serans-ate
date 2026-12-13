package local.seransate;

import android.content.Context;
import android.os.Handler;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Host checks of the job's real main-thread terminal delivery and asynchronous storage. */
public final class AnalysisJobSmoke {
    private final Context application = new Context();
    private final AnalysisProvider.Profile profile = new AnalysisProvider.Profile();
    private int assertions;

    public static void main(String[] args) {
        // The production job owns process-lifetime executors. Exit after the host assertions.
        int exitCode = 0;
        try {
            AnalysisJobSmoke suite = new AnalysisJobSmoke();
            suite.run();
            System.out.println("AnalysisJob and CompletionGate: " + suite.assertions + " assertions passed.");
        } catch (Throwable failure) {
            failure.printStackTrace();
            exitCode = 1;
        }
        System.exit(exitCode);
    }

    private void run() throws Exception {
        CompletionGate gate = new CompletionGate();
        check(!gate.finish(), "NEW gate rejects terminal delivery");
        check(gate.start(), "NEW gate starts");
        check(!gate.start(), "STARTED gate rejects duplicate submission");
        check(gate.finish(), "STARTED gate delivers once");
        check(!gate.finish() && !gate.start(), "TERMINAL gate cannot reopen");

        RecordingOwner first = new RecordingOwner(true);
        AnalysisJob firstJob = submit(first, () -> result(" first ", "success"));
        Runnable completion = Handler.takeDelivery();
        check(first.completed == 0, "Worker completion waits for main-loop delivery");
        try {
            firstJob.start(() -> result("duplicate", "unexpected"), first);
            throw new AssertionError("Duplicate start was accepted");
        } catch (IllegalStateException expected) {
            assertions++;
        }
        completion.run();
        completion.run();
        firstJob.cancel();
        Handler.takeDelivery().run();
        check(first.completed == 1 && first.failed == 0, "First terminal callback wins");
        check(!firstJob.request.isCancelled(), "Cancellation after terminal delivery does not cancel");
        check(firstJob.request.progress == null, "Success clears the progress listener");

        RecordingOwner queuedCancel = new RecordingOwner(true);
        AnalysisJob queuedJob = submit(queuedCancel, () -> result("queued cancellation", "unexpected"));
        Runnable queuedDelivery = Handler.takeDelivery();
        queuedJob.cancel();
        queuedJob.cancel();
        queuedDelivery.run();
        check(queuedJob.request.cancelCalls == 1, "Duplicate cancellation only cancels transport once");
        check(queuedJob.request.progress == null, "Cancellation clears the progress listener");
        check(queuedCancel.completed == 0 && queuedCancel.failed == 0,
                "Cancellation wins over a result already queued to the main loop");

        CountDownLatch workerEntered = new CountDownLatch(1);
        CountDownLatch allowWorkerReturn = new CountDownLatch(1);
        RecordingOwner runningCancel = new RecordingOwner(true);
        AnalysisJob runningJob = submit(runningCancel, () -> {
            workerEntered.countDown();
            await(allowWorkerReturn, "Release running model request");
            return result("running cancellation", "unexpected");
        });
        await(workerEntered, "Wait for model request to enter");
        runningJob.cancel();
        allowWorkerReturn.countDown();
        Handler.takeDelivery().run();
        check(runningCancel.completed == 0 && runningCancel.failed == 0,
                "Cancellation wins over a still-running result");

        RecordingOwner failure = new RecordingOwner(true);
        submit(failure, () -> { throw new IOException("connection lost"); });
        Handler.takeDelivery().run();
        check(failure.completed == 0 && failure.failed == 1 && "connection lost".equals(failure.message),
                "Provider I/O failure is delivered once with its message");

        RecordingOwner unexpected = new RecordingOwner(true);
        submit(unexpected, () -> { throw new IllegalStateException("private fixture error"); });
        Handler.takeDelivery().run();
        check(unexpected.failed == 1 && "request unavailable".equals(unexpected.message),
                "Runtime failures use the public fallback message");

        RecordingOwner rejects = new RecordingOwner(false);
        submit(rejects, () -> result("owner rejected", "discard"));
        Handler.takeDelivery().run();
        check(rejects.completed == 1, "Owner receives and can reject completion");

        RecordingOwner empty = new RecordingOwner(true);
        submit(empty, () -> result("empty", "  "));
        Handler.takeDelivery().run();
        check(empty.completed == 1, "Blank answer receives completion");

        // The last accepted answer provides a FIFO barrier for any prior history submission.
        RecordingOwner last = new RecordingOwner(true);
        submit(last, () -> result(" barrier ", "success"));
        Handler.takeDelivery().run();
        Handler.takeDelivery().run();
        check(last.completed == 1, "The next independent job can complete");
        check(AnalysisHistory.questions.equals(Arrays.asList("first", "barrier")),
                "Only accepted nonempty answers append once, with trimmed questions");
        check(OverlayService.historyUpdates == 2, "Each persisted answer posts exactly one history refresh");
    }

    private AnalysisJob submit(RecordingOwner owner, AnalysisJob.Work work) {
        AnalysisProvider.RequestScope request = new AnalysisProvider.RequestScope();
        request.setProgress(ignored -> {});
        AnalysisJob job = new AnalysisJob(application, request, AnalysisHistory.Source.QUESTION, profile);
        job.start(work, owner);
        return job;
    }

    private static AnalysisProvider.AnalysisResult result(String question, String answer) {
        return new AnalysisProvider.AnalysisResult(question, answer);
    }

    private static void await(CountDownLatch operation, String description) {
        try {
            if (!operation.await(5, TimeUnit.SECONDS)) throw new AssertionError(description);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(description, interrupted);
        }
    }

    private void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
        assertions++;
    }

    private static final class RecordingOwner implements AnalysisJob.Owner {
        private final boolean accept;
        private int completed;
        private int failed;
        private String message;

        RecordingOwner(boolean accept) { this.accept = accept; }

        @Override public boolean completed(AnalysisJob job, AnalysisProvider.AnalysisResult result) {
            completed++;
            return accept;
        }

        @Override public void failed(AnalysisJob job, String message) {
            failed++;
            this.message = message;
        }
    }
}

final class AnalysisProvider {
    static final class Profile {}

    static final class RequestScope {
        volatile Consumer<String> progress;
        volatile int cancelCalls;

        void setProgress(Consumer<String> listener) { progress = listener; }
        boolean isCancelled() { return cancelCalls > 0; }
        void cancel() { cancelCalls++; }
    }

    static final class AnalysisResult {
        final String question;
        final String answer;

        AnalysisResult(String question, String answer) {
            this.question = question;
            this.answer = answer;
        }
    }
}

final class AnalysisHistory {
    enum Source { QUESTION }

    static final List<String> questions = new CopyOnWriteArrayList<>();

    static AnalysisHistory get(Context application) { return new AnalysisHistory(); }

    void append(long time, Source source, String question, AnalysisProvider.Profile profile,
            AnalysisProvider.AnalysisResult result, AnalysisProvider.RequestScope request) {
        questions.add(question);
    }
}

final class OverlayService {
    static int historyUpdates;

    static void announceAnalysisHistoryChanged() { historyUpdates++; }
}

final class R {
    static final class string {
        static final int analysis_job_unavailable = 1;
    }
}
