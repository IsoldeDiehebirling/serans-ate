package local.seransate;

public final class NativeLogicSmoke {
    public static void main(String[] args) {
        int black = 0xff000000;
        int dark = 0xff191919;
        int content = 0xff386080;
        verify(!CaptureFrameVisibility.mostlyBlack(new int[]{black, black, content}), "Exactly two thirds passes");
        verify(CaptureFrameVisibility.mostlyBlack(new int[]{black, black, black, content}), "Over two thirds is held locally");
        verify(!CaptureFrameVisibility.mostlyBlack(new int[]{dark, dark, dark}), "Dark uniform image passes");
        verify(!CaptureFrameVisibility.mostlyBlack(new int[]{0xff100000, 0xff001000, 0xff000010}), "Colored pixels pass");
        verify(!CaptureFrameVisibility.mostlyBlack(new int[0]), "Empty array has no black coverage");

        String sentence = "a\uD83D\uDE80b";
        verify(TextBoundaries.prefix(sentence, 2).equals("a"), "Prefix respects a surrogate pair");
        verify(TextBoundaries.prefix(sentence, 3).equals("a\uD83D\uDE80"), "Prefix includes a complete pair");
        verify(TextBoundaries.suffix(sentence, 2).equals("b"), "Suffix respects a surrogate pair");
        verify(TextBoundaries.suffix(sentence, 3).equals("\uD83D\uDE80b"), "Suffix includes a complete pair");
        verify(TextBoundaries.prefix(sentence, 0).isEmpty(), "Empty prefix");
        verify(TextBoundaries.suffix(sentence, 0).isEmpty(), "Empty suffix");
    }

    private static void verify(boolean result, String label) {
        if (!result) {
            throw new AssertionError(label);
        }
    }
}
