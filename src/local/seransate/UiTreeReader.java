package local.seransate;

import android.content.ComponentName;
import android.content.Context;
import android.os.SystemClock;
import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the accessibility tree of the foreground app through root.
 * Never captures pixels, never starts screen capture, never asks for projection.
 */
final class UiTreeReader {
    private static final int TIMEOUT_MS = 30_000;
    private static final int FOCUS_TIMEOUT_MS = 1_500;
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final Pattern FOCUS =
            Pattern.compile("mCurrentFocus=Window\\{[0-9a-f]+ u\\d+ ([\\w.]+)/([\\w.$]+)\\}");
    private static final Pattern BOX =
            Pattern.compile("\\[(-?\\d+),(-?\\d+)\\]\\[(-?\\d+),(-?\\d+)\\]");
    private static final String READ_FOCUS =
            "/system/bin/dumpsys window | /system/bin/grep mCurrentFocus || true";

    static final class EmptyTree extends IOException {
        private static final long serialVersionUID = 1L;

        EmptyTree(Context context) {
            super(context.getString(R.string.ui_tree_empty));
        }
    }

    static final class Result {
        final String packageName;
        final String activity;
        final List<String> rows;
        final List<Node> nodes;
        final boolean bareWebView;

        Result(String packageName, String activity, List<String> rows, List<Node> nodes,
                boolean bareWebView) {
            this.packageName = packageName;
            this.activity = activity;
            this.rows = Collections.unmodifiableList(rows);
            this.nodes = Collections.unmodifiableList(nodes);
            this.bareWebView = bareWebView;
        }

        ComponentName page() {
            return packageName.isEmpty() ? null : archiveComponent(packageName, activity);
        }
    }

    static final class Node {
        final int index;
        final String packageName;
        final String className;
        final String resourceId;
        final String text;
        final String description;
        final String line;
        final Integer x;
        final Integer y;
        final boolean editable;
        final boolean password;
        final boolean focused;

        Node(int index, XmlPullParser parser, int[] bounds) {
            this.index = index;
            packageName = attr(parser, "package");
            String cls = attr(parser, "class");
            className = cls.substring(cls.lastIndexOf('.') + 1);
            resourceId = attr(parser, "resource-id");
            password = "true".equals(attr(parser, "password"));
            text = password ? UiTreeDigest.PASSWORD_MASK : attr(parser, "text");
            description = password ? "" : attr(parser, "content-desc");
            editable = "true".equals(attr(parser, "editable")) || cls.endsWith("EditText");
            focused = "true".equals(attr(parser, "focused"));
            x = bounds == null ? null : midpoint(bounds[0], bounds[2]);
            y = bounds == null ? null : midpoint(bounds[1], bounds[3]);
            line = format(index, className, text, description, coordinates(),
                    "true".equals(attr(parser, "clickable")), editable,
                    "true".equals(attr(parser, "scrollable")));
        }

        String coordinates() {
            return x == null ? "" : "@" + x + "," + y;
        }

        private static int midpoint(int start, int end) {
            return (int) (((long) start + end) / 2);
        }
    }

    private UiTreeReader() {}

    static ComponentName focusedActivity(Context context) {
        File su = RootPrivacySession.findSu();
        if (su == null) return null;
        try {
            Matcher focus = FOCUS.matcher(run(context, su, READ_FOCUS, null, R.string.ui_tree_dump,
                    FOCUS_TIMEOUT_MS));
            return focus.find() ? archiveComponent(focus.group(1), focus.group(2)) : null;
        } catch (IOException unavailable) {
            return null;
        }
    }

    private static ComponentName archiveComponent(String packageName, String activity) {
        String className = activity.startsWith(".") ? packageName + activity : activity;
        return new ComponentName(packageName, className);
    }

    static Result read(Context context) throws IOException {
        File su = RootPrivacySession.findSu();
        if (su == null) throw new IOException(context.getString(R.string.ui_tree_root));
        String focus = run(context, su, READ_FOCUS, R.string.ui_tree_dump);
        File dumpFile = File.createTempFile("serans-ui-", ".xml", context.getCacheDir());
        String path = "'" + dumpFile.getAbsolutePath().replace("'", "'\\''") + "'";
        String dump = "/system/bin/uiautomator dump " + path + " >/dev/null 2>&1 && "
                + "/system/bin/cat " + path;
        try {
            Result result = parse(context, run(context, su, dump, R.string.ui_tree_dump), focus);
            // The first accessibility query can activate the WebView provider before its children are ready.
            if (result.bareWebView && context.getPackageName().equals(result.packageName)) {
                try {
                    return parse(context, run(context, su, dump, R.string.ui_tree_dump), focus);
                } catch (IOException ignored) {
                    // Keep the first snapshot if the second dump fails.
                }
            }
            return result;
        } finally {
            dumpFile.delete();
        }
    }

    static Result parse(Context context, String xml, String focus) throws IOException {
        List<UiTreeDigest.Element> elements = new ArrayList<>();
        List<UiTreeDigest.Element> ancestors = new ArrayList<>();
        List<Node> nodes = new ArrayList<>();
        String packageName = "";
        String activity = "";
        boolean bareWebView = false;
        Matcher component = FOCUS.matcher(focus == null ? "" : focus);
        if (component.find()) {
            packageName = component.group(1);
            activity = component.group(2);
        }
        try {
            XmlPullParser parser = Xml.newPullParser();
            parser.setInput(new StringReader(xml));
            int type;
            while ((type = parser.next()) != XmlPullParser.END_DOCUMENT) {
                if (type != XmlPullParser.START_TAG || !"node".equals(parser.getName())) continue;
                int depth = parser.getDepth();
                while (ancestors.size() >= depth) ancestors.remove(ancestors.size() - 1);
                while (ancestors.size() < depth - 1) ancestors.add(null);
                UiTreeDigest.Element parent = depth > 1 ? ancestors.get(depth - 2) : null;
                String nodePackage = attr(parser, "package");
                String text = attr(parser, "text");
                String desc = attr(parser, "content-desc");
                String cls = attr(parser, "class");
                boolean tap = "true".equals(attr(parser, "clickable"));
                boolean edit = "true".equals(attr(parser, "editable")) || cls.endsWith("EditText");
                boolean scroll = "true".equals(attr(parser, "scrollable"));
                boolean password = "true".equals(attr(parser, "password"));
                if (packageName.isEmpty()) packageName = nodePackage;
                if (text.isEmpty() && desc.isEmpty() && !tap && !edit && !scroll && !password) {
                    ancestors.add(parent);
                    continue;
                }
                bareWebView = "android.webkit.WebView".equals(cls) && text.isEmpty() && desc.isEmpty();
                Matcher box = BOX.matcher(attr(parser, "bounds"));
                int[] bounds = box.matches() ? new int[] {Integer.parseInt(box.group(1)),
                        Integer.parseInt(box.group(2)), Integer.parseInt(box.group(3)),
                        Integer.parseInt(box.group(4))} : null;
                Node node = new Node(nodes.size(), parser, bounds);
                UiTreeDigest.Element element = new UiTreeDigest.Element(node.index, parent,
                        node.className, node.text, node.description, node.coordinates(), tap,
                        node.editable, node.password, scroll, bounds);
                nodes.add(node);
                elements.add(element);
                ancestors.add(element);
            }
        } catch (Exception error) {
            // XML parsing errors can carry attribute contents in their exception messages.
            throw new IOException(context.getString(R.string.ui_tree_dump));
        }
        if (nodes.isEmpty()) throw new EmptyTree(context);
        List<String> rows = UiTreeDigest.compact(elements,
                context.getResources().getStringArray(R.array.ui_tree_roles));
        return new Result(packageName, activity, rows, nodes, nodes.size() == 1 && bareWebView);
    }

    private static String format(int index, String cls, String text, String desc,
            String center, boolean tap, boolean edit, boolean scroll) {
        StringBuilder builder = new StringBuilder();
        builder.append('[').append(index).append("] ").append(cls);
        if (!text.isEmpty()) builder.append(" \"").append(clean(text)).append('"');
        if (!desc.isEmpty()) builder.append(" desc=\"").append(clean(desc)).append('"');
        if (!center.isEmpty()) builder.append(' ').append(center);
        if (tap) builder.append(" tap");
        if (edit) builder.append(" type-here");
        if (scroll) builder.append(" scroll");
        return builder.toString();
    }

    private static String attr(XmlPullParser parser, String name) {
        String value = parser.getAttributeValue(null, name);
        return value == null ? "" : value;
    }

    private static String clean(String value) {
        return value.replaceAll("[\r\n\t]+", " ").replace('"', '\'');
    }

    static boolean hasFocus(Context context, File su, Result result) throws IOException {
        Matcher focus = FOCUS.matcher(run(context, su, READ_FOCUS, R.string.ui_tree_action_root));
        return focus.find() && result.packageName.equals(focus.group(1))
                && result.activity.equals(focus.group(2));
    }

    static void input(Context context, File su, String command) throws IOException {
        // Give su a fixed command. The input payload stays out of the su command line.
        run(context, su, "/system/bin/sh", command + "\n", R.string.ui_tree_action_command_failed);
    }

    static void resumeActionList(Context context, File su) throws IOException {
        String component = context.getPackageName() + "/" + UiTreeActionActivity.class.getName();
        run(context, su, "/system/bin/am start -W --activity-single-top -n " + component,
                R.string.ui_tree_action_open_failed);
    }

    private static String run(Context context, File su, String command, int failure) throws IOException {
        return run(context, su, command, null, failure);
    }

    private static String run(Context context, File su, String command, String stdin, int failure)
            throws IOException {
        return run(context, su, command, stdin, failure, TIMEOUT_MS);
    }

    private static String run(Context context, File su, String command, String stdin, int failure, int timeout)
            throws IOException {
        Process process;
        try {
            process = new ProcessBuilder(su.getAbsolutePath(), "-c", command)
                    .redirectError(new File("/dev/null"))
                    .start();
        } catch (IOException error) {
            throw new IOException(context.getString(R.string.ui_tree_root), error);
        }
        long deadline = SystemClock.elapsedRealtime() + timeout;
        try (OutputStream shell = process.getOutputStream();
                InputStream input = process.getInputStream();
                ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            if (stdin != null) shell.write(stdin.getBytes(StandardCharsets.UTF_8));
            shell.close();
            byte[] buffer = new byte[8192];
            while (!Thread.currentThread().isInterrupted() && SystemClock.elapsedRealtime() < deadline) {
                int available = input.available();
                if (available > 0) {
                    int count = input.read(buffer, 0, Math.min(available, buffer.length));
                    if (count > 0) output.write(buffer, 0, count);
                    if (output.size() > MAX_BYTES) {
                        throw new IOException(context.getString(R.string.ui_tree_large));
                    }
                } else if (process.waitFor(40, TimeUnit.MILLISECONDS) && input.available() == 0) {
                    if (process.exitValue() != 0) throw new IOException(context.getString(failure));
                    return output.toString("UTF-8");
                }
            }
            throw new IOException(context.getString(R.string.ui_tree_timeout));
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IOException(context.getString(R.string.ui_tree_timeout), error);
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }
}
