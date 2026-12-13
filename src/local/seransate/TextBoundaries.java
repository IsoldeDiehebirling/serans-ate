package local.seransate;

final class TextBoundaries {
    private TextBoundaries() {}

    static String prefix(String text, int limit) {
        int end = Math.min(text.length(), limit);
        if (splitsPair(text, end)) {
            end--;
        }
        return text.substring(0, end);
    }

    static String suffix(CharSequence text, int limit) {
        int start = Math.max(0, text.length() - limit);
        if (splitsPair(text, start)) {
            start++;
        }
        return text.subSequence(start, text.length()).toString();
    }

    private static boolean splitsPair(CharSequence text, int index) {
        return index > 0 && index < text.length()
                && Character.isHighSurrogate(text.charAt(index - 1))
                && Character.isLowSurrogate(text.charAt(index));
    }
}
