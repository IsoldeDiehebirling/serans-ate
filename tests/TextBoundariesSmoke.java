package local.seransate;

public final class TextBoundariesSmoke {
    private static final String ROCKET = "\uD83D\uDE80";
    private static final String CJK_SUPPLEMENT = "\uD840\uDC0B";
    private static final String FLAG = "\uD83C\uDDE8\uD83C\uDDF3";
    private static final String ZWJ_EMOJI = "\uD83D\uDC69\u200D\uD83D\uDCBB";
    private static final int[] REAL_LIMITS = {40, 240, 2300, 2400, 3000};
    private static int assertions;

    public static void main(String[] args) {
        String[] samples = {
            "", "abc", "\u4F60\u597D", "e\u0301", ROCKET, CJK_SUPPLEMENT, FLAG, ZWJ_EMOJI,
            ROCKET + "b", "a" + ROCKET, "a" + ROCKET + "b", ROCKET + CJK_SUPPLEMENT,
            "\u4F60" + ZWJ_EMOJI + FLAG + "a\r\n" + CJK_SUPPLEMENT + "e\u0301",
        };
        for (int index = 0; index < samples.length; index++) {
            String sample = samples[index];
            for (int limit = 0; limit <= sample.length() + 2; limit++) {
                compareWithReference("sample " + index, sample, limit);
            }
            compareWithReference("sample " + index, sample, Integer.MAX_VALUE);
        }

        for (int limit : REAL_LIMITS) {
            String body = asciiPadding(limit - 1);
            equal(body, TextBoundaries.prefix(body + ROCKET + "b", limit),
                    "prefix at workflow limit " + limit);
            equal(body, TextBoundaries.suffix(new StringBuilder("a" + ROCKET + body), limit),
                    "suffix at workflow limit " + limit);
            equal(body + ROCKET, TextBoundaries.prefix(body + ROCKET + "b", limit + 1),
                    "prefix keeps the whole pair at " + (limit + 1));
            equal(ROCKET + body, TextBoundaries.suffix("a" + ROCKET + body, limit + 1),
                    "suffix keeps the whole pair at " + (limit + 1));
        }
        System.out.println("TextBoundaries: " + assertions + " assertions passed.");
    }

    private static void compareWithReference(String label, String text, int limit) {
        int[] points = text.codePoints().toArray();
        int prefixEnd = 0;
        int prefixUnits = 0;
        while (prefixEnd < points.length) {
            int units = Character.charCount(points[prefixEnd]);
            if (units > limit - prefixUnits) break;
            prefixUnits += units;
            prefixEnd++;
        }
        int suffixStart = points.length;
        int suffixUnits = 0;
        while (suffixStart > 0) {
            int units = Character.charCount(points[suffixStart - 1]);
            if (units > limit - suffixUnits) break;
            suffixUnits += units;
            suffixStart--;
        }

        String prefix = new String(points, 0, prefixEnd);
        String suffix = new String(points, suffixStart, points.length - suffixStart);
        String context = label + " at limit " + limit;
        equal(prefix, TextBoundaries.prefix(text, limit), context + " prefix");
        equal(suffix, TextBoundaries.suffix(text, limit), context + " suffix");
        equal(suffix, TextBoundaries.suffix(new StringBuilder(text), limit), context + " builder suffix");
    }

    private static String asciiPadding(int length) {
        StringBuilder padding = new StringBuilder(length);
        for (int index = 0; index < length; index++) {
            padding.append('x');
        }
        return padding.toString();
    }

    private static void equal(String expected, String actual, String label) {
        if (!expected.equals(actual)) {
            throw new AssertionError(label + " expected " + expected.length()
                    + " UTF-16 units, got " + actual.length() + " or different text");
        }
        assertions++;
    }
}
