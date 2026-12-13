package local.seransate;

import android.content.Context;

import java.io.IOException;
import java.util.Arrays;

/** Carries a message resource from worker code to the UI that presents the failure. */
final class LocalizedFailure extends IOException {
    private static final long serialVersionUID = 1L;
    final int messageRes;
    private final Object[] messageArgs;

    LocalizedFailure(int messageRes, Object... messageArgs) {
        super("Native message " + Integer.toHexString(messageRes) + " " + Arrays.toString(messageArgs));
        this.messageRes = messageRes;
        this.messageArgs = messageArgs.clone();
    }

    static String message(Context context, Throwable error) {
        if (error instanceof LocalizedFailure) {
            LocalizedFailure localized = (LocalizedFailure) error;
            return context.getString(localized.messageRes, localized.messageArgs);
        }
        return error.getMessage();
    }
}
