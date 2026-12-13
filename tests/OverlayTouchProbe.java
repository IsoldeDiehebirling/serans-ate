package local.seransate.touchprobe;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.res.Configuration;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;

import android.util.DisplayMetrics;
import android.util.TypedValue;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.lang.reflect.Method;
import java.util.Map;

/** Exercises the installed app's actual touch geometry without opening a window. */
public final class OverlayTouchProbe extends Instrumentation {
    private static final float MIN_TARGET = 48f;

    @Override
    public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override
    public void onStart() {
        Bundle result = new Bundle();
        try {
            result.putString("result", validateLayouts());
            finish(Activity.RESULT_OK, result);
        } catch (ReflectiveOperationException | AssertionError | RuntimeException error) {
            result.putString("result", "FAIL " + error);
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private String validateLayouts() throws ReflectiveOperationException {
        ClassLoader app = getTargetContext().getClassLoader();
        Class<?> layout = app.loadClass("local.seransate.OverlayRenderer$CardLayout");
        Object[] actions = app.loadClass("local.seransate.FloatingCard$OverlayTouch").getEnumConstants();
        Constructor<?> create = layout.getDeclaredConstructor(float.class, float.class, DisplayMetrics.class,
                boolean.class);
        create.setAccessible(true);
        int checkedLayouts = 0;
        int checkedTargets = 0;
        float[][] sizes = {{220, 112}, {240, 140}, {280, 184}};
        for (float scale : new float[]{1f, 2f}) {
            Configuration configuration = new Configuration(getTargetContext().getResources().getConfiguration());
            configuration.fontScale = scale;
            DisplayMetrics metrics = getTargetContext().createConfigurationContext(configuration)
                    .getResources().getDisplayMetrics();
            for (float[] size : sizes) {
                String profile = size[0] + "×" + size[1] + " at " + Math.round(scale * 100) + "%";
                for (boolean structure : new boolean[]{false, true}) {
                    Object card = create.newInstance(size[0], size[1], metrics, structure);
                    String mode = profile + (structure ? " structure" : " chat");
                    checkedTargets += validateActions(card, actions, size, mode, structure);
                    checkedLayouts++;
                    validateText(app, layout, card, metrics, mode);
                }
            }
        }
        return "PASS " + checkedLayouts + " card layouts, " + checkedTargets
                + " non-overlapping targets ≥48dp, and titles with scrollable text at 100% and 200%";
    }

    private static void validateText(ClassLoader app, Class<?> layout, Object card, DisplayMetrics metrics,
            String profile) throws ReflectiveOperationException {
        Paint title = new Paint(Paint.ANTI_ALIAS_FLAG);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13f, metrics) / metrics.density);
        RectF body = field(card, "body");
        RectF close = field(card, "closeHit");
        if (title.descent() - title.ascent() > number(card, "headerHeight")
                || title.measureText("分析失败") > close.left - body.left - 16f) {
            throw new AssertionError(profile + ": 200% title exceeds the available area");
        }
        Class<?> bodyClass = app.loadClass("local.seransate.OverlayRenderer$OverlayText");
        Constructor<?> constructor = bodyClass.getDeclaredConstructor(String.class, layout);
        constructor.setAccessible(true);
        StringBuilder sample = new StringBuilder("雨天站台。\n");
        for (int line = 0; line < 20; line++) sample.append("行人撑伞。\n");
        sample.append("字幕末尾。");
        Object contents = constructor.newInstance(sample.toString(), card);
        Method visible = bodyClass.getDeclaredMethod("visibleText", int.class);
        Method max = bodyClass.getDeclaredMethod("maxScroll");
        visible.setAccessible(true);
        max.setAccessible(true);
        int maximum = (int) max.invoke(contents);
        String first = visible.invoke(contents, 0).toString();
        String last = visible.invoke(contents, maximum).toString();
        if (maximum <= 0 || !first.startsWith("雨天站台。") || !last.endsWith("字幕末尾。")) {
            throw new AssertionError(profile + ": body does not expose complete first and last lines");
        }
    }

    private static float number(Object card, String name) throws ReflectiveOperationException {
        Field field = card.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.getFloat(card);
    }

    private static int validateActions(Object card, Object[] actions, float[] size, String profile,
            boolean structure)
            throws ReflectiveOperationException {
        Map<String, RectF> normal = new LinkedHashMap<>();
        Map<String, RectF> confirmation = new LinkedHashMap<>();
        int checked = 0;
        for (Object action : actions) {
            String name = ((Enum<?>) action).name();
            switch (name) {
                case "CLOSE":
                    addTarget(normal, name, field(card, "closeHit"), size, profile);
                    addTarget(confirmation, name, field(card, "confirm"), size, profile);
                    checked += 2;
                    break;
                case "CANCEL":
                    addTarget(confirmation, name, field(card, "cancel"), size, profile);
                    checked++;
                    break;
                case "COPY":
                    addTarget(normal, name, field(card, "copy"), size, profile);
                    checked++;
                    break;
                case "ASK_AGAIN":
                    addTarget(normal, name, field(card, "askAgain"), size, profile);
                    checked++;
                    break;
                case "SEND":
                    RectF send = field(card, "send");
                    if (structure) {
                        addTarget(normal, name, send, size, profile);
                        checked++;
                    } else if (send != null) {
                        throw new AssertionError(profile + ": SEND must be absent in chat mode");
                    }
                    break;
                case "MORE":
                    addTarget(normal, name, field(card, "more"), size, profile);
                    checked++;
                    break;
                default:
                    break;
            }
        }
        if (checked != (structure ? 7 : 6)) {
            throw new AssertionError(profile + ": unexpected number of touch targets");
        }
        return checked;
    }

    private static RectF field(Object card, String name) throws ReflectiveOperationException {
        Field field = card.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return (RectF) field.get(card);
    }

    private static void addTarget(Map<String, RectF> active, String name, RectF rect, float[] size, String profile) {
        if (rect.width() < MIN_TARGET || rect.height() < MIN_TARGET) {
            throw new AssertionError(profile + ": " + name + " hit box is smaller than 48dp: " + rect);
        }
        if (rect.left < 0f || rect.top < 0f || rect.right > size[0] || rect.bottom > size[1]) {
            throw new AssertionError(profile + ": " + name + " hit box leaves the card: " + rect);
        }
        addNonOverlapping(active, name, rect, profile);
    }

    private static void addNonOverlapping(Map<String, RectF> active, String name, RectF rect, String profile) {
        for (Map.Entry<String, RectF> other : active.entrySet()) {
            if (RectF.intersects(rect, other.getValue())) {
                throw new AssertionError(profile + ": " + name + " " + rect + " overlaps "
                        + other.getKey() + " " + other.getValue());
            }
        }
        active.put(name, rect);
    }
}
