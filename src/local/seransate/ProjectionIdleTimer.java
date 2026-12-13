package local.seransate;

import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Worker-thread idle timeout for an already authorized MediaProjection session. */
final class ProjectionIdleTimer {
    static final long IDLE_MS = 30_000L;

    private final BiConsumer<Runnable, Long> schedule;
    private final Consumer<Runnable> cancel;
    private final BooleanSupplier busy;
    private final Runnable release;
    private final Runnable timeout = this::expire;
    private boolean active;

    ProjectionIdleTimer(BiConsumer<Runnable, Long> schedule, Consumer<Runnable> cancel,
            BooleanSupplier busy, Runnable release) {
        this.schedule = schedule;
        this.cancel = cancel;
        this.busy = busy;
        this.release = release;
    }

    void update(boolean active) {
        this.active = active;
        cancel.accept(timeout);
        if (active && !busy.getAsBoolean()) schedule.accept(timeout, IDLE_MS);
    }

    private void expire() {
        if (!active || busy.getAsBoolean()) return;
        active = false;
        release.run();
    }
}
