package local.seransate;

/** Checks the exclusive touch paths without Android or timing sleeps. */
public final class EntranceGestureSmoke {
    private static int assertions;

    public static void main(String[] args) {
        EntranceGesture gesture = new EntranceGesture(8, 24);
        gesture.start();
        expect(EntranceGesture.Move.WAIT, gesture.move(6, -3, 70));
        expect(EntranceGesture.Release.TAP, gesture.release(499));

        gesture.start();
        expect(true, gesture.hold());
        expect(EntranceGesture.Move.IGNORE, gesture.move(0, -50, 530));
        expect(EntranceGesture.Release.MENU, gesture.release(720));

        gesture.start();
        expect(EntranceGesture.Move.DRAG, gesture.move(2, -9, 70));
        expect(EntranceGesture.Move.ANALYZE, gesture.move(3, -24, 200));
        expect(EntranceGesture.Move.IGNORE, gesture.move(3, -34, 220));
        expect(EntranceGesture.Release.IGNORE, gesture.release(225));

        gesture.start();
        expect(EntranceGesture.Move.DRAG, gesture.move(13, -1, 65));
        expect(EntranceGesture.Move.DRAG, gesture.move(2, -35, 200));
        expect(false, gesture.hold());
        expect(EntranceGesture.Release.DRAG, gesture.release(260));

        gesture.start();
        expect(EntranceGesture.Move.DRAG, gesture.move(0, -28, 251));
        expect(EntranceGesture.Release.DRAG, gesture.release(500));
        gesture.start();
        expect(EntranceGesture.Move.DRAG, gesture.move(0, 12, 85));
        expect(EntranceGesture.Move.DRAG, gesture.move(0, -30, 180));
        expect(EntranceGesture.Release.DRAG, gesture.release(220));

        gesture.start();
        expect(EntranceGesture.Move.DRAG, gesture.move(-22, -5, 40));
        expect(true, gesture.dragging());
        gesture.cancel();
        expect(false, gesture.dragging());
        expect(EntranceGesture.Move.IGNORE, gesture.move(0, -36, 200));
        expect(EntranceGesture.Release.IGNORE, gesture.release(220));

        gesture.start();
        expect(true, gesture.hold());
        expect(false, gesture.hold());
        gesture.cancel();
        expect(EntranceGesture.Release.IGNORE, gesture.release(600));

        gesture.start();
        expect(EntranceGesture.Release.MENU, gesture.release(500));
        expect(EntranceGesture.Release.IGNORE, gesture.release(501));

        gesture.start();
        expect(EntranceGesture.Move.ANALYZE, gesture.move(0, -24, 250));
        expect(EntranceGesture.Release.IGNORE, gesture.release(251));

        System.out.println("EntranceGesture: " + assertions + " assertions passed.");
    }

    private static void expect(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
        assertions++;
    }
}
