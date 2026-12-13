package local.seransate;

final class CaptureFrameVisibility {
    private static final int BLACK_CHANNEL_LIMIT = 12;

    private CaptureFrameVisibility() {}

    static boolean mostlyBlack(int[] pixels) {
        return mostlyBlack(pixels, BLACK_CHANNEL_LIMIT);
    }

    static boolean mostlyBlack(int[] pixels, int channelLimit) {
        int black = 0;
        for (int color : pixels) {
            if (((color >> 16) & 0xff) <= channelLimit
                    && ((color >> 8) & 0xff) <= channelLimit
                    && (color & 0xff) <= channelLimit) {
                black++;
            }
        }
        return black * 3L > pixels.length * 2L;
    }

    static boolean nearUniformBlack(int[] pixels) {
        // A color covering more than 99% of the sample must be its majority color.
        int color = 0;
        int balance = 0;
        for (int pixel : pixels) {
            int rgb = pixel & 0xffffff;
            if (balance == 0) color = rgb;
            balance += rgb == color ? 1 : -1;
        }
        int luminance = 299 * (color >> 16) + 587 * ((color >> 8) & 0xff) + 114 * (color & 0xff);
        if (luminance >= 8_000) return false;

        int matching = 0;
        for (int pixel : pixels) {
            if ((pixel & 0xffffff) == color) matching++;
        }
        return matching * 100L > pixels.length * 99L;
    }
}
