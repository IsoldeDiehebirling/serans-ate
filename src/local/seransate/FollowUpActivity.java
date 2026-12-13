package local.seransate;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.SurfaceControlViewHost;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.Consumer;
import java.util.function.IntSupplier;

/** A keyboard-capable editor in a temporary task above the current app. */
public final class FollowUpActivity extends Activity {
    static final String RETURN_CARD = "followUpReturnCard";
    private static final String REQUEST_ID = "followUpRequest";
    private static Request pending;
    private Request request;
    private AlertDialog editor;
    private SurfaceControlViewHost editorHost;
    private EditText input;
    private TextView inlineError;
    private boolean destroying;

    static boolean editing(FloatingCard card) {
        return pending != null && pending.card == card;
    }

    static Request open(Activity owner, FloatingCard card, IntSupplier blockedReason, Consumer<String> complete) {
        Request request = new Request(owner, card, blockedReason, complete);
        pending = request;
        try {
            owner.getSharedPreferences("appearance", MODE_PRIVATE).edit().putString(RETURN_CARD,
                    card.isCompatibility() ? "compatibility" : "strict").apply();
            owner.startActivity(new Intent(owner, FollowUpActivity.class).putExtra(REQUEST_ID, request.id).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
            card.setVisibility(View.INVISIBLE);
            request.awaitLaunch();
        } catch (RuntimeException failure) {
            request.deliver(null);
            throw failure;
        }
        return request;
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        request = pending;
        if (request == null || !request.id.equals(getIntent().getStringExtra(REQUEST_ID))) {
            if (request == null && getSharedPreferences("appearance", MODE_PRIVATE).contains(RETURN_CARD)) {
                startActivity(new Intent(this, ProbeActivity.class).addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            }
            request = null;
            finish();
            return;
        }
        request.activity = this;
        if (StrictSurfaceProtection.isSupported()) showStrictEditor();
        else showCaptureOptions();
    }

    private void showCaptureOptions() {
        editor = new AlertDialog.Builder(this)
                .setTitle(R.string.followup_capture_title)
                .setMessage(R.string.followup_capture_message)
                .setNegativeButton(R.string.overlay_action_cancel, (dialog, which) -> finish())
                .setNeutralButton(R.string.followup_capture_protected, (dialog, which) -> showDialogEditor(true))
                .setPositiveButton(R.string.followup_capture_visible, (dialog, which) -> showDialogEditor(false))
                .setOnCancelListener(dialog -> finish())
                .create();
        editor.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        editor.show();
    }

    private EditText newInput(Context context) {
        EditText field = new EditText(context);
        field.setHint(R.string.overlay_question_hint);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        field.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING | EditorInfo.IME_ACTION_SEND
                | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        field.setOnEditorActionListener((v, action, key) -> {
            if (key != null && key.getKeyCode() == KeyEvent.KEYCODE_ENTER) {
                if (key.getAction() == KeyEvent.ACTION_DOWN && key.getRepeatCount() == 0) submitQuestion();
                return true;
            }
            if (action != EditorInfo.IME_ACTION_SEND) return false;
            submitQuestion();
            return true;
        });
        field.setSaveEnabled(false);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        if (Build.VERSION.SDK_INT >= 34) {
            field.setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES);
        }
        field.setMaxLines(4);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(2000)});
        return field;
    }

    private void showDialogEditor(boolean secure) {
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        input = newInput(builder.getContext());
        editor = builder.setTitle(R.string.overlay_action_ask_again).setView(input)
                .setNegativeButton(R.string.overlay_action_cancel, null)
                .setPositiveButton(R.string.overlay_action_send, null).create();
        Window window = editor.getWindow();
        if (secure) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        editor.setOnDismissListener(ignored -> finish());
        editor.show();
        input.requestFocus();
        editor.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(ignored -> submitQuestion());
    }

    private void submitQuestion() {
        if (isFinishing() || request == null || request.complete == null) return;
        String question = input.getText().toString().trim();
        int blocked = request.blockedReason.getAsInt();
        if (question.isEmpty()) showInputError(R.string.overlay_question_required);
        else if (blocked != 0) showInputError(blocked);
        else {
            request.deliver(question);
            finish();
        }
    }

    private void showInputError(int message) {
        if (inlineError == null) {
            input.setError(getString(message));
        } else {
            inlineError.setText(message);
            inlineError.setVisibility(View.VISIBLE);
        }
    }

    private void showStrictEditor() {
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        FrameLayout root = new FrameLayout(this);
        SurfaceView surface = new SurfaceView(this);
        surface.setZOrderOnTop(true);
        surface.getHolder().setFormat(PixelFormat.TRANSLUCENT);
        surface.setFocusableInTouchMode(true);

        int width = Math.min(dp(420), getResources().getDisplayMetrics().widthPixels - dp(32));
        int height = dp(208);
        root.addView(surface, new FrameLayout.LayoutParams(width, height, Gravity.CENTER));
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets safe = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return insets;
        });
        root.setOnClickListener(ignored -> finish());
        surface.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(SurfaceHolder holder) {
                if (destroying || isFinishing()) return;
                if (StrictSurfaceProtection.exclude(surface) != StrictSurfaceProtection.Outcome.EXCLUDED) {
                    useCaptureOptions(root);
                    return;
                }
                try {
                    editorHost = new SurfaceControlViewHost(FollowUpActivity.this, getDisplay(), surface.getHostToken());
                    editorHost.setView(buildPanel(), width, height);
                    SurfaceControlViewHost.SurfacePackage child = editorHost.getSurfacePackage();
                    if (child == null || StrictSurfaceProtection.exclude(child.getSurfaceControl())
                            != StrictSurfaceProtection.Outcome.EXCLUDED) {
                        if (child != null) child.release();
                        useCaptureOptions(root);
                        return;
                    }
                    surface.setChildSurfacePackage(child);
                    surface.requestFocus();
                    input.requestFocus();
                    showEmbeddedKeyboard(input, 8);
                    Log.i("FollowUp", "Editor presented with capture exclusion");
                } catch (RuntimeException failure) {
                    Log.w("FollowUp", "Unable to host the excluded editor", failure);
                    useCaptureOptions(root);
                }
            }

            @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {}

            @Override public void surfaceDestroyed(SurfaceHolder holder) {
                releaseEditorHost();
            }
        });
        setContentView(root);
    }

    private void showEmbeddedKeyboard(EditText field, int remaining) {
        field.postDelayed(() -> {
            if (editorHost == null || input != field || isFinishing()) return;
            InputMethodManager keyboard = getSystemService(InputMethodManager.class);
            if (keyboard == null) return;
            if (field.hasWindowFocus() && keyboard.isActive(field)
                    && keyboard.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)) return;
            if (remaining > 0) showEmbeddedKeyboard(field, remaining - 1);
        }, 55L);
    }

    private void useCaptureOptions(FrameLayout root) {
        releaseEditorHost();
        root.post(() -> {
            if (destroying || isFinishing()) return;
            root.removeAllViews();
            showCaptureOptions();
        });
    }

    private LinearLayout buildPanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(18), dp(15), dp(18), dp(10));
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(dp(18));
        background.setColor(Color.rgb(248, 243, 234));
        background.setStroke(dp(1), Color.rgb(210, 194, 179));
        panel.setBackground(background);
        TextView title = new TextView(this);
        title.setText(R.string.overlay_action_ask_again);
        title.setTextColor(Color.rgb(40, 31, 24));
        title.setTextSize(22);
        panel.addView(title);
        input = newInput(this);
        panel.addView(input, new LinearLayout.LayoutParams(-1, 0, 1));
        inlineError = new TextView(this);
        inlineError.setTextColor(Color.rgb(139, 38, 35));
        inlineError.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        inlineError.setVisibility(View.GONE);
        panel.addView(inlineError);
        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.END);
        Button cancel = new Button(this);
        cancel.setText(R.string.overlay_action_cancel);
        cancel.setOnClickListener(ignored -> finish());
        actions.addView(cancel);
        Button send = new Button(this);
        send.setText(R.string.overlay_action_send);
        send.setOnClickListener(ignored -> submitQuestion());
        actions.addView(send);
        panel.addView(actions);
        return panel;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void releaseEditorHost() {
        if (editorHost != null) {
            editorHost.release();
            editorHost = null;
        }
        inlineError = null;
    }

    @Override protected void onStop() {
        super.onStop();
        if (request != null && !isChangingConfigurations() && !isFinishing()) request.cancel();
    }

    @Override protected void onDestroy() {
        destroying = true;
        try {
            releaseEditorHost();
            if (editor != null) {
                editor.setOnDismissListener(null);
                editor.dismiss();
            }
        } finally {
            if (request != null && request.activity == this) {
                request.activity = null;
                if (isChangingConfigurations()) request.awaitLaunch();
                else request.deliver(null);
            }
            super.onDestroy();
        }
    }

    static final class Request {
        private final String id = java.util.UUID.randomUUID().toString();
        private final Context app;
        private final FloatingCard card;
        private final IntSupplier blockedReason;
        private Consumer<String> complete;
        private FollowUpActivity activity;

        Request(Context owner, FloatingCard card, IntSupplier blockedReason, Consumer<String> complete) {
            app = owner.getApplicationContext();
            this.card = card;
            this.blockedReason = blockedReason;
            this.complete = complete;
        }

        private void deliver(String question) {
            if (complete == null) return;
            Consumer<String> callback = complete;
            complete = null;
            activity = null;
            if (pending == this) {
                pending = null;
                app.getSharedPreferences("appearance", MODE_PRIVATE).edit().remove(RETURN_CARD).apply();
                if (OverlayService.owns(card)) card.setVisibility(View.VISIBLE);
            }
            callback.accept(question);
        }

        void cancel() {
            try {
                if (activity != null) activity.finish();
            } finally {
                deliver(null);
            }
        }

        void awaitLaunch() {
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                if (complete != null && activity == null) {
                    cancel();
                    android.widget.Toast.makeText(app, R.string.overlay_question_unavailable,
                            android.widget.Toast.LENGTH_SHORT).show();
                }
            }, 2500L);
        }
    }
}
