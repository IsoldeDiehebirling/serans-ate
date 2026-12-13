package local.seransate;

/** Main-thread gate for one start and one completion or cancellation. */
final class CompletionGate {
    private enum State { NEW, STARTED, TERMINAL }
    private State state = State.NEW;

    boolean start() {
        if (state != State.NEW) return false;
        state = State.STARTED;
        return true;
    }

    boolean finish() {
        if (state != State.STARTED) return false;
        state = State.TERMINAL;
        return true;
    }
}
