package local.seransate;

import java.util.concurrent.ThreadLocalRandom;

/** Gives just one foreground service permission to consume a projection consent result. */
final class ProjectionRequestGate {
    enum Phase { IDLE, STARTING, ACTIVE, STOPPING }

    private Phase phase = Phase.IDLE;
    private long nextId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE / 2);
    private long requestId;
    private boolean claimed;

    synchronized long reserve() {
        if (phase != Phase.IDLE) return 0;
        requestId = ++nextId;
        phase = Phase.STARTING;
        return requestId;
    }

    synchronized boolean claim(long id) {
        if (id != requestId || phase != Phase.STARTING || claimed) return false;
        claimed = true;
        return true;
    }

    synchronized boolean isStarting(long id) {
        return id == requestId && phase == Phase.STARTING && claimed;
    }

    synchronized boolean activate(long id) {
        if (!isStarting(id)) return false;
        phase = Phase.ACTIVE;
        return true;
    }

    synchronized long beginStop() {
        if (phase == Phase.IDLE) return 0;
        phase = Phase.STOPPING;
        return requestId;
    }

    synchronized void beginStop(long id) {
        if (id == requestId && phase != Phase.IDLE) phase = Phase.STOPPING;
    }

    synchronized boolean discardUnclaimed(long id) {
        if (id != requestId || claimed || phase == Phase.IDLE) return false;
        clear();
        return true;
    }

    synchronized boolean finishCleanup(long id) {
        if (id != requestId || !claimed || phase != Phase.STOPPING) return false;
        clear();
        return true;
    }

    synchronized Phase phase() { return phase; }

    synchronized boolean isTransitioning() {
        return phase == Phase.STARTING || phase == Phase.STOPPING;
    }

    private void clear() {
        phase = Phase.IDLE;
        requestId = 0;
        claimed = false;
    }
}
