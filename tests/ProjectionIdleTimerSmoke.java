package local.seransate;

public final class ProjectionIdleTimerSmoke {
    public static void main(String[] args) {
        Fixture release = new Fixture();
        release.timer.update(true);
        release.advance(29_999);
        require(release.expirations == 0, "Do not release before the idle threshold");
        release.advance(1);
        release.advance(90_000);
        require(release.expirations == 1, "Release exactly once at 30 seconds");

        Fixture ongoing = new Fixture();
        ongoing.timer.update(true);
        ongoing.advance(29_999);
        ongoing.busy = true;
        ongoing.timer.update(true);
        ongoing.advance(90_000);
        require(ongoing.expirations == 0, "Keep an active capture or analysis lease");
        ongoing.busy = false;
        ongoing.timer.update(true);
        ongoing.advance(29_999);
        require(ongoing.expirations == 0, "Restart timer when the last lease ends");
        ongoing.advance(1);
        require(ongoing.expirations == 1, "Release after the new full idle period");

        Fixture revoke = new Fixture();
        revoke.timer.update(true);
        revoke.advance(20_000);
        revoke.timer.update(false);
        revoke.advance(90_000);
        require(revoke.expirations == 0, "Revocation cancels the pending timeout");

        Fixture race = new Fixture();
        race.timer.update(true);
        race.busy = true;
        race.advance(30_000);
        require(race.expirations == 0, "Recheck work at the time of the callback");
        race.busy = false;
        race.timer.update(true);
        race.advance(30_000);
        require(race.expirations == 1, "An idle period can start after the rejected callback");
        System.out.println("ProjectionIdleTimer: 8 assertions passed.");
    }

    private static void require(boolean predicate, String description) {
        if (!predicate) throw new AssertionError(description);
    }

    private static final class Fixture {
        long time;
        long due;
        int expirations;
        boolean busy;
        Runnable scheduled;
        final ProjectionIdleTimer timer = new ProjectionIdleTimer(this::schedule, this::cancel,
                () -> busy, () -> expirations++);

        void schedule(Runnable action, long delay) {
            scheduled = action;
            due = time + delay;
        }

        void cancel(Runnable action) {
            if (scheduled == action) scheduled = null;
        }

        void advance(long delta) {
            long target = time + delta;
            if (scheduled != null && due <= target) {
                time = due;
                Runnable action = scheduled;
                scheduled = null;
                action.run();
            }
            time = target;
        }
    }
}
