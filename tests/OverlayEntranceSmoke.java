package local.seransate;

import android.content.SharedPreferences;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

/** Checks older preferences and all four selections using a SharedPreferences fixture. */
public final class OverlayEntranceSmoke {
    public static void main(String[] args) {
        Map<String, Object> values = new HashMap<>();
        SharedPreferences preferences = fixture(values);
        expect(OverlayEntrance.Mode.OFF, OverlayEntrance.read(preferences));
        values.put("web_island", true);
        expect(OverlayEntrance.Mode.CAPSULE, OverlayEntrance.read(preferences));
        values.put("overlayEntrance", "unknown-after-restore");
        expect(OverlayEntrance.Mode.CAPSULE, OverlayEntrance.read(preferences));
        for (OverlayEntrance.Mode mode : OverlayEntrance.Mode.values()) {
            OverlayEntrance.write(preferences, mode);
            expect(mode, OverlayEntrance.read(preferences));
            expect(mode.floating(), values.get("web_island"));
            expect(mode, OverlayEntrance.Mode.parse(mode.id));
        }
        expect(null, OverlayEntrance.Mode.parse(null));
        expect(null, OverlayEntrance.Mode.parse("invalid"));
        System.out.println("OverlayEntrance: 17 assertions passed.");
    }

    private static SharedPreferences fixture(Map<String, Object> values) {
        ClassLoader loader = OverlayEntranceSmoke.class.getClassLoader();
        SharedPreferences.Editor editor = (SharedPreferences.Editor) Proxy.newProxyInstance(loader,
                new Class<?>[]{SharedPreferences.Editor.class}, (self, method, args) -> {
                    switch (method.getName()) {
                        case "putString":
                        case "putBoolean":
                            values.put((String) args[0], args[1]);
                            return self;
                        case "apply": return null;
                        default: throw new AssertionError(method.getName());
                    }
                });
        return (SharedPreferences) Proxy.newProxyInstance(loader, new Class<?>[]{SharedPreferences.class},
                (self, method, args) -> {
                    switch (method.getName()) {
                        case "getString":
                        case "getBoolean": return values.getOrDefault(args[0], args[1]);
                        case "edit": return editor;
                        default: throw new AssertionError(method.getName());
                    }
                });
    }

    private static void expect(Object expected, Object actual) {
        if (!java.util.Objects.equals(expected, actual)) throw new AssertionError(expected + " != " + actual);
    }
}
