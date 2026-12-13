package local.seransate;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.CheckBox;
import android.widget.FrameLayout;

/** Presents consent and hands the prepared text to Android. */
public final class AnalysisShareActivity extends Activity {
    private static final String TEXT = "shareText";
    private static final String DIRECT = "shareDirect";
    private static final String LANGUAGE = "shareLanguage";
    private static final String SKIP_NOTICE = "shareSkipNotice";
    private static final String READY = "shareReady";
    private static final String WAITING = "shareWaiting";
    private static final String LAUNCH_FAILED = "shareLaunchFailed";
    private static final int HANDOFF_REQUEST = 1;
    private AlertDialog notice;
    private CheckBox skip;
    private String text;
    private Context strings;
    private boolean direct;
    private boolean ready;
    private boolean waiting;
    private boolean launchFailed;

    static Intent intent(Context owner, String text, boolean direct, String language) {
        Intent intent = new Intent(owner, AnalysisShareActivity.class).putExtra(TEXT, text)
                .putExtra(DIRECT, direct).putExtra(LANGUAGE, language);
        if (!(owner instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return intent;
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Intent request = getIntent();
        text = request.getStringExtra(TEXT);
        if (text == null || text.isEmpty()) {
            finish();
            return;
        }
        direct = request.getBooleanExtra(DIRECT, false);
        strings = AnalysisShare.localized(this, request.getStringExtra(LANGUAGE));
        if (state != null && state.getBoolean(LAUNCH_FAILED)) {
            showFailure();
            return;
        }
        waiting = state != null && state.getBoolean(WAITING);
        if (waiting) return;
        SharedPreferences preferences = getSharedPreferences("appearance", MODE_PRIVATE);
        ready = preferences.getBoolean(SKIP_NOTICE, false) || state != null && state.getBoolean(READY);
        if (ready) return;

        AlertDialog.Builder dialog = new AlertDialog.Builder(this);
        skip = new CheckBox(dialog.getContext());
        skip.setText(strings.getString(R.string.share_skip_notice));
        if (state != null) skip.setChecked(state.getBoolean(SKIP_NOTICE));
        FrameLayout content = new FrameLayout(dialog.getContext());
        int padding = Math.round(24 * getResources().getDisplayMetrics().density);
        content.setPaddingRelative(padding, 0, padding, 0);
        content.addView(skip);
        notice = dialog.setTitle(strings.getString(direct ? R.string.share_dsh_go : R.string.share_result))
                .setMessage(strings.getString(R.string.share_privacy_message))
                .setView(content)
                .setNegativeButton(strings.getString(android.R.string.cancel), (view, which) -> finish())
                .setPositiveButton(strings.getString(direct ? R.string.share_dsh_go : R.string.share_result),
                        (view, which) -> {
                            if (skip.isChecked()) preferences.edit().putBoolean(SKIP_NOTICE, true).apply();
                            ready = true;
                        })
                .setOnCancelListener(view -> finish())
                .create();
        notice.show();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (skip != null) state.putBoolean(SKIP_NOTICE, skip.isChecked());
        state.putBoolean(READY, ready);
        state.putBoolean(WAITING, waiting);
        state.putBoolean(LAUNCH_FAILED, launchFailed);
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused && ready && !isFinishing()) {
            ready = false;
            send();
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == HANDOFF_REQUEST && waiting) finish();
    }

    @Override protected void onDestroy() {
        if (notice != null) notice.dismiss();
        super.onDestroy();
    }

    private void send() {
        Intent message = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text);
        if (direct) message.setPackage(AnalysisShare.DSH_GO_PACKAGE);
        try {
            // Keep the caller in the task while the resolver starts the selected app.
            waiting = true;
            startActivityForResult(direct ? message : Intent.createChooser(message, null), HANDOFF_REQUEST);
        } catch (ActivityNotFoundException | SecurityException | IllegalStateException failure) {
            waiting = false;
            showFailure();
        }
    }

    private void showFailure() {
        launchFailed = true;
        int message = direct ? R.string.share_dsh_go_failed : R.string.share_launch_failed;
        notice = new AlertDialog.Builder(this)
                .setMessage(strings.getString(message))
                .setPositiveButton(strings.getString(android.R.string.ok), (view, which) -> finish())
                .setOnCancelListener(view -> finish())
                .show();
    }
}
