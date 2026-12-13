package local.seransate;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class UiTreeSearchActivity extends Activity {
    private static final String TAG = "UiTreeSearchActivity";
    private static Session pending;
    private Session session;

    interface CloseListener {
        void closed(Activity activity, String value, boolean submitted);
    }

    private static final class Session {
        final int width;
        final List<String> rows;

        final CloseListener onClose;
        String query;
        final boolean editing;
        final int redactions;
        String submitted;
        boolean discarded;

        Session(int width, List<String> rows, String query, boolean editing, int redactions,
                CloseListener onClose) {
            this.width = width;
            this.rows = rows;
            this.query = query;
            this.editing = editing;
            this.redactions = redactions;

            this.onClose = onClose;
        }
    }

    static void open(Context context, int width, List<String> rows, String query, boolean editing,
            int redactions,
            CloseListener onClose) {
        if (pending != null) return;
        pending = new Session(width, rows, query, editing, redactions, onClose);
        try {
            context.startActivity(new Intent(context, UiTreeSearchActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException error) {
            pending = null;
            Log.w(TAG, "Could not launch search: " + error.getClass().getSimpleName());
        }
    }

    static List<String> filter(List<String> rows, String query) {
        String needle = query.trim().toLowerCase(Locale.ROOT);
        if (needle.isEmpty()) return rows;
        List<String> matches = new ArrayList<>();
        for (String row : rows) {
            if (row.toLowerCase(Locale.ROOT).contains(needle)) matches.add(row);
        }
        return matches;
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        if (Build.VERSION.SDK_INT >= 33) {
            setRecentsScreenshotEnabled(false);
        }
        session = pending;
        if (session == null) {
            finish();
            return;
        }
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(10), dp(4), dp(10), dp(8));
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xff181412);
        background.setCornerRadius(dp(16));
        root.setBackground(background);

        EditText field = session.editing ? new StructureEditor(this) : new EditText(this);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        field.setSaveEnabled(false);
        if (session.editing) {
            createEditor(root, field);
        } else {
            createSearch(root, field);
        }
        field.setImeOptions(field.getImeOptions() | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        android.widget.FrameLayout frame = new android.widget.FrameLayout(this);
        int width = Math.min(session.width, getResources().getDisplayMetrics().widthPixels);
        frame.addView(root, new android.widget.FrameLayout.LayoutParams(width, dp(280),
                Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        setContentView(frame);
        field.requestFocus();
        Log.i(TAG, "Opened width=" + width + " editor=" + session.editing
                + " nodes=" + session.rows.size());
    }

    static String limitText(Context context, String value) {
        if (value.length() <= AnalysisProvider.MAX_TEXT_QUESTION_LENGTH) return value;
        int lines = 1;
        for (int i = 0; i < value.length(); i++) if (value.charAt(i) == '\n') lines++;
        String notice = context.getString(R.string.ui_tree_truncated, lines);
        int budget = AnalysisProvider.MAX_TEXT_QUESTION_LENGTH - notice.length() - 1;
        int end = value.lastIndexOf('\n', budget);
        String prefix = end < 0 ? TextBoundaries.prefix(value, budget) : value.substring(0, end);
        return prefix + "\n" + notice;
    }

    private EditText editor;

    private void createEditor(LinearLayout root, EditText field) {
        editor = field;
        TextView redactions = new TextView(this);
        redactions.setText(getString(R.string.ui_tree_redacted, session.redactions));
        root.addView(redactions);
        field.setSingleLine(false);
        field.setGravity(Gravity.TOP | Gravity.START);
        field.setHint(R.string.ui_tree_edit_hint);
        field.setContentDescription(getString(R.string.ui_tree_edit_hint));
        field.setText(session.query);
        field.setSelection(0);
        root.addView(field, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout actions = new LinearLayout(this);
        Button send = new Button(this);
        send.setText(R.string.ui_tree_send);
        send.setOnClickListener(v -> {
            String value = field.getText().toString();
            if (value.trim().isEmpty()) {
                field.setError(getString(R.string.ui_tree_edit_hint));
                return;
            }
            session.submitted = UiTreeWindow.redact(this, value).text;
            finish();
        });
        Button cancel = new Button(this);
        cancel.setText(R.string.ui_tree_edit_cancel);
        cancel.setOnClickListener(v -> {
            session.discarded = true;
            finish();
        });
        actions.addView(send);
        actions.addView(cancel);
        root.addView(actions);
    }

    private static final class StructureEditor extends EditText {
        StructureEditor(Context context) {
            super(context);
        }

        @Override public boolean onTextContextMenuItem(int id) {
            if (id != android.R.id.copy && id != android.R.id.cut) {
                return super.onTextContextMenuItem(id);
            }
            if (UiTreeWindow.copySelection(this) && id == android.R.id.cut) {
                getText().delete(Math.min(getSelectionStart(), getSelectionEnd()),
                        Math.max(getSelectionStart(), getSelectionEnd()));
            }
            return true;
        }
    }

    private void createSearch(LinearLayout root, EditText field) {
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        field.setSingleLine(true);
        field.setHint(R.string.ui_tree_search_hint);
        field.setImeOptions(EditorInfo.IME_ACTION_DONE);
        field.setText(session.query);
        field.setSelection(field.length());
        bar.addView(field, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button close = new Button(this);
        close.setText(R.string.ui_tree_search_close);
        close.setOnClickListener(view -> finish());
        bar.addView(close);
        root.addView(bar);

        TextView count = new TextView(this);
        root.addView(count);
        ListView results = new ListView(this);
        TextView empty = new TextView(this);
        empty.setText(R.string.ui_tree_no_match);
        root.addView(empty);
        root.addView(results, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        results.setEmptyView(empty);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1);
        results.setAdapter(adapter);
        Runnable render = () -> {
            List<String> matches = filter(session.rows, session.query);
            adapter.setNotifyOnChange(false);
            adapter.clear();
            adapter.addAll(matches);
            adapter.notifyDataSetChanged();
            results.setSelection(0);
            count.setText(getString(R.string.ui_tree_count, matches.size(), session.rows.size()));
            Log.i(TAG, "Filtered hits=" + matches.size() + " total=" + session.rows.size());
        };
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                session.query = s.toString();
                render.run();
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        render.run();
    }

    @Override public void onBackPressed() {
        finish();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (isChangingConfigurations() && editor != null) session.query = editor.getText().toString();
        else if (!isChangingConfigurations()) returnToCard();
    }

    private void returnToCard() {
        if (session != null && pending == session) {
            pending = null;
            String value = session.query;
            if (session.editing) {
                if (session.discarded) value = null;
                else if (session.submitted != null) value = session.submitted;
                else if (editor != null) value = UiTreeWindow.redact(this, editor.getText().toString()).text;
            }
            session.onClose.closed(this, value, session.submitted != null);
            Log.i(TAG, "Closed");
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
