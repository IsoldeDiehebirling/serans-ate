package local.seransate;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.provider.Settings;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Standalone floating window showing the accessibility tree of the foreground app.
 * Deliberately independent of OverlayService: no analysis state, no capture, no projection.
 *
 * The header drags the window. Text input is not offered here on purpose: Android hides
 * TYPE_APPLICATION_OVERLAY windows as soon as an IME appears, so search lives in the
 * small-window flow (FloatingCard -> UiTreeSearchActivity) instead.
 */
final class UiTreeWindow {
    private static final String TAG = "UiTreeWindow";
    private static final int SURFACE = 0xEB181412;
    private static final int STROKE = 0x17FFFFFF;
    private static final int INK = 0xfff2efe4;
    private static final int MUTED = 0xffafb5ab;
    private static final int ACCENT = 0xffd3c9ff;
    private static final int PANEL_WIDTH_DP = 300;
    private static final int MAX_CLIPBOARD_CHARS = 256 * 1024;
    private static final String REDACT_ON_SEND = "uiTreeRedactOnSend";

    private static UiTreeWindow active;

    private final Activity panelOwner;
    private final Context context;
    private final WindowManager manager;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LinearLayout root;
    private final TextView subtitle;
    private final TextView body;
    private final ViewConfiguration viewConfig;
    private boolean loading;
    private WindowManager.LayoutParams params;

    private UiTreeWindow(Context context, Activity panelOwner) {
        this.panelOwner = panelOwner;
        this.context = context;
        viewConfig = ViewConfiguration.get(context);
        manager = panelOwner == null ? context.getSystemService(WindowManager.class)
                : panelOwner.getWindowManager();

        root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(12), dp(14), dp(10));
        GradientDrawable panel = new GradientDrawable();
        panel.setColor(SURFACE);
        panel.setCornerRadius(dp(20));
        panel.setStroke(1, STROKE);
        root.setBackground(panel);

        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView handle = new TextView(context);
        handle.setText("\u283F");
        handle.setTextColor(ACCENT);
        handle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        handle.setPadding(0, 0, dp(6), 0);
        handle.setContentDescription(context.getString(R.string.ui_tree_drag));
        header.addView(handle);

        TextView title = new TextView(context);
        title.setText(R.string.ui_tree_title);
        title.setTextColor(INK);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        title.setTypeface(title.getTypeface(), android.graphics.Typeface.BOLD);
        LinearLayout.LayoutParams titleParams =
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        header.addView(title, titleParams);

        TextView close = pill(context, "×", MUTED);
        close.setContentDescription(context.getString(R.string.overlay_close_window));
        close.setOnClickListener(v -> hide());
        header.addView(close, new LinearLayout.LayoutParams(dp(30), dp(30)));
        root.addView(header);
        attachDrag(handle);
        attachDrag(title);

        subtitle = new TextView(context);
        subtitle.setText(R.string.ui_tree_subtitle);
        subtitle.setTextColor(MUTED);
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        subtitle.setPadding(0, dp(2), 0, dp(6));
        root.addView(subtitle);

        ScrollView scroller = new ScrollView(context);
        body = new TextView(context) {
            @Override public boolean onTextContextMenuItem(int id) {
                if (id != android.R.id.copy) return super.onTextContextMenuItem(id);
                copySelection(this);
                return true;
            }
        };
        body.setTextColor(INK);
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        body.setLineSpacing(0f, 1.15f);
        body.setTextIsSelectable(true);
        scroller.addView(body);
        LinearLayout.LayoutParams scrollParams =
                new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(200));
        root.addView(scroller, scrollParams);

        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);
        actions.setPadding(0, dp(8), 0, 0);

        TextView refresh = pill(context, context.getString(R.string.ui_tree_refresh), INK);
        refresh.setOnClickListener(v -> load());
        actions.addView(refresh, new LinearLayout.LayoutParams(dp(64), dp(30)));

        TextView copy = pill(context, context.getString(R.string.ui_tree_copy), INK);
        copy.setOnClickListener(v -> copyBody());
        LinearLayout.LayoutParams copyParams = new LinearLayout.LayoutParams(dp(64), dp(30));
        copyParams.leftMargin = dp(8);
        actions.addView(copy, copyParams);
        root.addView(actions);
    }

    static void show(Activity activity) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        boolean overlayAllowed = Settings.canDrawOverlays(activity);
        Activity panelOwner = overlayAllowed ? null : activity;
        if (active != null && active.panelOwner == panelOwner) {
            active.load();
            return;
        }
        hide();
        UiTreeWindow window = new UiTreeWindow(
                overlayAllowed ? activity.getApplicationContext() : activity, panelOwner);
        window.root.setMinimumHeight(window.dp(180));
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                window.dp(PANEL_WIDTH_DP),
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayAllowed ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_SECURE,
                android.graphics.PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        int screenWidth = activity.getResources().getDisplayMetrics().widthPixels;
        params.x = Math.max(0, (screenWidth - window.dp(PANEL_WIDTH_DP)) / 2);
        params.y = window.dp(96);
        params.setTitle(TAG);
        window.params = params;
        window.root.addOnLayoutChangeListener((view, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> Log.i(TAG,
                "layout " + view.getWidth() + "x" + view.getHeight()
                        + " at " + params.x + "," + params.y
                        + " attached=" + view.isAttachedToWindow()));
        window.root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {
                Log.i(TAG, "attached to window");
            }

            @Override public void onViewDetachedFromWindow(View view) {
                if (active == window) active = null;
                Log.i(TAG, "detached from window");
            }
        });
        try {
            window.manager.addView(window.root, params);
            Log.i(TAG, "addView returned (" + (overlayAllowed ? "overlay" : "activity panel") + ")");
        } catch (RuntimeException denied) {
            Log.e(TAG, "addView failed", denied);
            Toast.makeText(activity, R.string.ui_tree_window_failed, Toast.LENGTH_SHORT).show();
            return;
        }
        active = window;
        window.load();
    }

    static void hidePanel(Activity activity) {
        if (active != null && active.panelOwner == activity) hide();
    }

    static boolean hide() {
        UiTreeWindow window = active;
        if (window == null) return false;
        active = null;
        try {
            window.manager.removeViewImmediate(window.root);
        } catch (IllegalArgumentException alreadyGone) {
            // The system already detached this window.
        }
        return true;
    }

    private void load() {
        if (loading) return;
        loading = true;
        subtitle.setText(R.string.ui_tree_subtitle);
        body.setText("…");
        new Thread(() -> {
            String text;
            String head;
            try {
                UiTreeReader.Result result = UiTreeReader.read(context);
                head = result.packageName + " / " + result.activity
                        + "  ·  " + result.rows.size();
                text = result.rows.isEmpty() ? context.getString(R.string.ui_tree_empty)
                        : redact(context, String.join("\n", result.rows)).text;
                Log.i(TAG, "loaded nodes=" + result.nodes.size() + " rows=" + result.rows.size());
            } catch (Exception error) {
                Log.w(TAG, "accessibility read failed: " + error.getClass().getSimpleName());
                head = context.getString(R.string.ui_tree_dump);
                text = error instanceof java.io.IOException ? error.getMessage() : head;
            }
            final String finalHead = head;
            final String finalText = text;
            main.post(() -> {
                if (active != this) return;
                loading = false;
                subtitle.setText(finalHead);
                body.setText(finalText);
            });
        }, "ui-tree-read").start();
    }

    private void attachDrag(View handle) {
        handle.setOnTouchListener(new View.OnTouchListener() {
            private float downX;
            private float downY;
            private int startX;
            private int startY;
            private boolean moved;

            @Override
            public boolean onTouch(View view, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = event.getRawX();
                        downY = event.getRawY();
                        startX = params == null ? 0 : params.x;
                        startY = params == null ? 0 : params.y;
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float dx = event.getRawX() - downX;
                        float dy = event.getRawY() - downY;
                        if (!moved && Math.abs(dx) + Math.abs(dy) < viewConfig.getScaledTouchSlop()) {
                            return true;
                        }
                        moved = true;
                        moveTo(startX + Math.round(dx), startY + Math.round(dy));
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    private void moveTo(int x, int y) {
        if (params == null) return;
        int screenWidth = context.getResources().getDisplayMetrics().widthPixels;
        int screenHeight = context.getResources().getDisplayMetrics().heightPixels;
        int maxX = Math.max(0, screenWidth - root.getWidth());
        int maxY = Math.max(0, screenHeight - root.getHeight());
        params.x = Math.max(0, Math.min(x, maxX));
        params.y = Math.max(0, Math.min(y, maxY));
        try {
            manager.updateViewLayout(root, params);
        } catch (RuntimeException ignored) {
            // Window was detached mid-drag.
        }
    }

    private void copyBody() {
        if (loading) return;
        CharSequence text = body.getText();
        if (text == null || text.length() == 0) return;
        if (copyText(context, R.string.ui_tree_title, redact(context, text.toString()).text)) {
            Toast.makeText(context, R.string.ui_tree_copy, Toast.LENGTH_SHORT).show();
        }
    }

    static boolean redactionEnabled(Context context) {
        return context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
                .getBoolean(REDACT_ON_SEND, true);
    }

    static void setRedactionEnabled(Context context, boolean enabled) {
        context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
                .edit().putBoolean(REDACT_ON_SEND, enabled).apply();
    }

    static UiTreeDigest.Redaction redact(Context context, String value) {
        return UiTreeDigest.redact(value, redactionEnabled(context));
    }

    static boolean copySelection(TextView field) {
        int start = Math.min(field.getSelectionStart(), field.getSelectionEnd());
        int end = Math.max(field.getSelectionStart(), field.getSelectionEnd());
        if (start < 0 || start == end) return false;
        Context context = field.getContext();
        // Check the whole draft so a partial selection cannot bypass masking.
        UiTreeDigest.Redaction safe = UiTreeDigest.redact(field.getText().toString(),
                redactionEnabled(context), start, end);
        return copyText(context, R.string.ui_tree_title, safe.text);
    }

    static boolean copyText(Context context, int label, CharSequence text) {
        if (text.length() > MAX_CLIPBOARD_CHARS) {
            Toast.makeText(context, R.string.ui_tree_copy_too_large, Toast.LENGTH_SHORT).show();
            return false;
        }
        ClipboardManager clipboard = context.getSystemService(ClipboardManager.class);
        if (clipboard != null) {
            ClipData clip = ClipData.newPlainText(context.getString(label), text.toString());
            PersistableBundle extras = new PersistableBundle();
            extras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true);
            clip.getDescription().setExtras(extras);
            try {
                clipboard.setPrimaryClip(clip);
                return true;
            } catch (RuntimeException error) {
                Log.w(TAG, "Clipboard write failed: " + error.getClass().getSimpleName());
            }
        }
        Toast.makeText(context, R.string.ui_tree_copy_failed, Toast.LENGTH_SHORT).show();
        return false;
    }

    private static TextView pill(Context context, String label, int color) {
        TextView view = new TextView(context);
        view.setText(label);
        view.setTextColor(color);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        view.setGravity(Gravity.CENTER);
        GradientDrawable background = new GradientDrawable();
        background.setColor(0x14FFFFFF);
        background.setCornerRadius(dp(context, 15));
        background.setStroke(1, STROKE);
        view.setBackground(background);
        return view;
    }

    private static int dp(Context context, int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP,
                value, context.getResources().getDisplayMetrics()));
    }

    private int dp(int value) {
        return dp(context, value);
    }
}
