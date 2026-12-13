package local.seransate;

final class EntranceGesture {
    static final long LONG_PRESS_MS = 500;
    static final long FAST_SWIPE_MS = 250;

    enum Move { WAIT, DRAG, ANALYZE, IGNORE }
    enum Release { TAP, DRAG, MENU, IGNORE }
    private enum Phase { IDLE, TRACKING, DRAGGING, HELD }

    private final float slop;
    private final float swipeDistance;
    private Phase phase = Phase.IDLE;
    private boolean movedAwayFromUp;

    EntranceGesture(float slop, float swipeDistance) {
        this.slop = slop;
        this.swipeDistance = swipeDistance;
    }

    void start() {
        phase = Phase.TRACKING;
        movedAwayFromUp = false;
    }

    Move move(float dx, float dy, long elapsed) {
        if (phase != Phase.TRACKING && phase != Phase.DRAGGING) return Move.IGNORE;
        if (phase == Phase.TRACKING && Math.hypot(dx, dy) <= slop) return Move.WAIT;
        phase = Phase.DRAGGING;
        movedAwayFromUp |= dy > slop || Math.abs(dx) > Math.max(slop, Math.abs(dy) / 2);
        if (!movedAwayFromUp && -dy >= swipeDistance && elapsed <= FAST_SWIPE_MS) {
            phase = Phase.IDLE;
            return Move.ANALYZE;
        }
        return Move.DRAG;
    }

    boolean hold() {
        if (phase != Phase.TRACKING) return false;
        phase = Phase.HELD;
        return true;
    }

    Release release(long elapsed) {
        Phase previous = phase;
        phase = Phase.IDLE;
        switch (previous) {
            case TRACKING: return elapsed < LONG_PRESS_MS ? Release.TAP : Release.MENU;
            case DRAGGING: return Release.DRAG;
            case HELD: return Release.MENU;
            default: return Release.IGNORE;
        }
    }

    void cancel() { phase = Phase.IDLE; }

    boolean dragging() { return phase == Phase.DRAGGING; }
}
