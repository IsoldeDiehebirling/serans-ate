package local.seransate;

import android.app.Instrumentation;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

public final class RootPrivacyInstrumentation extends Instrumentation {
    enum PendingOpen { NONE, READY, UNSUPPORTED }

    private static final String RETURN_CHANNEL = "privacy_window_return";
    private static final int RETURN_NOTIFICATION = 47017;
    private static PendingOpen pending = PendingOpen.NONE;
    private static PrivacyBackend.Kind verifiedBackend;

    @Override
    public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        Context app = getTargetContext();
        PrivacyBackend.Kind backend = arguments == null ? null : RootPrivacySession.consume(app,
                arguments.getString(RootPrivacySession.EXTRA_REQUEST));
        if (backend == null) {
            return;
        }
        pending = StrictSurfaceProtection.isSupported() ? PendingOpen.READY : PendingOpen.UNSUPPORTED;
        verifiedBackend = pending == PendingOpen.READY ? backend : null;
        Log.i("SeransPrivacySession", pending == PendingOpen.READY ? "Own privacy session ready" : "Layer exclusion unavailable");
        Handler main = new Handler(Looper.getMainLooper());
        main.post(() -> {
            try {
                app.startActivity(new Intent(app, ProbeActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            } catch (RuntimeException error) {
                Log.w("SeransPrivacySession", "Start of Serans-ATE Activity deferred", error);
            }
        });
        main.postDelayed(() -> promptToReturn(app), 2200L);
    }

    private static void promptToReturn(Context app) {
        if (pending == PendingOpen.NONE) return;
        NotificationManager notifications = app.getSystemService(NotificationManager.class);
        NotificationChannel channel = notifications.getNotificationChannel(RETURN_CHANNEL);
        if (!notifications.areNotificationsEnabled()
                || (channel != null && channel.getImportance() == NotificationManager.IMPORTANCE_NONE)) {
            Toast.makeText(app, R.string.privacy_return_hint, Toast.LENGTH_LONG).show();
            return;
        }
        notifications.createNotificationChannel(new NotificationChannel(RETURN_CHANNEL,
                app.getString(R.string.privacy_return_channel), NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(app, 0, PrivacyWindowShortcutActivity.openIntent(app),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        try {
            notifications.notify(RETURN_NOTIFICATION, new Notification.Builder(app, RETURN_CHANNEL)
                    .setSmallIcon(R.drawable.ic_privacy_tile)
                    .setContentTitle(app.getString(R.string.privacy_return_title))
                    .setContentText(app.getString(R.string.privacy_return_hint))
                    .setContentIntent(open)
                    .setVisibility(Notification.VISIBILITY_PRIVATE)
                    .setAutoCancel(true)
                    .build());
        } catch (SecurityException error) {
            Log.w("SeransPrivacySession", "Unable to show the return notification", error);
        }
    }

    static PendingOpen takePendingOpen(Context app) {
        PendingOpen result = pending;
        pending = PendingOpen.NONE;
        if (result != PendingOpen.NONE) {
            app.getSystemService(NotificationManager.class).cancel(RETURN_NOTIFICATION);
        }
        return result;
    }

    static boolean hasSession(PrivacyBackend.Kind backend) {
        return verifiedBackend != null && backend == verifiedBackend;
    }

    static void invalidateSession() {
        verifiedBackend = null;
        pending = PendingOpen.NONE;
    }
}
