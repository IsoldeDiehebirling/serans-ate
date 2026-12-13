package local.seransate;

import android.animation.ValueAnimator;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.PathInterpolator;
import android.widget.Button;

import java.util.Collections;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** The optional floating entry point owned by the overlay service. */
final class FloatingIsland {
    private static final String TAG = "SeransFloatingIsland";
    private static final int INK = 0xfff5ede0;
    private static final int ACCENT = 0xffedbc87;
    private static final int HIT_SIZE = 48;
    private static final float BALL_IDLE_ALPHA = .35f;
    private static final String POSITION_X = "overlayEntranceX";
    private static final String POSITION_Y = "overlayEntranceY";
    private static final PathInterpolator EASE_OUT = new PathInterpolator(0.20f, 0.75f, 0.25f, 1f);

    private final Context owner;
    private final WindowManager windows;
    private final KeyguardManager keyguard;
    private final PowerManager power;
    private final BooleanSupplier reduceMotion;
    private final SharedPreferences preferences;
    private final Consumer<OverlayEntrance.Action> action;
    private final Runnable openSettings;
    private final Runnable disable;
    private final Runnable attachFailed;
    private final BroadcastReceiver lockChanges = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            screenOff = Intent.ACTION_SCREEN_OFF.equals(intent.getAction());
            refresh();
        }
    };

    private Button shortcut;
    private AlertDialog menu;
    private OverlayEntrance.Mode mode = OverlayEntrance.Mode.OFF;
    private boolean failed;
    private int statusColor = 0xffa7aaa3;
    private boolean analyzing;
    private boolean receiverRegistered;
    private boolean screenOff;
    private boolean windowOpen;
    private boolean suspended;
    private boolean opening;

    FloatingIsland(Context owner, WindowManager windows, SharedPreferences preferences, BooleanSupplier reduceMotion,
            Consumer<OverlayEntrance.Action> action, Runnable openSettings, Runnable disable, Runnable attachFailed) {
        this.owner = owner;
        this.windows = windows;
        this.keyguard = owner.getSystemService(KeyguardManager.class);
        this.power = owner.getSystemService(PowerManager.class);
        this.reduceMotion = reduceMotion;
        this.preferences = preferences;
        this.action = action;
        this.openSettings = openSettings;
        this.disable = disable;
        this.attachFailed = attachFailed;
    }

    void setMode(OverlayEntrance.Mode mode) {
        if (this.mode != mode) {
            removeShortcut();
            failed = false;
            this.mode = mode;
        }
        if (mode.floating()) {
            registerLockChanges();
        } else {
            unregisterLockChanges();
        }
        refresh();
    }

    void setStatus(int color, boolean analyzing) {
        if (statusColor == color && this.analyzing == analyzing) return;
        statusColor = color;
        this.analyzing = analyzing;
        if (shortcut instanceof EntranceBall) shortcut.invalidate();
    }

    void relayout() {
        if (shortcut instanceof EntranceBall) ((EntranceBall) shortcut).restorePosition();
    }

    void setWindowOpen(boolean windowOpen) {
        this.windowOpen = windowOpen;
        refresh();
    }

    void setSuspended(boolean suspended) {
        this.suspended = suspended;
        refresh();
    }

    void refresh() {
        if (!canShow()) {
            removeShortcut();
            return;
        }
        if (!opening && shortcut == null) {
            showShortcut();
        }
    }

    void release() {
        setMode(OverlayEntrance.Mode.OFF);
    }

    private boolean canShow() {
        return mode.floating() && !failed && !windowOpen && !suspended && !screenOff && power.isInteractive()
                && !keyguard.isKeyguardLocked() && Settings.canDrawOverlays(owner);
    }

    private void registerLockChanges() {
        if (receiverRegistered) {
            return;
        }
        screenOff = !power.isInteractive();
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        if (Build.VERSION.SDK_INT >= 33) {
            owner.registerReceiver(lockChanges, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            owner.registerReceiver(lockChanges, filter);
        }
        receiverRegistered = true;
    }

    private void unregisterLockChanges() {
        if (receiverRegistered) {
            owner.unregisterReceiver(lockChanges);
            receiverRegistered = false;
        }
    }

    private void showShortcut() {
        boolean ball = mode == OverlayEntrance.Mode.BALL;
        WindowManager.LayoutParams layout = new WindowManager.LayoutParams(
                ball ? dp(HIT_SIZE) : WindowManager.LayoutParams.WRAP_CONTENT, dp(HIT_SIZE),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        Button view = ball ? new EntranceBall(layout, availableTravel()) : createCapsule();
        boolean animate = !ball && animationsEnabled();
        if (animate) {
            view.setAlpha(0f);
            view.setTranslationY(-dp(5));
        }
        if (ball) {
            layout.gravity = Gravity.TOP | Gravity.LEFT;
            ((EntranceBall) view).placeAtSavedPosition();
        } else {
            layout.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            layout.y = dp(7);
        }
        layout.setFitInsetsTypes(WindowInsets.Type.statusBars() | WindowInsets.Type.displayCutout()
                | WindowInsets.Type.navigationBars());
        layout.setFitInsetsIgnoringVisibility(true);
        layout.setTitle(owner.getString(R.string.overlay_entrance_title));
        view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View attached) {}

            @Override public void onViewDetachedFromWindow(View detached) {
                if (shortcut != detached) return;
                shortcut = null;
                if (detached instanceof EntranceBall) ((EntranceBall) detached).release();
                detached.animate().cancel();
                recordAttachFailure("Floating entrance was detached by Android", null);
            }
        });
        try {
            windows.addView(view, layout);
            shortcut = view;
            if (animate) {
                view.animate().alpha(1f).translationY(0f).setDuration(175L).setInterpolator(EASE_OUT).start();
            }
        } catch (WindowManager.BadTokenException | WindowManager.InvalidDisplayException | SecurityException ex) {
            recordAttachFailure("Could not attach floating entrance", ex);
        }
    }

    private void recordAttachFailure(String message, RuntimeException error) {
        if (failed) return;
        failed = true;
        Log.w(TAG, message, error);
        removeShortcut();
        attachFailed.run();
    }

    private Rect availableTravel() {
        android.view.WindowMetrics metrics = windows.getCurrentWindowMetrics();
        Insets insets = metrics.getWindowInsets().getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
        Rect bounds = metrics.getBounds();
        return new Rect(0, 0, Math.max(0, bounds.width() - insets.left - insets.right - dp(HIT_SIZE)),
                Math.max(0, bounds.height() - insets.top - insets.bottom - dp(HIT_SIZE)));
    }

    private float savedPosition(String key, float fallback) {
        float value = preferences.getFloat(key, fallback);
        return Float.isFinite(value) ? Math.max(0, Math.min(1, value)) : fallback;
    }

    private Button createCapsule() {
        Button view = new Button(owner);
        view.setText(R.string.overlay_privacy_window);
        view.setTextColor(INK);
        view.setTextSize(13);
        view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        view.setLetterSpacing(0.035f);
        view.setAllCaps(false);
        view.setSingleLine(true);
        view.setGravity(Gravity.CENTER);
        view.setMinimumWidth(dp(108));
        view.setPaddingRelative(dp(14), 0, dp(14), 0);
        view.setBackgroundTintList(null);
        view.setStateListAnimator(null);
        view.setForceDarkAllowed(false);
        view.setContentDescription(owner.getString(R.string.overlay_entrance_open));

        GradientDrawable shell = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xff3b2c26, 0xff211915});
        shell.setCornerRadius(dp(24));
        shell.setStroke(dp(1), 0xff755846);
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(0x42edbc87), shell, null));
        view.setCompoundDrawablesRelativeWithIntrinsicBounds(new WindowMark(dp(17)), null, null, null);
        view.setCompoundDrawablePadding(dp(7));
        view.setOnClickListener(clicked -> animateOpen(view));
        view.setOnLongClickListener(clicked -> showMenu());
        return view;
    }

    private void animateOpen(Button view) {
        if (view != shortcut || opening || !canShow()) {
            refresh();
            return;
        }
        opening = true;
        if (!animationsEnabled()) {
            completeOpen(view);
            return;
        }
        view.animate()
                .alpha(0f).scaleX(0.91f).scaleY(0.91f).translationY(dp(7))
                .setDuration(145L).setInterpolator(EASE_OUT)
                .withEndAction(() -> completeOpen(view))
                .start();
    }

    private boolean animationsEnabled() {
        return !reduceMotion.getAsBoolean() && ValueAnimator.areAnimatorsEnabled();
    }

    private void completeOpen(Button view) {
        if (view != shortcut || !canShow()) {
            refresh();
            return;
        }
        detachShortcut();
        try {
            action.accept(OverlayEntrance.Action.OPEN);
        } finally {
            opening = false;
            refresh();
        }
    }

    private void removeShortcut() {
        opening = false;
        if (menu != null) menu.dismiss();
        detachShortcut();
    }

    private void detachShortcut() {
        Button view = shortcut;
        if (view == null) {
            return;
        }
        shortcut = null;
        if (view instanceof EntranceBall) ((EntranceBall) view).release();
        view.animate().cancel();
        try {
            windows.removeViewImmediate(view);
        } catch (IllegalArgumentException ex) {
            Log.d(TAG, "Shortcut already detached", ex);
        }
    }

    private int dp(int value) {
        return Math.round(value * owner.getResources().getDisplayMetrics().density);
    }

    private boolean showMenu() {
        if (shortcut == null || !canShow() || menu != null || opening) return false;
        if (shortcut instanceof EntranceBall) {
            ((EntranceBall) shortcut).release();
            shortcut.setAlpha(BALL_IDLE_ALPHA);
        }
        String[] choices = {
                owner.getString(R.string.entrance_analyze), owner.getString(R.string.entrance_captions),
                owner.getString(R.string.entrance_audio), owner.getString(R.string.entrance_open_app),
                owner.getString(R.string.entrance_remove)
        };
        AlertDialog dialog = new AlertDialog.Builder(owner).setTitle(R.string.entrance_menu)
                .setItems(choices, (selected, index) -> {
                    if (menu != selected || !canShow()) return;
                    menu = null;
                    selected.dismiss();
                    switch (index) {
                        case 0: action.accept(OverlayEntrance.Action.ANALYZE); break;
                        case 1: action.accept(OverlayEntrance.Action.CAPTIONS); break;
                        case 2: action.accept(OverlayEntrance.Action.AUDIO); break;
                        case 3: openSettings.run(); break;
                        case 4: disable.run(); break;
                        default: break;
                    }
                }).setNegativeButton(android.R.string.cancel, null).create();
        if (dialog.getWindow() == null) return false;
        dialog.getWindow().setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
        dialog.setOnDismissListener(ignored -> { if (menu == dialog) menu = null; });
        menu = dialog;
        try {
            dialog.show();
            return true;
        } catch (WindowManager.BadTokenException | WindowManager.InvalidDisplayException | SecurityException error) {
            if (menu == dialog) menu = null;
            recordAttachFailure("Could not show entrance menu", error);
            return false;
        }
    }

    private final class EntranceBall extends Button {
        private final WindowManager.LayoutParams layout;
        private final Rect travel;
        private final EntranceGesture gesture = new EntranceGesture(ViewConfiguration.get(owner).getScaledTouchSlop(), dp(24));
        private final Paint marks = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF ring = new RectF();
        private long downAt;
        private long heldAt;
        private float downX;
        private float downY;
        private int startX;
        private int startY;
        private boolean touching;
        private ValueAnimator snap;
        private final Runnable hold = () -> {
            if (!touching || !gesture.hold()) return;
            heldAt = SystemClock.uptimeMillis();
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            invalidate();
        };

        EntranceBall(WindowManager.LayoutParams layout, Rect travel) {
            super(owner);
            this.layout = layout;
            this.travel = travel;
            setMinWidth(0);
            setMinHeight(0);
            setPadding(0, 0, 0, 0);
            setStateListAnimator(null);
            setBackgroundTintList(null);
            setForceDarkAllowed(false);
            GradientDrawable shape = new GradientDrawable();
            shape.setShape(GradientDrawable.OVAL);
            shape.setColor(0xff211915);
            shape.setStroke(dp(1), 0xff776454);
            setBackground(new InsetDrawable(new RippleDrawable(ColorStateList.valueOf(0x42edbc87), shape, null), dp(4)));
            setAlpha(BALL_IDLE_ALPHA);
            setContentDescription(owner.getString(R.string.entrance_accessibility));
            setOnClickListener(clicked -> animateOpen(this));
            setOnLongClickListener(clicked -> showMenu());
            setFocusable(true);
        }

        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.addAction(new AccessibilityNodeInfo.AccessibilityAction(R.id.entrance_analyze_action,
                    owner.getString(R.string.entrance_analyze)));
            info.addAction(new AccessibilityNodeInfo.AccessibilityAction(R.id.entrance_menu_action,
                    owner.getString(R.string.entrance_menu)));
        }

        @Override public boolean performAccessibilityAction(int id, Bundle arguments) {
            if (id == R.id.entrance_analyze_action) {
                if (shortcut != this || opening || menu != null || !canShow()) return false;
                release();
                setAlpha(BALL_IDLE_ALPHA);
                action.accept(OverlayEntrance.Action.ANALYZE);
                return true;
            }
            if (id == R.id.entrance_menu_action) return showMenu();
            return super.performAccessibilityAction(id, arguments);
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (opening || menu != null || !canShow()) return false;
                    cancelSnap();
                    travel.set(availableTravel());
                    touching = true;
                    gesture.start();
                    downAt = event.getEventTime();
                    downX = event.getRawX();
                    downY = event.getRawY();
                    startX = layout.x;
                    startY = layout.y;
                    setAlpha(1f);
                    setPressed(true);
                    postDelayed(hold, EntranceGesture.LONG_PRESS_MS);
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (touching) track(event);
                    break;
                case MotionEvent.ACTION_UP:
                    if (!touching) break;
                    track(event);
                    if (!touching) break;
                    EntranceGesture.Release result = gesture.release(event.getEventTime() - downAt);
                    clearPress();
                    setAlpha(BALL_IDLE_ALPHA);
                    switch (result) {
                        case TAP: performClick(); break;
                        case DRAG: snapToEdge(); break;
                        case MENU: showMenu(); break;
                        default: break;
                    }
                    break;
                case MotionEvent.ACTION_CANCEL:
                case MotionEvent.ACTION_POINTER_DOWN:
                    boolean wasDragging = touching && gesture.dragging();
                    clearPress();
                    setAlpha(BALL_IDLE_ALPHA);
                    if (wasDragging) snapToEdge();
                    break;
                default: break;
            }
            return true;
        }

        private void track(MotionEvent event) {
            float dx = event.getRawX() - downX;
            float dy = event.getRawY() - downY;
            EntranceGesture.Move move = gesture.move(dx, dy, event.getEventTime() - downAt);
            if (move == EntranceGesture.Move.DRAG) {
                removeCallbacks(hold);
                moveTo(startX + Math.round(dx), startY + Math.round(dy));
            } else if (move == EntranceGesture.Move.ANALYZE) {
                clearPress();
                moveTo(startX, startY);
                setAlpha(BALL_IDLE_ALPHA);
                if (shortcut == this && canShow()) action.accept(OverlayEntrance.Action.ANALYZE);
            }
        }

        private void clearPress() {
            removeCallbacks(hold);
            gesture.cancel();
            touching = false;
            heldAt = 0;
            setPressed(false);
            invalidate();
        }

        private void placeAtSavedPosition() {
            layout.x = Math.round(travel.right * savedPosition(POSITION_X, 1f));
            layout.y = Math.round(travel.bottom * savedPosition(POSITION_Y, .55f));
        }

        private void restorePosition() {
            release();
            setAlpha(BALL_IDLE_ALPHA);
            travel.set(availableTravel());
            placeAtSavedPosition();
            moveTo(layout.x, layout.y);
        }

        private void moveTo(int x, int y) {
            if (shortcut != this) return;
            layout.x = Math.max(0, Math.min(x, travel.right));
            layout.y = Math.max(0, Math.min(y, travel.bottom));
            try {
                windows.updateViewLayout(this, layout);
            } catch (IllegalArgumentException | SecurityException | WindowManager.BadTokenException
                    | WindowManager.InvalidDisplayException error) {
                recordAttachFailure("Could not move floating entrance", error);
            }
        }

        private void snapToEdge() {
            float side = travel.right == 0 ? savedPosition(POSITION_X, 1f)
                    : layout.x < travel.right / 2f ? 0f : 1f;
            float y = travel.bottom == 0 ? savedPosition(POSITION_Y, .55f) : (float) layout.y / travel.bottom;
            preferences.edit().putFloat(POSITION_X, side).putFloat(POSITION_Y, y).apply();
            int end = Math.round(travel.right * side);
            if (layout.x == end || !animationsEnabled()) {
                moveTo(end, layout.y);
                return;
            }
            snap = ValueAnimator.ofInt(layout.x, end);
            snap.setDuration(120L);
            snap.setInterpolator(EASE_OUT);
            snap.addUpdateListener(animation -> moveTo((int) animation.getAnimatedValue(), layout.y));
            snap.start();
        }

        private void cancelSnap() {
            if (snap == null) return;
            snap.cancel();
            snap = null;
        }

        void release() {
            cancelSnap();
            clearPress();
        }

        @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
            super.onSizeChanged(width, height, oldWidth, oldHeight);
            // Android intersects the 48dp touch target with the system gesture region.
            // Keeping the local rectangle while dragging avoids dropping it on the way to the other edge.
            setSystemGestureExclusionRects(width > 0 && height > 0
                    ? Collections.singletonList(new Rect(0, 0, width, height))
                    : Collections.emptyList());
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            long now = SystemClock.uptimeMillis();
            boolean animate = animationsEnabled();
            marks.setStyle(Paint.Style.FILL);
            marks.setColor(statusColor);
            if (analyzing && animate) {
                marks.setAlpha((int) (198 + 57 * Math.cos(now * Math.PI / 900)));
                postInvalidateOnAnimation();
            }
            canvas.drawCircle(getWidth() / 2f, getHeight() / 2f, dp(5), marks);
            if (heldAt != 0) {
                float progress = animate ? Math.min(1f, (now - heldAt) / 400f) : 1f;
                if (progress < 1f) postInvalidateOnAnimation();
                marks.setColor(ACCENT);
                marks.setStyle(Paint.Style.STROKE);
                marks.setStrokeWidth(dp(2));
                ring.set(dp(6), dp(6), getWidth() - dp(6), getHeight() - dp(6));
                canvas.drawArc(ring, -90f, 360f * progress, false, marks);
            }
        }
    }

    private static final class WindowMark extends Drawable {
        private final int size;
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path glint = new Path();

        WindowMark(int size) {
            this.size = size;
        }

        @Override
        public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            int checkpoint = canvas.save();
            canvas.translate(bounds.left, bounds.top);
            canvas.scale(bounds.width() / 18f, bounds.height() / 18f);
            line.setColor(ACCENT);
            line.setStrokeWidth(1.25f);
            line.setStyle(Paint.Style.STROKE);
            canvas.drawRoundRect(1.8f, 4.2f, 14.1f, 15.2f, 3.5f, 3.5f, line);
            glint.reset();
            glint.moveTo(13.75f, 0.75f);
            glint.quadTo(14.25f, 3.4f, 17.2f, 3.9f);
            glint.quadTo(14.2f, 4.4f, 13.75f, 7.1f);
            glint.quadTo(13.3f, 4.4f, 10.35f, 3.9f);
            glint.quadTo(13.35f, 3.4f, 13.75f, 0.75f);
            line.setStyle(Paint.Style.FILL);
            canvas.drawPath(glint, line);
            canvas.restoreToCount(checkpoint);
        }

        @Override
        public int getIntrinsicWidth() {
            return size;
        }

        @Override
        public int getIntrinsicHeight() {
            return size;
        }

        @Override
        public void setAlpha(int alpha) {}

        @Override
        public void setColorFilter(android.graphics.ColorFilter colorFilter) {}

        @Override
        @SuppressWarnings("deprecation")
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
