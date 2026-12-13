package local.seransate;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputFilter;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyCharacterMap;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Objects;

public final class UiTreeActionActivity extends Activity {
    private static final String TAG = "UiTreeAction";
    private static final int MAX_NODES = 500;
    private static final int MAX_INPUT = 1000;
    private static Session pending;

    interface CloseListener {
        void closed(Activity activity, UiTreeReader.Result result);
    }

    private static final class Session {
        final int width;
        final CloseListener onClose;
        UiTreeReader.Result result;
        boolean busy;
        boolean usable = true;
        String status = "";
        UiTreeActionActivity activity;

        Session(int width, UiTreeReader.Result result, CloseListener onClose) {
            this.width = width;
            this.result = result;
            this.onClose = onClose;
        }
    }

    private Session session;
    private TextView count;
    private TextView status;
    private ListView list;
    private Button close;
    private boolean resumed;

    static boolean open(Context context, int width, UiTreeReader.Result result, CloseListener onClose) {
        if (pending != null) return false;
        pending = new Session(width, result, onClose);
        try {
            context.startActivity(intent(context));
            return true;
        } catch (RuntimeException error) {
            pending = null;
            Log.w(TAG, "Launch failed: " + error.getClass().getSimpleName());
            return false;
        }
    }

    private static Intent intent(Context context) {
        return new Intent(context, UiTreeActionActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        session = pending;
        if (session == null) {
            finish();
            return;
        }
        session.activity = this;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false);

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(10), dp(4), dp(10), dp(8));
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xff181412);
        background.setCornerRadius(dp(16));
        panel.setBackground(background);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText(R.string.ui_tree_action_title);
        title.setTextSize(18);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        close = new Button(this);
        close.setText(R.string.overlay_action_back);
        close.setOnClickListener(view -> finish());
        header.addView(close);
        panel.addView(header);
        count = new TextView(this);
        panel.addView(count);
        list = new ListView(this);
        panel.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        status = new TextView(this);
        panel.addView(status);

        FrameLayout frame = new FrameLayout(this);
        int width = Math.min(session.width, getResources().getDisplayMetrics().widthPixels);
        frame.addView(panel, new FrameLayout.LayoutParams(width, dp(360),
                Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        setContentView(frame);
        Log.i(TAG, "Opened package=" + session.result.packageName
                + " shown=" + Math.min(MAX_NODES, session.result.nodes.size())
                + " total=" + session.result.nodes.size());
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (session != null) render();
    }

    @Override protected void onPause() {
        super.onPause();
        resumed = false;
    }

    private void render() {
        List<UiTreeReader.Node> nodes = session.result.nodes;
        int shown = Math.min(nodes.size(), MAX_NODES);
        count.setText(nodes.size() > shown
                ? getString(R.string.ui_tree_action_truncated, shown, nodes.size())
                : getString(R.string.ui_tree_action_count, shown));
        list.setAdapter(new ArrayAdapter<UiTreeReader.Node>(this, android.R.layout.simple_list_item_1,
                nodes.subList(0, shown)) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                TextView row = (TextView) super.getView(position, convertView, parent);
                row.setText(nodeLabel(getItem(position)));
                row.setTextSize(14);
                return row;
            }
        });
        list.setOnItemClickListener((parent, row, index, id) -> {
            if (!session.busy && session.usable) choose(nodes.get(index));
        });
        list.setEnabled(!session.busy && session.usable);
        close.setEnabled(!session.busy);
        status.setText(session.status);
    }

    private String nodeLabel(UiTreeReader.Node node) {
        if (!node.password) return node.line;
        return "[" + node.index + "] " + node.className + " " + getString(R.string.ui_tree_action_password)
                + " " + node.coordinates();
    }

    private void choose(UiTreeReader.Node node) {
        if (node.x == null) {
            showStatus(getString(R.string.ui_tree_action_no_coordinates));
            return;
        }
        Log.i(TAG, "Selected index=" + node.index + " password=" + node.password);
        new AlertDialog.Builder(this).setTitle(R.string.ui_tree_action_title)
                .setItems(new CharSequence[] {getText(R.string.ui_tree_action_tap),
                        getText(R.string.ui_tree_action_text), getText(android.R.string.cancel)}, (dialog, which) -> {
                    if (which == 0) confirm(node, null);
                    else if (which == 1) edit(node);
                    else logCancel();
                }).setOnCancelListener(dialog -> logCancel()).show();
    }

    private void edit(UiTreeReader.Node node) {
        if (!node.editable && !node.password) {
            showStatus(getString(R.string.ui_tree_action_not_editable));
            return;
        }
        EditText field = new EditText(this);
        field.setSingleLine();
        field.setHint(R.string.ui_tree_action_text);
        field.setInputType(InputType.TYPE_CLASS_TEXT | (node.password
                ? InputType.TYPE_TEXT_VARIATION_PASSWORD : InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
        field.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        field.setFilters(new InputFilter[] {new InputFilter.LengthFilter(MAX_INPUT)});
        field.setSaveEnabled(false);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(R.string.ui_tree_action_text)
                .setView(field).setPositiveButton(android.R.string.ok, null)
                .setNegativeButton(android.R.string.cancel, (window, which) -> logCancel())
                .setOnCancelListener(window -> logCancel()).create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        field.requestFocus();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String input = field.getText().toString();
            if (input.isEmpty() || input.contains("%s") || input.indexOf('\n') >= 0
                    || input.indexOf('\r') >= 0 || input.indexOf('\t') >= 0
                    || KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)
                            .getEvents(input.toCharArray()) == null) {
                field.setError(getString(R.string.ui_tree_action_unsupported_text));
                return;
            }
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(field.getWindowToken(), 0);
            dialog.dismiss();
            confirm(node, input);
        });
    }

    private void confirm(UiTreeReader.Node node, String input) {
        String label = TextBoundaries.prefix(nodeLabel(node), 240);
        String message = getString(input == null ? R.string.ui_tree_action_confirm_tap
                        : R.string.ui_tree_action_confirm_text, label, node.coordinates());
        if (getPackageName().equals(node.packageName)) {
            message += "\n\n" + getString(R.string.ui_tree_action_own_app);
        }
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(R.string.ui_tree_action_confirm)
                .setMessage(message)
                .setPositiveButton(R.string.ui_tree_action_confirm, (window, which) -> execute(node, input))
                .setNegativeButton(android.R.string.cancel, (window, which) -> logCancel())
                .setOnCancelListener(window -> logCancel()).create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.show();
    }

    private void execute(UiTreeReader.Node node, String input) {
        if (session.busy || !session.usable) return;
        File su = RootPrivacySession.findSu();
        if (su == null) {
            showStatus(getString(R.string.ui_tree_action_root));
            Log.w(TAG, "Root unavailable");
            return;
        }
        if (!moveTaskToBack(true)) {
            showStatus(getString(R.string.ui_tree_action_target_changed));
            Log.w(TAG, "Could not return focus to target");
            return;
        }
        session.busy = true;
        showStatus(getString(R.string.ui_tree_action_running));
        Log.i(TAG, "Confirmed action=" + (input == null ? "tap" : "text")
                + " index=" + node.index + " at=" + node.coordinates() + " password=" + node.password);
        Context context = getApplicationContext();
        UiTreeReader.Result target = session.result;
        new Thread(() -> {
            String outcome;
            UiTreeReader.Result refreshed = null;
            try {
                perform(context, su, target, node, input);
                outcome = context.getString(input == null ? R.string.ui_tree_action_tapped
                        : R.string.ui_tree_action_typed, TextBoundaries.prefix(nodeLabel(node), 100));
                Log.i(TAG, "Executed action=" + (input == null ? "tap" : "text") + " index=" + node.index);
            } catch (IOException | RuntimeException error) {
                outcome = error instanceof IOException ? error.getMessage()
                        : context.getString(R.string.ui_tree_action_command_failed);
                Log.w(TAG, "Action failed: " + outcome);
            }
            try {
                refreshed = UiTreeReader.read(context);
                Log.i(TAG, "Refreshed package=" + refreshed.packageName + " nodes=" + refreshed.nodes.size());
            } catch (IOException error) {
                outcome += "\n" + context.getString(R.string.ui_tree_action_refresh_failed);
                Log.w(TAG, "Refresh failed: " + error.getClass().getSimpleName());
            }
            String resultMessage = outcome;
            UiTreeReader.Result next = refreshed;
            runOnUiThread(() -> {
                if (pending != session) return;
                session.status = resultMessage;
                session.usable = next != null;
                if (next != null) session.result = next;
                session.busy = false;
                restoreList(context, su);
            });
        }, "ui-tree-action").start();
    }

    private void restoreList(Context context, File su) {
        Handler main = new Handler(Looper.getMainLooper());
        // HyperOS can deny this app's background launch even with overlay permission.
        new Thread(() -> {
            try {
                UiTreeReader.resumeActionList(context, su);
            } catch (IOException error) {
                Log.w(TAG, "Root task restore failed");
                main.post(() -> {
                    if (pending != session) return;
                    try {
                        context.startActivity(intent(context));
                    } catch (RuntimeException denied) {
                        Log.w(TAG, "Task restore failed: " + denied.getClass().getSimpleName());
                    }
                });
            }
            main.postDelayed(this::checkListVisible, 700);
        }, "ui-tree-action-resume").start();
    }

    private void checkListVisible() {
        UiTreeActionActivity activity = session.activity;
        if (pending != session || activity == null || session.busy) return;
        if (activity.resumed) {
            Log.i(TAG, "Refreshed list visible");
        } else {
            Log.w(TAG, "Task stayed in background");
            Toast.makeText(activity, session.status, Toast.LENGTH_LONG).show();
            activity.finish();
        }
    }

    private static void perform(Context context, File su, UiTreeReader.Result target,
            UiTreeReader.Node node, String input) throws IOException {
        if (target.activity.isEmpty() || !target.packageName.equals(node.packageName)) {
            throw failure(context, R.string.ui_tree_action_target_changed);
        }
        long deadline = SystemClock.elapsedRealtime() + 2500;
        while (!UiTreeReader.hasFocus(context, su, target)) {
            if (SystemClock.elapsedRealtime() >= deadline) {
                throw failure(context, R.string.ui_tree_action_target_changed);
            }
            SystemClock.sleep(70);
        }

        UiTreeReader.Result current = UiTreeReader.read(context);
        UiTreeReader.Node match = findNode(current, node, false);
        if (match == null || !UiTreeReader.hasFocus(context, su, target)) {
            throw failure(context, R.string.ui_tree_action_target_changed);
        }
        String tap = "/system/bin/input tap " + node.x + " " + node.y;
        if (input == null) {
            UiTreeReader.input(context, su, tap);
            return;
        }
        if (!match.focused) {
            UiTreeReader.input(context, su, tap);
            current = UiTreeReader.read(context);
            UiTreeReader.Node focused = findNode(current, node, true);
            if (focused == null || !UiTreeReader.hasFocus(context, su, target)) {
                throw failure(context, R.string.ui_tree_action_focus_failed);
            }
        }
        String escaped = input.replace(" ", "%s").replace("'", "'\\''");
        UiTreeReader.input(context, su, "/system/bin/input text '" + escaped + "'");
    }

    private static UiTreeReader.Node findNode(UiTreeReader.Result current, UiTreeReader.Node target,
            boolean focusedOnly) {
        for (UiTreeReader.Node node : current.nodes) {
            if (!node.packageName.equals(target.packageName) || !node.className.equals(target.className)
                    || !node.resourceId.equals(target.resourceId) || node.password != target.password) continue;
            boolean samePosition = Objects.equals(node.x, target.x) && Objects.equals(node.y, target.y);
            if (focusedOnly) {
                if (node.focused && (samePosition || (!target.resourceId.isEmpty()
                        && node.index == target.index))) return node;
            } else if (samePosition && (node.password || (node.text.equals(target.text)
                    && node.description.equals(target.description)))) {
                return node;
            }
        }
        return null;
    }

    private static IOException failure(Context context, int resource) {
        return new IOException(context.getString(resource));
    }

    private void showStatus(String value) {
        session.status = value;
        status.setText(value);
    }

    private static void logCancel() {
        Log.i(TAG, "Cancelled");
    }

    @Override public void onBackPressed() {
        if (session != null && !session.busy) finish();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (session != null && session.activity == this) session.activity = null;
        if (session != null && pending == session && isFinishing()) {
            pending = null;
            session.onClose.closed(this, session.result);
            Log.i(TAG, "Closed");
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
