package local.seransate;

import android.content.SharedPreferences;

final class OverlayEntrance {
    enum Mode {
        OFF("off"), BALL("ball"), CAPSULE("capsule"), NOTIFICATION("notification");

        final String id;

        Mode(String id) { this.id = id; }

        static Mode parse(String value) {
            for (Mode mode : values()) if (mode.id.equals(value)) return mode;
            return null;
        }

        boolean floating() { return this == BALL || this == CAPSULE; }
    }

    enum Action { OPEN, ANALYZE, CAPTIONS, AUDIO }

    private static final String KEY = "overlayEntrance";
    private static final String LEGACY = "web_island";

    private OverlayEntrance() {}

    static Mode read(SharedPreferences preferences) {
        Mode saved = Mode.parse(preferences.getString(KEY, ""));
        if (saved != null) return saved;
        return preferences.getBoolean(LEGACY, false) ? Mode.CAPSULE : Mode.OFF;
    }

    static void write(SharedPreferences preferences, Mode mode) {
        preferences.edit().putString(KEY, mode.id).putBoolean(LEGACY, mode.floating()).apply();
    }
}
