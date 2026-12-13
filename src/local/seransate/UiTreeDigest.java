package local.seransate;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class UiTreeDigest {
    static final String PASSWORD_MASK = "••••••";
    private static final Pattern SPACE = Pattern.compile("[\\s\\p{Z}]+");
    private static final String EMAIL_LOCAL = "[\\w.!#$%&'*+/=?^`{|}~-]";
    private static final Pattern SENSITIVE = Pattern.compile(
            "(" + PASSWORD_MASK + ")"
            + "|(?<!" + EMAIL_LOCAL + ")(" + EMAIL_LOCAL + "{1,64})"
            + "(@[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?"
            + "(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?){1,126})(?![\\w-]|\\.[a-z0-9-])"
            + "|(?<![0-9])([0-9]{17}x|1[3-9][0-9]{9}|[0-9]{16,19})(?![0-9])"
            + "|(?<![0-9])([0-9]{3,6}\\*{4}[0-9]{3}[0-9x])(?![0-9])"
            + "|((?<![\\w-])sk-[a-z0-9_-]+|\\bBearer\\h+[a-z0-9._~+/=-]+)",
            Pattern.CASE_INSENSITIVE);

    // The role order matches ui_tree_roles in the localized resources.
    private enum Role { BUTTON, INPUT, ITEM, TEXT, IMAGE }

    static final class Element {
        final int index;
        final Element parent;
        final String className;
        final String text;
        final String description;
        final String reference;
        final boolean clickable;
        final boolean editable;
        final boolean password;
        final boolean scrollable;
        final int[] bounds;

        Element(int index, Element parent, String className, String text, String description,
                String coordinates, boolean clickable, boolean editable, boolean password,
                boolean scrollable, int[] bounds) {
            this.index = index;
            this.parent = parent;
            this.className = className;
            this.text = text;
            this.description = description;
            this.reference = "[" + index + "]" + (coordinates.isEmpty() ? "" : " " + coordinates);
            this.clickable = clickable;
            this.editable = editable;
            this.password = password;
            this.scrollable = scrollable;
            this.bounds = bounds;
        }

        private Role role() {
            if (editable || password) return Role.INPUT;
            String type = className.toLowerCase(Locale.ROOT);
            if (type.contains("button") || type.contains("switch") || type.contains("checkbox")) {
                return Role.BUTTON;
            }
            if (type.contains("image")) return Role.IMAGE;
            if (clickable) return Role.ITEM;
            return Role.TEXT;
        }
    }

    static final class Redaction {
        final String text;
        final int count;

        Redaction(String text, int count) {
            this.text = text;
            this.count = count;
        }
    }

    private static final class Row {
        final Element element;
        final Row parent;
        final List<String> labels = new ArrayList<>();

        Row(Element element, Row parent) {
            this.element = element;
            this.parent = parent;
        }
    }

    private UiTreeDigest() {}

    static List<String> compact(List<Element> elements, String[] roles) {
        Row[] owners = new Row[elements.size()];
        List<Row> rows = new ArrayList<>();
        for (Element element : elements) {
            Row parent = element.parent == null ? null : owners[element.parent.index];
            String text = element.password ? PASSWORD_MASK : normalize(element.text);
            String description = element.password ? "" : normalize(element.description);
            boolean labelled = !text.isEmpty() || !description.isEmpty();
            boolean actionable = element.clickable || element.editable || element.password;
            Row row = parent;
            if (labelled || actionable) {
                boolean fold = !actionable && parent != null && parent.element.clickable
                        && !parent.element.scrollable && parent.element.role() != Role.INPUT;
                if (!fold) {
                    row = new Row(element, parent);
                    rows.add(row);
                }
                if (!text.isEmpty()) row.labels.add(text);
                if (!description.isEmpty() && !description.equals(text)) row.labels.add(description);
            }
            owners[element.index] = row;
        }

        // Prefer the actionable reference when the same label is also present on a passive row.
        Set<String> actionLabels = new HashSet<>();
        for (Row row : rows) {
            if (row.element.clickable || row.element.editable) actionLabels.addAll(row.labels);
        }
        Set<String> seen = new HashSet<>();
        Set<Row> visible = new HashSet<>();
        List<String> lines = new ArrayList<>();
        Row previous = null;
        for (Row row : rows) {
            Element element = row.element;
            List<String> labels = new ArrayList<>();
            boolean actionable = element.clickable || element.editable || element.password;
            for (String label : row.labels) {
                if (element.password || ((actionable || !actionLabels.contains(label)) && seen.add(label))) {
                    labels.add(label);
                }
            }
            if (labels.isEmpty() && (!actionable || !row.labels.isEmpty())) continue;
            String content = String.join(" · ", labels);
            if (previous != null && passiveText(previous) && passiveText(row)
                    && previous.parent == row.parent && sameLine(previous.element.bounds, element.bounds)) {
                int last = lines.size() - 1;
                lines.set(last, lines.get(last) + " · " + content + " " + element.reference);
            } else {
                String indent = row.parent != null && visible.contains(row.parent) ? "  " : "";
                lines.add(indent + element.reference + " " + roles[element.role().ordinal()]
                        + (content.isEmpty() ? "" : " " + content));
            }
            visible.add(row);
            previous = row;
        }
        return lines;
    }

    private static boolean passiveText(Row row) {
        return !row.element.clickable && row.element.role() == Role.TEXT;
    }

    private static boolean sameLine(int[] first, int[] second) {
        if (first == null || second == null || (first[2] > second[0] && second[2] > first[0])) return false;
        long height = Math.min((long) first[3] - first[1], (long) second[3] - second[1]);
        long overlap = (long) Math.min(first[3], second[3]) - Math.max(first[1], second[1]);
        return height > 0 && overlap * 2 >= height;
    }

    private static String normalize(String value) {
        return SPACE.matcher(value).replaceAll(" ").trim();
    }

    static Redaction redact(String text, boolean enabled) {
        return redact(text, enabled, 0, text.length());
    }

    static Redaction redact(String text, boolean enabled, int start, int end) {
        Matcher match = SENSITIVE.matcher(text);
        StringBuilder result = new StringBuilder(end - start);
        int count = 0;
        int cursor = start;
        while (match.find() && match.start() < end) {
            if (match.end() <= start) continue;
            result.append(text, cursor, Math.max(start, match.start()));
            String masked = match.group();
            boolean redacted = true;
            if (match.group(1) != null || match.group(5) != null) {
                // Already masked, including values carried over from a previous draft.
            } else if (match.group(2) != null) {
                String local = match.group(2);
                boolean alreadyMasked = local.length() == 4 && local.endsWith("***");
                redacted = enabled || alreadyMasked;
                if (redacted) masked = local.substring(0, 1) + "***" + match.group(3);
            } else if (match.group(6) != null) {
                redacted = enabled;
                if (redacted) masked = PASSWORD_MASK;
            } else if (enabled) {
                String digits = match.group(4);
                int prefix = digits.length() == 11 ? 3 : digits.length() == 18 ? 6 : 4;
                masked = digits.substring(0, prefix) + "****" + digits.substring(digits.length() - 4);
            } else {
                redacted = false;
            }
            cursor = Math.min(end, match.end());
            if (redacted) {
                count++;
                result.append(start <= match.start() && match.end() <= end ? masked : "****");
            } else {
                result.append(text, Math.max(start, match.start()), cursor);
            }
        }
        result.append(text, cursor, end);
        return new Redaction(result.toString(), count);
    }
}
