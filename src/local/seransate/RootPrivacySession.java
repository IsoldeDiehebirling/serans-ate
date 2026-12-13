package local.seransate;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

import java.io.File;
import java.util.UUID;

final class RootPrivacySession {
    static final String EXTRA_REQUEST = "seransPrivacyRequest";
    private static final String PREFERENCES = "root_privacy_session";
    private static final String TOKEN = "pendingToken";
    private static final String STARTED = "startedAt";
    private static final String BACKEND = "pendingBackend";
    static final String SELECTED = "privacyBackend";
    private static final long REQUEST_TTL_MS = 120_000L;
    private static final int UID_RANGE_PER_ANDROID_USER = 100_000;

    private RootPrivacySession() {}

    // Port of EnvironmentUtils.isRooted from Shizuku (RikkaApps and contributors,
    // Apache-2.0), pinned at b844bc491f1790c72328e1a8e5b2349f8978f0ea.
    // Preserve the located executable so the app invokes the same path it checked.
    static File findSu() {
        String path = System.getenv("PATH");
        if (path != null) {
            for (String directory : path.split(File.pathSeparator)) {
                if (directory.startsWith("/system/") || directory.startsWith("/system_ext/")
                        || directory.startsWith("/product/") || directory.startsWith("/vendor/")
                        || directory.equals("/sbin")) {
                    File executable = new File(directory, "su");
                    if (executable.exists()) {
                        return executable;
                    }
                }
            }
        }
        return null;
    }

    static PrivacyLaunch prepare(Context context, PrivacyBackend.Kind backend) {
        String token = UUID.randomUUID().toString().replace("-", "");
        int user = context.getApplicationInfo().uid / UID_RANGE_PER_ANDROID_USER;
        PrivacyLaunch request = new PrivacyLaunch(backend, context.getPackageName(), user, token);
        boolean saved = preferences(context).edit().putString(TOKEN, token).putString(BACKEND, backend.id)
                .putLong(STARTED, SystemClock.elapsedRealtime()).commit();
        return saved ? request : null;
    }

    static PrivacyBackend.Kind consume(Context context, String token) {
        if (token == null || !token.matches("[0-9a-f]{32}")) {
            return null;
        }
        SharedPreferences config = preferences(context);
        if (!token.equals(config.getString(TOKEN, ""))) {
            return null;
        }
        PrivacyBackend.Kind backend = PrivacyBackend.Kind.fromId(config.getString(BACKEND, ""));
        PrivacyBackend.Kind selected = PrivacyBackend.Kind.fromId(context
                .getSharedPreferences("appearance", Context.MODE_PRIVATE)
                .getString(SELECTED, PrivacyBackend.Kind.WIRELESS.id));
        long age = SystemClock.elapsedRealtime() - config.getLong(STARTED, -REQUEST_TTL_MS);
        boolean removed = config.edit().remove(TOKEN).remove(STARTED).remove(BACKEND).commit();
        return removed && backend == selected && age >= 0 && age < REQUEST_TTL_MS ? backend : null;
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }
}
