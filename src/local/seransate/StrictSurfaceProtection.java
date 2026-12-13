package local.seransate;

import android.util.Log;
import android.view.SurfaceControl;
import android.view.SurfaceView;

import java.lang.reflect.Method;

final class StrictSurfaceProtection {
    private static final String TAG = "StrictSurfaceProtection";

    enum Outcome {
        EXCLUDED("available", ""),
        NO_SURFACE("surface_unavailable", "surface_unavailable"),
        BLOCKED("blocked", "hidden_api_blocked"),
        FAILED("transaction_failed", "layer_transaction_failed");

        final String hiddenApiStatus;
        final String failure;

        Outcome(String hiddenApiStatus, String failure) {
            this.hiddenApiStatus = hiddenApiStatus;
            this.failure = failure;
        }
    }

    private StrictSurfaceProtection() {}

    static boolean isSupported() {
        return findSkipScreenshotMethod() != null;
    }

    static Outcome exclude(SurfaceView view) {
        return exclude(view.getSurfaceControl());
    }

    static Outcome exclude(SurfaceControl control) {
        if (control == null || !control.isValid()) return Outcome.NO_SURFACE;
        Method skip = findSkipScreenshotMethod();
        if (skip == null) return Outcome.BLOCKED;
        Log.i(TAG, "Screenshot methods: setSkipScreenshot/" + skip.getParameterCount());
        try (SurfaceControl.Transaction transaction = new SurfaceControl.Transaction()) {
            if (skip.getParameterCount() == 2) {
                skip.invoke(transaction, control, true);
            } else {
                skip.invoke(transaction, control);
            }
            transaction.apply();
            return Outcome.EXCLUDED;
        } catch (ReflectiveOperationException | RuntimeException error) {
            Log.w(TAG, "Skip mechanism unavailable", error);
            return Outcome.FAILED;
        }
    }

    private static Method findSkipScreenshotMethod() {
        for (Method candidate : SurfaceControl.Transaction.class.getMethods()) {
            if (!"setSkipScreenshot".equals(candidate.getName())) continue;
            Class<?>[] parameters = candidate.getParameterTypes();
            boolean pair = parameters.length == 2 && parameters[0] == SurfaceControl.class
                    && parameters[1] == boolean.class;
            boolean single = parameters.length == 1 && parameters[0] == SurfaceControl.class;
            if (pair || single) return candidate;
        }
        return null;
    }
}
