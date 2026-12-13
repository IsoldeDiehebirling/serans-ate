package local.seransate;

import android.content.Context;
import android.util.AtomicFile;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

// 字幕按行独立存储：单行损坏只丢那一行，追加时也不必重写整个文件。
final class SubtitleStore {
    static final class Line {
        final long timeMillis;
        final String text;

        Line(long timeMillis, String text) {
            this.timeMillis = timeMillis;
            this.text = text;
        }
    }

    private static final String TAG = "SubtitleStore";
    private static final String FILE_NAME = "subtitles.jsonl";
    private static final int MAX_TEXT_LENGTH = 2000;
    private static final int MAX_LINES = 20000;
    private static final int TRIM_HEADROOM = 512;

    // 缓存物理行数，避免每条字幕都重扫文件；写入异常后置 -1，下次重新统计。
    private static long knownLineCount = -1;

    private SubtitleStore() {}

    static synchronized void append(Context context, long timeMillis, String text) {
        if (isBlank(text)) {
            return;
        }
        File file = storageFile(context);
        if (file == null) {
            return;
        }
        try {
            JSONObject entry = new JSONObject().put("t", timeMillis).put("s", limit(text));
            try (RandomAccessFile output = new RandomAccessFile(file, "rw")) {
                long size = output.length();
                if (size > 0) {
                    output.seek(size - 1);
                    if (output.read() != '\n') {
                        // 断开的上一行不能与新记录拼在一起。
                        output.write('\n');
                        knownLineCount = -1;
                    }
                }
                output.write((entry.toString() + '\n').getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException | JSONException | RuntimeException ex) {
            Log.w(TAG, "无法写入字幕记录", ex);
            knownLineCount = -1;
            return;
        }
        long lineCount = knownLineCount >= 0 ? knownLineCount + 1 : countLines(file);
        if (lineCount < 0) {
            return;
        }
        knownLineCount = lineCount;
        if (lineCount > MAX_LINES + TRIM_HEADROOM) {
            long kept = trimToLatest(file);
            if (kept >= 0) {
                knownLineCount = kept;
            }
        }
    }

    static synchronized List<Line> recent(Context context, int limit) {
        if (limit <= 0) {
            return new ArrayList<>();
        }
        List<Line> lines = read(context);
        if (lines.isEmpty()) {
            return lines;
        }
        Collections.sort(lines, (left, right) -> Long.compare(left.timeMillis, right.timeMillis));
        if (lines.size() <= limit) {
            return lines;
        }
        return new ArrayList<>(lines.subList(lines.size() - limit, lines.size()));
    }

    static synchronized List<Line> search(Context context, String query, int limit) {
        if (limit <= 0 || isBlank(query)) {
            return new ArrayList<>();
        }
        String needle = stripSpaces(query).toLowerCase(Locale.ROOT);
        List<Line> matches = new ArrayList<>();
        for (Line line : read(context)) {
            if (line.text.toLowerCase(Locale.ROOT).contains(needle)) {
                matches.add(line);
            }
        }
        Collections.sort(matches, (left, right) -> Long.compare(right.timeMillis, left.timeMillis));
        if (matches.size() <= limit) {
            return matches;
        }
        return new ArrayList<>(matches.subList(0, limit));
    }

    static synchronized boolean clear(Context context) {
        File file = storageFile(context);
        knownLineCount = -1;
        if (file == null) {
            return false;
        }
        try {
            if (file.exists() && !file.delete()) {
                // 删除失败就截断；否则界面清空后仍能搜到旧字幕。
                new FileOutputStream(file, false).close();
            }
            new AtomicFile(file).delete();
            knownLineCount = 0;
            return true;
        } catch (IOException | RuntimeException ex) {
            Log.w(TAG, "无法清空字幕记录", ex);
            return false;
        }
    }

    private static List<Line> read(Context context) {
        List<Line> lines = new ArrayList<>();
        File file = storageFile(context);
        if (file == null || !file.exists()) {
            return lines;
        }
        int skipped = 0;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8))) {
            String raw;
            while ((raw = reader.readLine()) != null) {
                if (raw.isEmpty()) {
                    continue;
                }
                // 单行解析失败只跳过这一行，不能让整份记录不可用。
                try {
                    JSONObject entry = new JSONObject(raw);
                    lines.add(new Line(entry.getLong("t"), entry.getString("s")));
                } catch (JSONException ex) {
                    skipped++;
                }
            }
        } catch (IOException | RuntimeException ex) {
            Log.w(TAG, "无法读取字幕记录", ex);
        }
        if (skipped > 0) {
            Log.w(TAG, "已跳过 " + skipped + " 条损坏的字幕记录");
        }
        return lines;
    }

    private static long countLines(File file) {
        if (!file.exists()) {
            return 0;
        }
        long count = 0;
        int lastByte = -1;
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[8 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                for (int i = 0; i < read; i++) {
                    if (buffer[i] == '\n') {
                        count++;
                    }
                }
                lastByte = buffer[read - 1] & 0xff;
            }
        } catch (IOException | RuntimeException ex) {
            Log.w(TAG, "无法统计字幕行数", ex);
            return -1;
        }
        if (lastByte != -1 && lastByte != '\n') {
            // 上次写入可能只落了半行，也要计入，避免少算后继续膨胀。
            count++;
        }
        return count;
    }

    private static long trimToLatest(File file) {
        ArrayDeque<String> tail = new ArrayDeque<>(MAX_LINES + 1);
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8))) {
            String raw;
            while ((raw = reader.readLine()) != null) {
                if (raw.isEmpty()) {
                    continue;
                }
                tail.addLast(raw);
                if (tail.size() > MAX_LINES) {
                    tail.removeFirst();
                }
            }
        } catch (IOException | RuntimeException ex) {
            Log.w(TAG, "无法读取字幕记录以裁剪", ex);
            return -1;
        }
        AtomicFile target = new AtomicFile(file);
        FileOutputStream output = null;
        try {
            output = target.startWrite();
            BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(output, StandardCharsets.UTF_8));
            for (String line : tail) {
                writer.write(line);
                writer.write('\n');
            }
            writer.flush();
            target.finishWrite(output);
            return tail.size();
        } catch (IOException | RuntimeException ex) {
            target.failWrite(output);
            Log.w(TAG, "无法重写字幕记录", ex);
            return -1;
        }
    }

    // 中文输入里常见全角空格，String.trim() 不认，会让“全空白”字幕和空查询漏过去。
    static boolean isBlank(String text) {
        if (text == null) {
            return true;
        }
        for (int i = 0; i < text.length(); i++) {
            if (!isSpace(text.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static String stripSpaces(String text) {
        int start = 0;
        int end = text.length();
        while (start < end && isSpace(text.charAt(start))) {
            start++;
        }
        while (end > start && isSpace(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(start, end);
    }

    private static boolean isSpace(char ch) {
        return Character.isWhitespace(ch) || Character.isSpaceChar(ch);
    }

    private static String limit(String text) {
        if (text.length() <= MAX_TEXT_LENGTH) {
            return text;
        }
        int end = MAX_TEXT_LENGTH;
        // 截在代理对中间会写出半个字符，读取时 JSON 只会得到乱码。
        if (Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, end);
    }

    private static File storageFile(Context context) {
        if (context == null) {
            return null;
        }
        try {
            File dir = context.getFilesDir();
            if (dir == null) {
                Log.w(TAG, "字幕目录不可用");
                return null;
            }
            return new File(dir, FILE_NAME);
        } catch (RuntimeException ex) {
            Log.w(TAG, "无法定位字幕文件", ex);
            return null;
        }
    }
}
