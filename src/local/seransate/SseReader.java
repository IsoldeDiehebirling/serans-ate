package local.seransate;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Reads UTF-8 SSE frames while bounding both the connection and each event. */
final class SseReader {
    private final InputStream input;
    private final int maxEventBytes;
    private final ByteArrayOutputStream line = new ByteArrayOutputStream();
    private int bytesRemaining;
    private boolean skipLineFeed;
    private boolean firstLine = true;

    SseReader(InputStream input, int maxStreamBytes, int maxEventBytes) {
        this.input = new BufferedInputStream(input);
        bytesRemaining = maxStreamBytes;
        this.maxEventBytes = maxEventBytes;
    }

    String nextData() throws IOException {
        StringBuilder data = new StringBuilder();
        int eventBytes = 0;
        while (readLine()) {
            boolean stripBom = firstLine;
            firstLine = false;
            if (line.size() == 0) {
                if (data.length() > 0) return data.substring(0, data.length() - 1);
                continue;
            }
            String field = new String(line.toByteArray(), StandardCharsets.UTF_8);
            if (stripBom && field.startsWith("\ufeff")) field = field.substring(1);
            if (!field.equals("data") && !field.startsWith("data:")) continue;
            eventBytes += line.size() + 1;
            if (eventBytes > maxEventBytes) throw new IOException("SSE event is too large");
            String value = field.equals("data") ? "" : field.substring(5);
            if (value.startsWith(" ")) value = value.substring(1);
            data.append(value).append('\n');
        }
        // SSE events need a blank line terminator. Never consume a broken last frame.
        return null;
    }

    private boolean readLine() throws IOException {
        line.reset();
        for (int value; (value = input.read()) != -1;) {
            if (bytesRemaining-- <= 0) throw new IOException("SSE response is too large");
            if (skipLineFeed) {
                skipLineFeed = false;
                if (value == '\n') continue;
            }
            if (value == '\r' || value == '\n') {
                skipLineFeed = value == '\r';
                return true;
            }
            if (line.size() >= maxEventBytes) throw new IOException("SSE field is too large");
            line.write(value);
        }
        return false;
    }
}
