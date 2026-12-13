package local.seransate;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.widget.EditText;
import android.widget.Toast;

import java.util.Arrays;

public final class WirelessPairingUi {
    private static final String CHANNEL = "wireless_debug_pairing";
    private static final String CODE = "wirelessPairingCode";
    private static final String REQUEST = "wirelessPairingRequest";
    private static final int NOTIFICATION = 9421;
    private static WirelessPairingUi current;
    private final Activity activity;
    private final PrivacySessionManager privacy;
    private final NotificationManager notifications;
    private String pending;

    WirelessPairingUi(Activity activity, PrivacySessionManager privacy) {
        this.activity = activity;
        this.privacy = privacy;
        notifications = activity.getSystemService(NotificationManager.class);
    }

    void show() {
        if (!privacy.isSelected(PrivacyBackend.Kind.WIRELESS)) {
            return;
        }
        AlertDialog.Builder guide = new AlertDialog.Builder(activity)
                .setTitle(R.string.pairing_title)
                .setMessage(R.string.pairing_guide)
                .setNegativeButton(android.R.string.cancel, null)
                .setNeutralButton(R.string.pairing_split_screen, (dialog, which) -> showManual());
        NotificationChannel channel = notifications.getNotificationChannel(CHANNEL);
        if (notifications.areNotificationsEnabled()
                && (channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE)) {
            guide.setPositiveButton(R.string.pairing_open_developer_options, (dialog, which) -> startNotification());
        } else {
            guide.setPositiveButton(R.string.pairing_enable_notification, (dialog, which) -> openNotificationSettings(channel));
        }
        guide.show();
    }

    private void openNotificationSettings(NotificationChannel channel) {
        Intent settings = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
        if (notifications.areNotificationsEnabled() && channel != null) {
            settings.setAction(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS);
            settings.putExtra(Settings.EXTRA_CHANNEL_ID, channel.getId());
        }
        try {
            activity.startActivity(settings.putExtra(Settings.EXTRA_APP_PACKAGE, activity.getPackageName()));
        } catch (RuntimeException error) {
            toast(R.string.pairing_notification_settings);
        }
    }

    private void startNotification() {
        if (current != null) {
            current.cancel();
        }
        current = this;
        pending = java.util.UUID.randomUUID().toString();
        NotificationChannel channel = new NotificationChannel(CHANNEL,
                activity.getString(R.string.pairing_notification_channel), NotificationManager.IMPORTANCE_DEFAULT);
        notifications.createNotificationChannel(channel);
        Intent request = new Intent(activity, ReplyReceiver.class).putExtra(REQUEST, pending);
        PendingIntent reply = PendingIntent.getBroadcast(activity, NOTIFICATION, request,
                PendingIntent.FLAG_CANCEL_CURRENT | PendingIntent.FLAG_MUTABLE);
        RemoteInput input = new RemoteInput.Builder(CODE)
                .setLabel(activity.getString(R.string.pairing_code_label))
                .build();
        Notification prompt = new Notification.Builder(activity, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(activity.getString(R.string.pairing_notification_title))
                .setContentText(activity.getString(R.string.pairing_notification_message))
                .setVisibility(Notification.VISIBILITY_SECRET)
                .setTimeoutAfter(180_000L)
                .addAction(new Notification.Action.Builder(null,
                        activity.getString(R.string.pairing_enter_code), reply)
                        .addRemoteInput(input).build())
                .build();
        notifications.notify(NOTIFICATION, prompt);
        try {
            activity.startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
        } catch (RuntimeException error) {
            toast(R.string.pairing_manually_open_debugging);
        }
    }

    private void showManual() {
        EditText field = new EditText(activity);
        field.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
        field.setHint(R.string.pairing_code_label);
        field.setSaveEnabled(false);
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.pairing_manual_title)
                .setMessage(R.string.pairing_manual_message)
                .setView(field)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.pairing_submit, (ignored, which) -> {
                    char[] code = readCode(field.getText());
                    field.getText().clear();
                    submit(code);
                })
                .create();
        dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        dialog.show();
    }

    private void submit(char[] code) {
        if (code == null) {
            toast(R.string.pairing_invalid_code);
            return;
        }
        cancel();
        try {
            privacy.pair(code, failure -> toast(failure == null
                    ? R.string.pairing_success
                    : R.string.pairing_failure));
        } finally {
            Arrays.fill(code, '\0');
        }
    }

    void cancel() {
        pending = null;
        if (current == this) {
            current = null;
            notifications.cancel(NOTIFICATION);
        }
    }

    private void toast(int messageId) {
        Toast.makeText(activity.getApplicationContext(), messageId, Toast.LENGTH_SHORT).show();
    }

    private static char[] readCode(CharSequence text) {
        if (text == null || text.length() != 6) {
            return null;
        }
        char[] code = new char[6];
        for (int i = 0; i < code.length; i++) {
            char digit = text.charAt(i);
            if (digit < '0' || digit > '9') {
                Arrays.fill(code, '\0');
                return null;
            }
            code[i] = digit;
        }
        return code;
    }

    public static final class ReplyReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            WirelessPairingUi owner = current;
            if (owner == null || owner.pending == null || !owner.pending.equals(intent.getStringExtra(REQUEST))) {
                return;
            }
            Bundle reply = RemoteInput.getResultsFromIntent(intent);
            owner.submit(readCode(reply == null ? null : reply.getCharSequence(CODE)));
        }
    }
}
