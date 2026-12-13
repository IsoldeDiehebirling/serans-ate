package local.seransate;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;
import android.view.animation.PathInterpolator;
import android.widget.Toast;

import local.seransate.OverlayRenderer.CardLabels;
import local.seransate.OverlayRenderer.CardLayout;
import local.seransate.OverlayRenderer.OverlayText;

import java.util.Collections;
import java.util.List;

import static local.seransate.OverlayRenderer.BODY_SP;
import static local.seransate.OverlayRenderer.CARD_PAD;
import static local.seransate.OverlayRenderer.CARD_RADIUS;
import static local.seransate.OverlayRenderer.FOOT_H;
import static local.seransate.OverlayRenderer.HEAD_H;
import static local.seransate.OverlayRenderer.PILL_SP;
import static local.seransate.OverlayRenderer.TITLE_SP;
import static local.seransate.OverlayRenderer.TOUCH_DP;
import static local.seransate.OverlayRenderer.WINDOW_INK;
import static local.seransate.OverlayRenderer.WINDOW_MUTED;

final class FloatingCard extends SurfaceView implements SurfaceHolder.Callback {
    static final String STRUCTURE_SEARCH_ON_OPEN = "web_structureSearchOnOpen";
    private static final String TAG = "FloatingCard";
    static final int CARD_WIDTH = 240;
    private static final int BODY_H = 68;
    static final int CARD_HEIGHT = HEAD_H + BODY_H + FOOT_H;
    private static final int PILL_WIDTH = 96;
    private static final int PILL_HEIGHT = 40;
    private static final int FORM_MS = 260;
    private static final int CONTENT_FADE_MS = 120;
    private static final int PROTECTED_COLOR = 0xff58c08a;
    private static final int ANALYZING_COLOR = 0xffe8a46b;
    private static final int FAILED_COLOR = 0xffe06b6b;
    private static final int MIN_WIDTH = 144;
    private static final int MIN_HEIGHT = 2 * TOUCH_DP;
    private static final String OVERLAY_POSITION_X = "overlayPositionX";
    private static final String OVERLAY_POSITION_Y = "overlayPositionY";
    static final int CAPTURE_NONE = 0;
    static final int CAPTURE_SKIPPED = 1;
    static final int CAPTURE_SECURE = 2;

    enum OverlayForm { BALL, PILL, CARD }

    private enum CardSize {
        SMALL(220, 112, R.string.overlay_size_small),
        MEDIUM(CARD_WIDTH, CARD_HEIGHT, R.string.overlay_size_medium),
        LARGE(280, 184, R.string.overlay_size_large);

        final int width;
        final int height;
        final int labelResource;

        CardSize(int width, int height, int labelResource) {
            this.width = width;
            this.height = height;
            this.labelResource = labelResource;
        }
    }

    private enum OverlayMenu { NONE, ACTIONS, SIZES }

    enum OverlayTouch {
        BODY, HEADER, CLOSE, CANCEL, COPY, ASK_AGAIN, SEND, MORE, BACK, ANALYZE, AUDIO, SUBTITLE,
        SWAP_CONTENT, SIZES, SMALL, MEDIUM, LARGE, TREE, TREE_ACTION, TREE_REDACT, SHARE, SEND_DSH_GO
    }

    interface Listener {
        RenderState readState();
        void close();
        void act(OverlayTouch action);
        void sendStructureText(String text);
        void openQuestion(FloatingCard card, String context);
        boolean excludeFromCapture(FloatingCard view);
        void protectionUnavailable();
        void surfaceReady(FloatingCard view);
        void framePresented(boolean compatibility);
        void suspended();
        void detached();
        void lost(FloatingCard view, String code, String message);
    }

    static final class RenderState {
        final String subtitle;
        final String analysisResult;
        final String note;
        final int opacityPercent;
        final int accent;
        final boolean analysisPending;
        final boolean subtitleShown;
        final boolean analysisShown;
        final boolean overlayAnalysisFailed;
        final boolean subtitleActive;
        final boolean modelImage;
        final boolean modelAudio;
        final boolean audioSource;
        final boolean roundCorners;
        final boolean edgeHighlight;
        final boolean canStartAnalysis;
        final boolean canSwapContent;
        final boolean canRetry;
        final boolean streaming;
        final ScreenAnalysisDecision screenInput;
        final AnalysisShare.Result shareResult;

        RenderState(String subtitle, String analysisResult, String note, int opacityPercent, int accent,
                boolean analysisPending, boolean subtitleShown, boolean analysisShown, boolean overlayAnalysisFailed,
                boolean subtitleActive, boolean modelImage, boolean modelAudio, boolean audioSource,
                boolean roundCorners, boolean edgeHighlight, boolean canStartAnalysis, boolean canSwapContent,
                boolean canRetry, boolean streaming, ScreenAnalysisDecision screenInput,
                AnalysisShare.Result shareResult) {
            this.subtitle = subtitle;
            this.analysisResult = analysisResult;
            this.note = note;
            this.opacityPercent = opacityPercent;
            this.accent = accent;
            this.analysisPending = analysisPending;
            this.subtitleShown = subtitleShown;
            this.analysisShown = analysisShown;
            this.overlayAnalysisFailed = overlayAnalysisFailed;
            this.subtitleActive = subtitleActive;
            this.modelImage = modelImage;
            this.modelAudio = modelAudio;
            this.audioSource = audioSource;
            this.roundCorners = roundCorners;
            this.edgeHighlight = edgeHighlight;
            this.canStartAnalysis = canStartAnalysis;
            this.canSwapContent = canSwapContent;
            this.canRetry = canRetry;
            this.streaming = streaming;
            this.screenInput = screenInput;
            this.shareResult = shareResult;
        }

        RenderState withWindowAnalysis(String answer, boolean pending, boolean failed, boolean audio,
                boolean partial, ScreenAnalysisDecision screenInput, AnalysisShare.Result shareResult) {
            return new RenderState(subtitle, answer, note, opacityPercent, accent, pending, false, true, failed,
                    subtitleActive, modelImage, modelAudio, audio, roundCorners, edgeHighlight,
                    !pending && canStartAnalysis, !pending && !answer.isEmpty(), false, partial, screenInput, shareResult);
        }

        RenderState withCaptions(LiveCaptions.Snapshot captions) {
            boolean showCaptions = subtitleShown && (captions.active || !captions.text.isEmpty());
            return new RenderState(captions.text, analysisResult, note, opacityPercent, accent, analysisPending,
                    showCaptions, analysisShown, overlayAnalysisFailed, captions.active, modelImage, modelAudio,
                    audioSource, roundCorners, edgeHighlight, !analysisPending && !captions.active,
                    !analysisPending && (captions.active || !captions.text.isEmpty() || !analysisResult.isEmpty()),
                    canRetry, streaming, screenInput, shareResult);
        }
    }

    static final class Placement {
        private final SharedPreferences preferences;
        private CardSize cardSize;
        private float horizontalPosition;
        private float verticalPosition;

        Placement(SharedPreferences preferences) {
            this.preferences = preferences;
            cardSize = readCardSize();
            horizontalPosition = readOverlayPosition(OVERLAY_POSITION_X);
            verticalPosition = readOverlayPosition(OVERLAY_POSITION_Y);
        }

        private void saveCardSize() {
            preferences.edit().putString("overlayCardSize", cardSize.name()).apply();
        }

        private CardSize readCardSize() {
            String preset = preferences.getString("overlayCardSize", "");
            for (CardSize size : CardSize.values()) {
                if (size.name().equals(preset)) return size;
            }
            int previousWidth = preferences.getInt("widthDp", CARD_WIDTH);
            if (previousWidth <= 230) return CardSize.SMALL;
            if (previousWidth >= 260) return CardSize.LARGE;
            return CardSize.MEDIUM;
        }

        private float readOverlayPosition(String key) {
            float position = preferences.getFloat(key, 0.5f);
            return Float.isFinite(position) ? Math.max(0f, Math.min(position, 1f)) : 0.5f;
        }

        private void persistPosition() {
            preferences.edit()
                    .putFloat(OVERLAY_POSITION_X, horizontalPosition)
                    .putFloat(OVERLAY_POSITION_Y, verticalPosition)
                    .apply();
        }
    }

    private final int touchSlop;
    private final OverlayWindowHost<FloatingCard> overlayWindow;
    private final Placement placement;
    private final Listener listener;
    private final CardLabels cardLabels;
    private RenderState state;
    private final boolean compatibility;
    private final WindowManager.LayoutParams window;
    private final CardAccessibility accessibility = new CardAccessibility();
    private int surfaceProtection = CAPTURE_NONE;
    private OverlayForm form;
    private OverlayForm transitionFrom;
    private OverlayMenu menu = OverlayMenu.NONE;
    private boolean shareInMenu;
    private boolean dshGoInMenu;
    private ValueAnimator morph;
    private ValueAnimator contentFade;
    private float formProgress = 1f;
    private int oldWidth, oldHeight, targetWidth, targetHeight;
    private boolean ready;
    private boolean confirmingClose;
    private boolean dragging;
    private boolean scrolling;
    private boolean longPressed;
    private boolean downInBody;
    private boolean reading;
    private boolean structureMode;
    private boolean structureLoading;
    private int structureGeneration;
    private List<String> structureRows = Collections.emptyList();
    private UiTreeReader.Result structureSnapshot;
    private String structureDraft;
    private String structureQuery = "";
    private String structureBody = "";
    private int structureTotal;
    private int structureHits;
    private boolean chatReading;
    private int chatScrollOffset;
    private boolean structureFailed;
    private boolean ignoreGesture;
    private float downX, downY;
    private int startX, startY, startScroll;
    private OverlayTouch downAction = OverlayTouch.BODY;
    private int scrollOffset;
    private boolean followLatestSubtitle = true;
    private CardLayout presentedLayout;
    private OverlayText content;
    private OverlayText previousContent;
    private String renderedBody;
    private CardLayout contentLayout;
    private int contentAlpha = 255;
    private boolean frameQueued;
    private final Runnable drawNextFrame = () -> {
        frameQueued = false;
        drawCard();
    };
    private final Runnable longPress = this::handleLongPress;

    private void handleLongPress() {
        if (ready && overlayWindow.owns(this) && form == OverlayForm.BALL && menu == OverlayMenu.NONE) {
            longPressed = true;
            performLongClick();
        }
    }

    FloatingCard(Context context, OverlayWindowHost<FloatingCard> overlayWindow, Placement placement,
            Listener listener, WindowManager.LayoutParams window, OverlayForm form, boolean compatibility) {
        super(context);
        this.overlayWindow = overlayWindow;
        this.placement = placement;
        this.listener = listener;
        cardLabels = new CardLabels(text(R.string.overlay_close_question), text(R.string.overlay_action_cancel),
                text(R.string.overlay_action_close), text(R.string.overlay_action_copy));
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        state = listener.readState();
        this.window = window;
        this.form = form;
        this.compatibility = compatibility;
        setDimensions();
        setInitialPosition();
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        setFocusable(true);
        updateDescription();
        if (compatibility) setSecure(true);
        getHolder().setFormat(PixelFormat.TRANSLUCENT);
        getHolder().addCallback(this);
        setOnClickListener(view -> cycleForm());
        setOnLongClickListener(view -> {
            if (form != OverlayForm.BALL || menu != OverlayMenu.NONE || transitionFrom != null) return false;
            setMenu(OverlayMenu.ACTIONS);
            return true;
        });
    }

    boolean isCompatibility() { return compatibility; }

    void followSubtitle() { followLatestSubtitle = true; }

    void resetScroll() {
        if (structureMode) chatScrollOffset = 0;
        else scrollOffset = 0;
        followSubtitle();
        drawCard();
    }

    private void updateDescription() {
        setContentDescription(text(menu == OverlayMenu.SIZES ? R.string.overlay_size_menu
                : menu == OverlayMenu.ACTIONS ? R.string.overlay_action_menu
                : form == OverlayForm.BALL ? R.string.overlay_description_ball
                : form == OverlayForm.PILL ? R.string.overlay_description_pill
                : R.string.overlay_description_card));
    }

    private String text(int resourceId) {
        return getResources().getString(resourceId);
    }

    private void cycleForm() {
        if (menu != OverlayMenu.NONE || confirmingClose) return;
        switch (form) {
            case BALL: morphTo(OverlayForm.PILL); break;
            case PILL: morphTo(OverlayForm.CARD); break;
            case CARD: morphTo(OverlayForm.PILL); break;
        }
    }

    private int menuRows() {
        if (menu == OverlayMenu.SIZES) return 4;
        if (structureMode) return 9;
        return 7 + (shareInMenu ? 1 : 0) + (dshGoInMenu ? 1 : 0);
    }

    private void setDimensions() {
        SizeLimits limits = sizeLimits();
        int width;
        int height;
        if (menu != OverlayMenu.NONE) {
            height = Math.min(limits.height, menuRows() * TOUCH_DP);
            width = Math.min(CARD_WIDTH, limits.maxWidthFor(height));
        } else if (form == OverlayForm.BALL) {
            width = height = TOUCH_DP;
        } else if (form == OverlayForm.PILL) {
            Paint label = new Paint();
            label.setTypeface(Typeface.DEFAULT_BOLD);
            label.setTextSize(sp(PILL_SP) / limits.density);
            width = Math.min(limits.width, Math.max(PILL_WIDTH, (int) Math.ceil(label.measureText(pillLabel())) + 36));
            height = PILL_HEIGHT;
        } else {
            Paint body = new Paint();
            body.setTextSize(sp(BODY_SP) / limits.density);
            int headerHeight = Math.max(HEAD_H, (int) Math.ceil(sp(TITLE_SP) / limits.density) + 12);
            int lineHeight = (int) Math.ceil(body.getFontSpacing());
            int minTextHeight = headerHeight + FOOT_H + lineHeight + 4;
            int wanted = placement.cardSize.height;
            if (reading && content != null && content.maxScroll() > 0) {
                int tall = Math.max(wanted, Math.round(limits.height * 0.62f));
                wanted = Math.min(tall, limits.maxHeightFor(placement.cardSize.width));
            }
            height = Math.max(wanted, minTextHeight + lineHeight);
            int bodyWidth = Math.max(limits.minWidth, limits.maxWidthFor(minTextHeight));
            width = Math.min(placement.cardSize.width, bodyWidth);
            height = Math.min(height, limits.maxHeightFor(width));
        }
        window.width = dp(width);
        window.height = dp(height);
    }

    private boolean animationsEnabled() {
        return !placement.preferences.getBoolean("web_reduceMotion", false) && ValueAnimator.areAnimatorsEnabled();
    }

    private void morphTo(OverlayForm target) {
        if (!ready || !overlayWindow.owns(this) || form == target || transitionFrom != null) return;
        if (target != OverlayForm.CARD) {
            reading = false;
        }
        cancelMorph();
        OverlayForm from = form;
        Log.d(TAG, "Privacy overlay form " + from + " to " + target);
        oldWidth = window.width;
        oldHeight = window.height;
        form = target;
        setDimensions();
        targetWidth = window.width;
        targetHeight = window.height;
        updateDescription();
        if (!animationsEnabled()) {
            setInitialPosition();
            updateWindowLayout();
            drawCard();
            return;
        }
        transitionFrom = from;
        formProgress = 0f;
        window.width = oldWidth;
        window.height = oldHeight;
        ValueAnimator animation = ValueAnimator.ofFloat(0f, 1f);
        morph = animation;
        animation.setDuration(FORM_MS);
        animation.setInterpolator(new PathInterpolator(.32f, .72f, 0f, 1f));
        animation.addUpdateListener(frame -> {
            formProgress = (float) frame.getAnimatedValue();
            window.width = Math.round(oldWidth + (targetWidth - oldWidth) * formProgress);
            window.height = Math.round(oldHeight + (targetHeight - oldHeight) * formProgress);
            setInitialPosition();
            if (updateWindowLayout()) queueFrame();
        });
        animation.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator ended) {
                if (morph != ended) return;
                morph = null;
                transitionFrom = null;
                drawCard();
            }
        });
        animation.start();
    }

    private void cancelMorph() {
        ValueAnimator running = morph;
        morph = null;
        transitionFrom = null;
        if (running != null) {
            running.removeAllUpdateListeners();
            running.removeAllListeners();
            running.cancel();
        }
    }

    void releaseControls() {
        removeCallbacks(longPress);
        removeCallbacks(drawNextFrame);
        frameQueued = false;
        cancelMorph();
        stopContentFade();
    }

    private boolean updateWindowLayout() {
        try {
            if (!overlayWindow.update(this, window)) return false;
            updateGestureExclusion();
            return true;
        } catch (IllegalArgumentException | SecurityException | WindowManager.BadTokenException ex) {
            listener.lost(this, "window_lost", text(R.string.overlay_window_lost));
            return false;
        }
    }

    private RectF availableTravel() {
        Rect bounds = usableBounds();
        return new RectF(0, 0, Math.max(0, bounds.width() - window.width), Math.max(0, bounds.height() - window.height));
    }

    private void setInitialPosition() {
        RectF travel = availableTravel();
        window.x = Math.round(travel.right * placement.horizontalPosition);
        window.y = Math.round(travel.bottom * placement.verticalPosition);
    }

    private void moveTo(int x, int y) {
        RectF travel = availableTravel();
        window.x = clamp(x, 0, Math.round(travel.right));
        window.y = clamp(y, 0, Math.round(travel.bottom));
        if (updateWindowLayout()) {
            if (travel.right > 0) placement.horizontalPosition = window.x / travel.right;
            if (travel.bottom > 0) placement.verticalPosition = window.y / travel.bottom;
            queueFrame();
        }
    }

    private void queueFrame() {
        if (!frameQueued) {
            frameQueued = true;
            postOnAnimation(drawNextFrame);
        }
    }

    private void updateGestureExclusion() {
        int width = getWidth();
        int height = getHeight();
        float travel = availableTravel().right;
        boolean left = window.x <= dp(1);
        boolean right = window.x >= travel - dp(1);
        if (!ready || menu != OverlayMenu.NONE || width == 0 || height == 0 || travel <= 0 || (!left && !right)) {
            setSystemGestureExclusionRects(java.util.Collections.emptyList());
            return;
        }
        int grip = form == OverlayForm.BALL ? width : Math.min(dp(20), width / 2);
        Rect handle = new Rect(left ? 0 : width - grip, 0, left ? grip : width, Math.min(height, dp(TOUCH_DP)));
        setSystemGestureExclusionRects(java.util.Collections.singletonList(handle));
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!ready || !overlayWindow.owns(this)) return false;
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) ignoreGesture = transitionFrom != null;
        if (ignoreGesture) {
            if (event.getActionMasked() == MotionEvent.ACTION_UP || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                ignoreGesture = false;
            }
            return true;
        }
        if (transitionFrom != null) return true;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (morph != null) {
                    cancelMorph();
                    setInitialPosition();
                    updateWindowLayout();
                }
                downX = event.getRawX();
                downY = event.getRawY();
                startX = window.x;
                startY = window.y;
                startScroll = scrollOffset;
                dragging = scrolling = longPressed = false;
                downAction = actionAt(event);
                float density = getResources().getDisplayMetrics().density;
                downInBody = presentedLayout != null && presentedLayout.body.contains(event.getX() / density, event.getY() / density);
                if (form == OverlayForm.BALL && menu == OverlayMenu.NONE) postDelayed(longPress, 500L);
                return true;
            case MotionEvent.ACTION_MOVE:
            case MotionEvent.ACTION_UP:
                boolean released = event.getActionMasked() == MotionEvent.ACTION_UP;
                float dx = event.getRawX() - downX;
                float dy = event.getRawY() - downY;
                boolean moved = Math.hypot(dx, dy) > touchSlop;
                if (moved || released) removeCallbacks(longPress);
                if (longPressed) return true;
                if (!scrolling && !dragging && moved && menu == OverlayMenu.NONE && !confirmingClose) {
                    scrolling = form == OverlayForm.CARD && downInBody && content != null && content.maxScroll() > 0 && Math.abs(dy) >= Math.abs(dx);
                    dragging = !scrolling;
                }
                if (scrolling) {
                    scrollToOffset(startScroll - Math.round(dy / getResources().getDisplayMetrics().density));
                } else if (dragging) {
                    moveTo(startX + Math.round(dx), startY + Math.round(dy));
                    if (released) snapToEdge();
                } else if (released && !moved && actionAt(event) == downAction) {
                    activateTouch(downAction);
                }
                if (released) dragging = scrolling = false;
                return true;
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(longPress);
                if (dragging) placement.persistPosition();
                dragging = scrolling = false;
                return true;
            default:
                return true;
        }
    }

    private void snapToEdge() {
        int travel = Math.round(availableTravel().right);
        if (travel == 0) {
            placement.persistPosition();
            return;
        }
        placement.horizontalPosition = window.x < travel / 2f ? 0f : 1f;
        placement.persistPosition();
        int from = window.x;
        int to = Math.round(travel * placement.horizontalPosition);
        if (from == to || !animationsEnabled()) {
            window.x = to;
            if (updateWindowLayout()) drawCard();
            return;
        }
        cancelMorph();
        ValueAnimator animation = ValueAnimator.ofInt(from, to);
        morph = animation;
        animation.setDuration(120L);
        animation.setInterpolator(new PathInterpolator(.2f, .9f, .25f, 1f));
        animation.addUpdateListener(frame -> {
            window.x = (int) frame.getAnimatedValue();
            if (updateWindowLayout()) queueFrame();
        });
        animation.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator ended) {
                if (morph == ended) morph = null;
            }
        });
        animation.start();
    }

    private void scrollToOffset(int offset) {
        if (content == null) return;
        scrollOffset = clamp(offset, 0, content.maxScroll());
        if (!structureMode && state.subtitleShown) followLatestSubtitle = scrollOffset == content.maxScroll();
        drawCard();
    }

    private OverlayTouch actionAt(MotionEvent event) {
        if (menu == OverlayMenu.NONE && form != OverlayForm.CARD) return OverlayTouch.HEADER;
        float density = getResources().getDisplayMetrics().density;
        float x = event.getX() / density;
        float y = event.getY() / density;
        for (OverlayTouch action : OverlayTouch.values()) {
            if (action == OverlayTouch.BODY) continue;
            RectF rect = actionBounds(action);
            if (rect != null && rect.contains(x, y)) return action;
        }
        return !confirmingClose && menu == OverlayMenu.NONE && y < HEAD_H ? OverlayTouch.HEADER : OverlayTouch.BODY;
    }

    private void activateTouch(OverlayTouch action) {
        state = listener.readState();
        if (!actionEnabled(action)) {
            if (action == OverlayTouch.ASK_AGAIN) {
                Toast.makeText(getContext(), questionBusyMessage(), Toast.LENGTH_SHORT).show();
            }
            return;
        }
        switch (action) {
            case HEADER: performClick(); break;
            case BODY:
                if (!structureMode && content != null && content.maxScroll() > 0) {
                    reading = !reading;
                    setDimensions();
                    setInitialPosition();
                    if (updateWindowLayout()) drawCard();
                }
                break;
            case CLOSE:
                if (confirmingClose) listener.close();
                else {
                    if (menu != OverlayMenu.NONE) {
                        setMenu(OverlayMenu.NONE);
                        morphTo(OverlayForm.CARD);
                    }
                    confirmingClose = true;
                    drawCard();
                    announceForAccessibility(cardLabels.closeQuestion);
                }
                break;
            case CANCEL: confirmingClose = false; drawCard(); break;
            case COPY: copyOverlayText(); break;
            case SHARE: case SEND_DSH_GO:
                AnalysisShare.Result selected = state.shareResult;
                setMenu(OverlayMenu.NONE);
                AnalysisShare.open(getContext(), selected, action == OverlayTouch.SEND_DSH_GO, null);
                break;
            case ASK_AGAIN:
                if (structureMode) {
                    openStructureInput(false);
                } else if (state.canRetry) listener.act(OverlayTouch.ASK_AGAIN);
                else listener.openQuestion(this, canCopy() ? overlayBody() : "");
                break;
            case SEND: openStructureInput(true); break;
            case TREE:
                setMenu(OverlayMenu.NONE);
                if (structureMode) exitStructure();
                else enterStructure();
                break;
            case TREE_ACTION:
                setMenu(OverlayMenu.NONE);
                openStructureActions();
                break;
            case TREE_REDACT:
                UiTreeWindow.setRedactionEnabled(getContext(), !UiTreeWindow.redactionEnabled(getContext()));
                drawCard();
                announceForAccessibility(actionLabel(action));
                break;
            case MORE: setMenu(OverlayMenu.ACTIONS); break;
            case BACK: setMenu(menu == OverlayMenu.SIZES ? OverlayMenu.ACTIONS : OverlayMenu.NONE); break;
            case SIZES: setMenu(OverlayMenu.SIZES); break;
            case SMALL: case MEDIUM: case LARGE:
                placement.cardSize = CardSize.valueOf(action.name());
                placement.saveCardSize();
                setMenu(OverlayMenu.NONE);
                break;
            case ANALYZE: case AUDIO: case SUBTITLE: case SWAP_CONTENT:
                setMenu(OverlayMenu.NONE);
                morphTo(OverlayForm.CARD);
                listener.act(action);
                break;
            default: break;
        }
    }

    private void setMenu(OverlayMenu target) {
        if (menu == target || !overlayWindow.owns(this)) return;
        cancelMorph();
        menu = target;
        shareInMenu = target == OverlayMenu.ACTIONS && canShare();
        dshGoInMenu = shareInMenu && AnalysisShare.hasDshGo(getContext());
        updateDescription();
        layoutMenu();
    }

    void refreshShareTarget() {
        if (menu != OverlayMenu.ACTIONS || !shareInMenu) return;
        boolean available = AnalysisShare.hasDshGo(getContext());
        if (available == dshGoInMenu) return;
        dshGoInMenu = available;
        layoutMenu();
    }

    private void layoutMenu() {
        setDimensions();
        setInitialPosition();
        if (updateWindowLayout()) drawCard();
    }

    private OverlayTouch menuAction(int row) {
        if (menu == OverlayMenu.SIZES) {
            switch (row) {
                case 1: return OverlayTouch.SMALL;
                case 2: return OverlayTouch.MEDIUM;
                case 3: return OverlayTouch.LARGE;
                default: return OverlayTouch.BACK;
            }
        }
        switch (row) {
            case 1: return OverlayTouch.ANALYZE;
            case 2: return OverlayTouch.AUDIO;
            case 3: return OverlayTouch.SUBTITLE;
            case 4: return OverlayTouch.SWAP_CONTENT;
            case 5: return OverlayTouch.SIZES;
            case 6: return OverlayTouch.TREE;
            case 7: return structureMode ? OverlayTouch.TREE_ACTION : OverlayTouch.SHARE;
            case 8: return structureMode ? OverlayTouch.TREE_REDACT : OverlayTouch.SEND_DSH_GO;
            default: return OverlayTouch.BACK;
        }
    }

    private boolean actionEnabled(OverlayTouch action) {
        switch (action) {
            case SEND: return structureMode && structureTotal > 0;
            case COPY: return canCopy();
            case SHARE: case SEND_DSH_GO: return canShare();
            case ASK_AGAIN: return structureMode ? structureTotal > 0 : state.canStartAnalysis;
            case TREE: return form == OverlayForm.CARD;
            case TREE_ACTION: return structureMode && structureSnapshot != null;
            case ANALYZE: return !compatibility && state.modelImage && state.canStartAnalysis;
            case AUDIO: return state.modelAudio && state.canStartAnalysis;
            case SUBTITLE: return !state.analysisPending && (state.modelAudio || state.subtitleActive);
            case SWAP_CONTENT: return state.canSwapContent;
            default: return true;
        }
    }

    private RectF actionBounds(OverlayTouch action) {
        if (!ready || transitionFrom != null) return null;
        float density = getResources().getDisplayMetrics().density;
        if (menu != OverlayMenu.NONE) {
            for (int index = 0; index < menuRows(); index++) {
                if (menuAction(index) != action) continue;
                float row = getHeight() / density / menuRows();
                return new RectF(3, row * index, getWidth() / density - 3, row * (index + 1));
            }
            return null;
        }
        CardLayout card = presentedLayout;
        if (form != OverlayForm.CARD || card == null) return null;
        if (confirmingClose) {
            return action == OverlayTouch.CLOSE ? card.confirm
                    : action == OverlayTouch.CANCEL ? card.cancel : null;
        }
        switch (action) {
            case CLOSE: return card.closeHit;
            case BODY: return card.body;
            case SEND: return card.send;
            case COPY: return card.copy;
            case ASK_AGAIN: return card.askAgain;
            case MORE: return card.more;
            default: return null;
        }
    }

    private String actionLabel(OverlayTouch action) {
        int resource;
        switch (action) {
            case CLOSE:
                resource = confirmingClose ? R.string.overlay_confirm_close : R.string.overlay_close_window;
                break;
            case CANCEL: resource = R.string.overlay_cancel_close; break;
            case SEND: resource = R.string.ui_tree_send; break;
            case COPY: resource = R.string.overlay_action_copy; break;
            case SHARE: resource = R.string.share_result; break;
            case SEND_DSH_GO: resource = R.string.share_dsh_go; break;
            case ASK_AGAIN:
                resource = structureMode ? R.string.ui_tree_search_more
                        : state.canRetry ? R.string.overlay_action_retry : R.string.overlay_action_ask_again;
                break;
            case MORE: resource = R.string.overlay_action_more; break;
            case BACK: resource = R.string.overlay_action_back; break;
            case ANALYZE: resource = R.string.overlay_action_image; break;
            case AUDIO: resource = R.string.overlay_action_audio; break;
            case SUBTITLE:
                resource = state.subtitleActive ? R.string.overlay_stop_subtitles : R.string.overlay_start_subtitles;
                break;
            case SWAP_CONTENT: resource = R.string.overlay_swap_content; break;
            case SIZES: resource = R.string.overlay_size_menu; break;
            case TREE:
                resource = structureMode ? R.string.ui_tree_back : R.string.ui_tree_title;
                break;
            case TREE_ACTION: resource = R.string.ui_tree_action_title; break;
            case TREE_REDACT:
                resource = UiTreeWindow.redactionEnabled(getContext())
                        ? R.string.ui_tree_redact_on : R.string.ui_tree_redact_off;
                break;
            case SMALL: return sizeLabel(CardSize.SMALL);
            case MEDIUM: return sizeLabel(CardSize.MEDIUM);
            case LARGE: return sizeLabel(CardSize.LARGE);
            default: resource = R.string.overlay_result_body;
        }
        return text(resource);
    }

    private String sizeLabel(CardSize size) {
        return getResources().getString(size.labelResource, size.width, size.height);
    }

    private boolean canCopy() {
        if (structureMode) return structureHits > 0;
        return !state.analysisPending && (state.subtitleShown ? state.subtitle.length() > 0
                : state.analysisShown ? !state.analysisResult.isEmpty() : !state.note.trim().isEmpty());
    }

    private boolean canShare() {
        return !structureMode && state.analysisShown && !state.subtitleShown && !state.analysisPending
                && !state.overlayAnalysisFailed && state.shareResult != null;
    }

    private void copyOverlayText() {
        if (!canCopy()) return;
        String value = overlayBody();
        if (structureMode) value = UiTreeWindow.redact(getContext(), value).text;
        if (UiTreeWindow.copyText(getContext(), R.string.overlay_clipboard_label, value)) {
            announceForAccessibility(text(R.string.overlay_copied));
        }
    }

    void prepareForQuestionResult() {
        setMenu(OverlayMenu.NONE);
        if (ready) {
            morphTo(OverlayForm.CARD);
        } else if (form != OverlayForm.CARD && overlayWindow.owns(this)) {
            form = OverlayForm.CARD;
            updateDescription();
            setDimensions();
            setInitialPosition();
            updateWindowLayout();
        }
    }

    private int questionBusyMessage() {
        return state.subtitleActive ? R.string.overlay_question_stop_subtitles : R.string.overlay_question_wait;
    }

    @Override public AccessibilityNodeProvider getAccessibilityNodeProvider() { return accessibility; }

    @Override public boolean dispatchHoverEvent(MotionEvent event) {
        return accessibility.hover(event) || super.dispatchHoverEvent(event);
    }


    private final class CardAccessibility extends AccessibilityNodeProvider {
        private static final int NO_NODE = Integer.MIN_VALUE;
        private int hoverId = NO_NODE;
        private int focusedId = NO_NODE;
        private int visibleControls = -1;
        private int visibleScroll = -1;
        private OverlayForm visibleForm;
        private OverlayMenu visibleMenu;
        private boolean closePrompt;
        private boolean subtitlesRunning;

        void drawn() {
            int controls = 0;
            for (OverlayTouch action : OverlayTouch.values()) {
                RectF rect = bounds(action);
                if (rect != null && !rect.isEmpty()) controls |= 1 << action.ordinal();
            }
            int bodyScroll = form == OverlayForm.CARD && content != null ? scrollOffset : -1;
            if (controls != visibleControls || bodyScroll != visibleScroll || form != visibleForm || menu != visibleMenu
                    || confirmingClose != closePrompt || state.subtitleActive != subtitlesRunning) {
                visibleControls = controls;
                visibleScroll = bodyScroll;
                visibleForm = form;
                visibleMenu = menu;
                closePrompt = confirmingClose;
                subtitlesRunning = state.subtitleActive;
                changed();
            }
        }

        void changed() {
            OverlayTouch focused = actionForId(focusedId);
            RectF rect = focused == null ? null : bounds(focused);
            if (focused != null && (rect == null || rect.isEmpty())) {
                int previous = focusedId;
                focusedId = NO_NODE;
                send(previous, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED);
            }
            sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
        }

        private RectF bounds(OverlayTouch action) {
            return actionBounds(action);
        }

        private String label(OverlayTouch action) {
            return actionLabel(action);
        }

        @Override
        public AccessibilityNodeInfo createAccessibilityNodeInfo(int id) {
            if (id == HOST_VIEW_ID) {
                AccessibilityNodeInfo info = AccessibilityNodeInfo.obtain(FloatingCard.this);
                onInitializeAccessibilityNodeInfo(info);
                if (form == OverlayForm.CARD || menu != OverlayMenu.NONE) {
                    info.setClassName("android.view.ViewGroup");
                    info.setContentDescription(confirmingClose ? text(R.string.overlay_close_confirmation)
                            : getContentDescription());
                    if (!confirmingClose && menu == OverlayMenu.NONE) {
                        String source = visibleAnalysisSource();
                        if (!source.isEmpty()) info.setContentDescription(getContentDescription() + " · " + source);
                        info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK);
                        info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                                AccessibilityNodeInfo.ACTION_CLICK, text(R.string.overlay_collapse)));
                    } else {
                        info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK);
                        info.setClickable(false);
                    }
                    for (OverlayTouch action : OverlayTouch.values()) {
                        RectF rect = bounds(action);
                        if (rect != null && !rect.isEmpty()) {
                            info.addChild(FloatingCard.this, action.ordinal());
                        }
                    }
                }
                return info;
            }
            OverlayTouch action = actionForId(id);
            RectF bounds = action == null ? null : bounds(action);
            if (bounds == null || bounds.isEmpty()) {
                return null;
            }
            Rect rect = pixels(bounds);
            AccessibilityNodeInfo info = AccessibilityNodeInfo.obtain();
            info.setSource(FloatingCard.this, id);
            info.setParent(FloatingCard.this);
            info.setPackageName(getContext().getPackageName());
            boolean button = action != OverlayTouch.BODY;
            info.setClassName(button ? "android.widget.Button" : "android.widget.TextView");
            if (button) {
                info.setContentDescription(label(action));
                info.setClickable(true);
                info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK);
            } else if (Build.VERSION.SDK_INT >= 34 && content != null) {
                info.setAccessibilityDataSensitive(true);
                info.setText(content.visibleText(scrollOffset));
            } else {
                info.setText(text(R.string.overlay_result_body));
            }
            if (!button && content != null && content.maxScroll() > 0) {
                info.setScrollable(true);
                if (scrollOffset > 0) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
                if (scrollOffset < content.maxScroll()) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
            }
            info.setEnabled(actionEnabled(action));
            info.setFocusable(true);
            info.setScreenReaderFocusable(true);
            info.setVisibleToUser(isShown() && isAttachedToWindow());
            info.setBoundsInParent(rect);
            int[] location = new int[2];
            getLocationOnScreen(location);
            rect.offset(location[0], location[1]);
            info.setBoundsInScreen(rect);
            info.setAccessibilityFocused(focusedId == id);
            info.addAction(focusedId == id ? AccessibilityNodeInfo.AccessibilityAction.ACTION_CLEAR_ACCESSIBILITY_FOCUS
                    : AccessibilityNodeInfo.AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS);
            return info;
        }

        @Override
        public AccessibilityNodeInfo findFocus(int focus) {
            return focus == AccessibilityNodeInfo.FOCUS_ACCESSIBILITY && focusedId != NO_NODE
                    ? createAccessibilityNodeInfo(focusedId) : null;
        }

        @Override
        public boolean performAction(int id, int action, Bundle arguments) {
            if (id == HOST_VIEW_ID) {
                if (action == AccessibilityNodeInfo.ACTION_CLICK) {
                    if (confirmingClose || menu != OverlayMenu.NONE || transitionFrom != null) return false;
                    cycleForm();
                    return true;
                }
                return FloatingCard.this.performAccessibilityAction(action, arguments);
            }
            OverlayTouch control = actionForId(id);
            RectF rect = control == null ? null : bounds(control);
            if (rect == null || rect.isEmpty()) {
                return false;
            }
            if (action == AccessibilityNodeInfo.ACTION_CLICK && control != OverlayTouch.BODY && actionEnabled(control)) {
                send(id, AccessibilityEvent.TYPE_VIEW_CLICKED);
                activateTouch(control);
                return true;
            }
            if (control == OverlayTouch.BODY && (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                    || action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) {
                int shift = Math.max(1, (int) rect.height());
                scrollToOffset(scrollOffset + (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD ? shift : -shift));
                return true;
            }
            if (action == AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS && focusedId != id) {
                if (focusedId != NO_NODE) {
                    send(focusedId, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED);
                }
                focusedId = id;
                send(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED);
                return true;
            }
            if (action == AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS && focusedId == id) {
                focusedId = NO_NODE;
                send(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED);
                return true;
            }
            return false;
        }

        boolean hover(MotionEvent event) {
            AccessibilityManager manager = getContext().getSystemService(AccessibilityManager.class);
            if ((form != OverlayForm.CARD && menu == OverlayMenu.NONE) || !ready || manager == null || !manager.isTouchExplorationEnabled()) {
                return false;
            }
            int id = NO_NODE;
            if (event.getActionMasked() != MotionEvent.ACTION_HOVER_EXIT) {
                for (OverlayTouch control : OverlayTouch.values()) {
                    RectF rect = bounds(control);
                    if (rect != null && pixels(rect).contains((int) event.getX(), (int) event.getY())) {
                        id = control.ordinal();
                        break;
                    }
                }
            }
            int old = hoverId;
            if (old != id) {
                hoverId = id;
                if (id != NO_NODE) send(id, AccessibilityEvent.TYPE_VIEW_HOVER_ENTER);
                if (old != NO_NODE) send(old, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT);
            }
            return id != NO_NODE || old != NO_NODE;
        }

        private Rect pixels(RectF rect) {
            float density = getResources().getDisplayMetrics().density;
            return new Rect(Math.round(rect.left * density), Math.round(rect.top * density),
                    Math.round(rect.right * density), Math.round(rect.bottom * density));
        }

        private OverlayTouch actionForId(int id) {
            OverlayTouch[] controls = OverlayTouch.values();
            return id >= 0 && id < controls.length ? controls[id] : null;
        }

        private void send(int id, int eventType) {
            if (getParent() == null) return;
            AccessibilityEvent event = AccessibilityEvent.obtain(eventType);
            event.setSource(FloatingCard.this, id);
            event.setPackageName(getContext().getPackageName());
            event.setClassName("android.view.View");
            event.setEnabled(true);
            getParent().requestSendAccessibilityEvent(FloatingCard.this, event);
        }
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        if (!overlayWindow.owns(this)) {
            return;
        }
        surfaceProtection = compatibility ? CAPTURE_SECURE
                : listener.excludeFromCapture(this) ? CAPTURE_SKIPPED : CAPTURE_NONE;
        ready = surfaceProtection != CAPTURE_NONE;
        if (!ready) {
            Log.w(TAG, "Skip-screenshot unavailable, refusing to show this surface");
            post(() -> { if (overlayWindow.owns(this)) listener.protectionUnavailable(); });
            return;
        }
        drawCard();
        updateGestureExclusion();
        listener.surfaceReady(this);
        Log.i(TAG, "Drawn form=" + form + " capture=" + overlayWindow.protection()
                + " size=" + getWidth() + "x" + getHeight()
                + " at=" + window.x + "," + window.y);
    }

    private void reportPresentedFrame() {
        if (ready && overlayWindow.present(this, surfaceProtection)) {
            listener.framePresented(compatibility);
        }
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        updateGestureExclusion();
        drawCard();
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        ready = false;
        surfaceProtection = CAPTURE_NONE;
        cancelMorph();
        if (overlayWindow.suspend(this)) {
            listener.suspended();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        ready = false;
        releaseControls();
        super.onDetachedFromWindow();
        if (overlayWindow.owns(this)) {
            overlayWindow.retire();
            listener.detached();
        }
    }

    void drawCard() {
        if (!ready) return;
        state = listener.readState();
        SurfaceHolder holder = getHolder();
        Canvas canvas = holder.lockCanvas();
        if (canvas == null) return;
        try {
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR);
            int saveCount = state.opacityPercent < 100
                    ? canvas.saveLayerAlpha(0, 0, canvas.getWidth(), canvas.getHeight(), Math.round(255 * state.opacityPercent / 100f))
                    : canvas.save();
            float density = getResources().getDisplayMetrics().density;
            canvas.scale(density, density);
            float width = canvas.getWidth() / density;
            float height = canvas.getHeight() / density;
            if (menu != OverlayMenu.NONE) {
                presentedLayout = null;
                drawOverlayMenu(canvas, width, height);
            } else if (transitionFrom == null) {
                if (form != OverlayForm.CARD) presentedLayout = null;
                drawForm(canvas, form, width, height, true);
            } else {
                presentedLayout = null;
                drawTransitionForm(canvas, transitionFrom, width, height, oldWidth / density, oldHeight / density,
                        Math.round(255 * (1f - formProgress)), false);
                drawTransitionForm(canvas, form, width, height, targetWidth / density, targetHeight / density,
                        Math.round(255 * formProgress), true);
            }
            canvas.restoreToCount(saveCount);
        } finally {
            holder.unlockCanvasAndPost(canvas);
            reportPresentedFrame();
            accessibility.drawn();
        }
    }

    private void drawTransitionForm(Canvas canvas, OverlayForm shape, float width, float height,
            float originalWidth, float originalHeight, int alpha, boolean active) {
        if (alpha == 0) return;
        int layer = canvas.saveLayerAlpha(0, 0, width, height, alpha);
        canvas.scale(width / originalWidth, height / originalHeight);
        drawForm(canvas, shape, originalWidth, originalHeight, active);
        canvas.restoreToCount(layer);
    }

    private void drawForm(Canvas canvas, OverlayForm shape, float width, float height, boolean active) {
        int status = statusColor();
        if (shape == OverlayForm.BALL) {
            float density = getResources().getDisplayMetrics().density;
            OverlayRenderer.drawBall(canvas, width, height, status, window.x / density,
                    (availableTravel().right - window.x) / density);
        } else if (shape == OverlayForm.PILL) {
            OverlayRenderer.drawPill(canvas, width, height, status, pillLabel(),
                    getResources().getDisplayMetrics(), state.edgeHighlight, state.accent);
        } else {
            CardLayout card = contentLayout != null && contentLayout.width == width && contentLayout.height == height && (contentLayout.send != null) == structureMode
                    ? contentLayout : new CardLayout(width, height, getResources().getDisplayMetrics(), structureMode);
            String message = overlayBody();
            String title = overlayTitle();
            String askLabel = text(structureMode ? R.string.ui_tree_search_more
                    : state.canRetry ? R.string.overlay_action_retry : R.string.overlay_chip_ask_again);
            boolean copy = canCopy();
            if (active) {
                updateContent(card, message);
                if (transitionFrom == null) presentedLayout = card;
                if (previousContent != null && contentAlpha < 255 && !confirmingClose) {
                    // The outgoing text is drawn over the incoming card below.
                    OverlayRenderer.drawCard(canvas, false, card, content, scrollOffset, status, title,
                            cardLabels, askLabel, text(R.string.ui_tree_send), copy, actionEnabled(OverlayTouch.ASK_AGAIN), contentAlpha,
                                    state.roundCorners, state.edgeHighlight, state.accent);
                    previousContent.draw(canvas, Math.min(scrollOffset, previousContent.maxScroll()),
                            (WINDOW_MUTED & 0x00ffffff) | ((255 - contentAlpha) << 24));
                } else {
                    OverlayRenderer.drawCard(canvas, confirmingClose, card, content, scrollOffset, status, title,
                            cardLabels, askLabel, text(R.string.ui_tree_send), copy, actionEnabled(OverlayTouch.ASK_AGAIN), 255,
                                    state.roundCorners, state.edgeHighlight, state.accent);
                }
            } else {
                OverlayText outgoing = contentLayout == card && content != null ? content : new OverlayText(message, card);
                OverlayRenderer.drawCard(canvas, false, card, outgoing, scrollOffset, status, title,
                        cardLabels, askLabel, text(R.string.ui_tree_send), copy, actionEnabled(OverlayTouch.ASK_AGAIN), 255,
                                state.roundCorners, state.edgeHighlight, state.accent);
            }
        }
    }

    private String overlayBody() {
        if (structureMode) return structureBody;
        if (state.subtitleShown) return state.subtitle.length() == 0
                ? text(R.string.overlay_transcribing) : state.subtitle;
        if (state.analysisShown) return state.analysisResult;
        if (!state.note.trim().isEmpty()) return state.note;
        return text(R.string.overlay_empty_body);
    }

    private String overlayTitle() {
        if (structureMode) return structureTitle();
        if (state.analysisPending) return text(R.string.overlay_analysis_pending);
        if (state.analysisShown && state.overlayAnalysisFailed && !state.subtitleShown) {
            return text(R.string.overlay_analysis_failed);
        }
        if (state.subtitleShown) return text(R.string.overlay_live_subtitles);
        if (state.analysisShown) {
            String source = visibleAnalysisSource();
            if (!source.isEmpty()) return source;
            return text(state.audioSource ? R.string.overlay_result_audio : R.string.overlay_result_analysis);
        }
        return text(compatibility ? R.string.overlay_compatibility_window : R.string.overlay_privacy_window);
    }

    private String visibleAnalysisSource() {
        if (structureMode || !state.analysisShown || state.analysisPending || state.overlayAnalysisFailed
                || state.subtitleShown || state.screenInput == null || state.screenInput.source == null) return "";
        return text(state.screenInput.source.label);
    }

    private String pillLabel() {
        if (state.analysisPending) return text(R.string.overlay_pill_analysis);
        if (state.analysisShown && state.overlayAnalysisFailed && !state.subtitleShown) {
            return text(R.string.overlay_pill_failed);
        }
        if (state.subtitleActive) return text(R.string.overlay_pill_subtitles);
        return text(compatibility ? R.string.overlay_pill_compatibility : R.string.overlay_pill_protected);
    }

    private void enterStructure() {
        chatReading = reading;
        chatScrollOffset = scrollOffset;
        structureMode = true;
        structureLoading = true;
        structureFailed = false;
        structureRows = Collections.emptyList();
        structureSnapshot = null;
        structureQuery = "";
        structureDraft = null;
        structureTotal = structureHits = 0;
        structureBody = text(R.string.ui_tree_loading);
        scrollOffset = 0;
        drawCard();
        final int generation = ++structureGeneration;
        new Thread(() -> {
            try {
                UiTreeReader.Result result = UiTreeReader.read(getContext());
                post(() -> {
                    if (!structureMode || generation != structureGeneration) return;
                    structureLoading = false;
                    setStructureSnapshot(result);
                    Log.i(TAG, "Page structure loaded package=" + result.packageName
                            + " nodes=" + result.nodes.size() + " rows=" + structureTotal);
                    filterStructure("");
                    if (structureTotal > 0 && getContext().getSharedPreferences("appearance", Context.MODE_PRIVATE)
                            .getBoolean(STRUCTURE_SEARCH_ON_OPEN, false)) {
                        openStructureInput(false);
                    }
                });
            } catch (Exception error) {
                Log.w(TAG, "Page structure read failed: " + error.getClass().getSimpleName());
                post(() -> {
                    if (!structureMode || generation != structureGeneration) return;
                    structureLoading = false;
                    structureFailed = true;
                    structureBody = error instanceof java.io.IOException
                            ? error.getMessage() : text(R.string.ui_tree_dump);
                    drawCard();
                });
            }
        }, "ui-tree-card").start();
    }

    private void exitStructure() {
        structureMode = false;
        structureSnapshot = null;
        structureRows = Collections.emptyList();
        structureDraft = null;
        structureBody = "";
        structureGeneration++;
        reading = chatReading;
        scrollOffset = chatScrollOffset;
        Log.i(TAG, "Returned to chat scroll=" + scrollOffset);
        drawCard();
    }

    private void filterStructure(String query) {
        structureQuery = query;
        List<String> matches = UiTreeSearchActivity.filter(structureRows, query);
        structureHits = matches.size();
        structureBody = matches.isEmpty() ? text(R.string.ui_tree_no_match)
                : android.text.TextUtils.join("\n", matches);
        scrollOffset = 0;
        Log.d(TAG, structureTitle());
        drawCard();
    }

    private String structureTitle() {
        if (structureLoading || structureFailed) return text(R.string.ui_tree_title);
        return getContext().getString(R.string.ui_tree_count, structureHits, structureTotal);
    }

    private void openStructureInput(boolean editing) {
        if (structureLoading || structureFailed) return;
        int generation = structureGeneration;
        String initial = editing ? (structureDraft != null ? structureDraft
                : android.text.TextUtils.join("\n", structureRows)) : structureQuery;
        UiTreeDigest.Redaction prefill = editing ? UiTreeWindow.redact(getContext(), initial) : null;
        UiTreeSearchActivity.open(getContext(), window.width, structureRows,
                editing ? prefill.text : initial, editing, editing ? prefill.count : 0,
                (activity, value, submitted) -> {
                    if (!structureMode || generation != structureGeneration) return;
                    if (editing && value != null) {
                        if (!value.equals(prefill.text)) structureDraft = value;
                        if (submitted) {
                            listener.sendStructureText(UiTreeSearchActivity.limitText(activity, value));
                        }
                    }
                    String query = editing ? structureQuery : value;
                    if (overlayWindow.owns(this)) {
                        restoreStructureSearch(this, query);
                    } else if (OverlayService.view() == null) {
                        boolean requested = OverlayService.requestOpen(activity, OverlayForm.CARD,
                                compatibility, null, card -> restoreStructureSearch(card, query));
                        Log.i(TAG, "Page structure card reopen requested=" + requested);
                    }
                });
    }

    private void openStructureActions() {
        int generation = structureGeneration;
        if (UiTreeActionActivity.open(getContext(), window.width, structureSnapshot,
                (activity, result) -> {
                    OverlayService.setNodeActionsOpen(false);
                    setVisibility(VISIBLE);
                    if (!structureMode || generation != structureGeneration) return;
                    setStructureSnapshot(result);
                    if (overlayWindow.owns(this)) {
                        restoreStructure(this, structureQuery);
                    } else if (OverlayService.view() == null) {
                        boolean requested = OverlayService.requestOpen(activity, OverlayForm.CARD, compatibility,
                                null, card -> restoreStructure(card, structureQuery));
                        Log.i(TAG, "Page structure action card reopen requested=" + requested);
                    }
                })) {
            OverlayService.setNodeActionsOpen(true);
            setVisibility(INVISIBLE);
        } else {
            Toast.makeText(getContext(), R.string.ui_tree_action_open_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private void setStructureSnapshot(UiTreeReader.Result snapshot) {
        structureSnapshot = snapshot;
        structureRows = snapshot.rows;
        structureTotal = structureRows.size();
    }

    private void restoreStructureSearch(FloatingCard card, String query) {
        restoreStructure(card, query);
        Log.i(TAG, "Page structure search returned title=" + card.structureTitle());
    }

    private void restoreStructure(FloatingCard card, String query) {
        card.structureMode = true;
        card.structureDraft = structureDraft;
        card.setStructureSnapshot(structureSnapshot);
        card.chatReading = chatReading;
        card.chatScrollOffset = chatScrollOffset;
        card.filterStructure(query);
    }

    private int statusColor() {
        if (state.analysisPending) return ANALYZING_COLOR;
        return state.analysisShown && state.overlayAnalysisFailed && !state.subtitleShown ? FAILED_COLOR : PROTECTED_COLOR;
    }

    private void updateContent(CardLayout card, String message) {
        boolean layoutChanged = card != contentLayout;
        if (!layoutChanged && message.equals(renderedBody)) return;
        boolean streaming = state.streaming;
        boolean fade = !structureMode && !streaming && !layoutChanged && content != null && animationsEnabled() && transitionFrom == null;
        OverlayText outgoing = content;
        stopContentFade();
        content = new OverlayText(message, card);
        renderedBody = message;
        contentLayout = card;
        scrollOffset = !structureMode && state.subtitleShown && followLatestSubtitle ? content.maxScroll() : Math.min(scrollOffset, content.maxScroll());
        if (!fade) return;
        previousContent = outgoing;
        contentAlpha = 0;
        ValueAnimator animation = ValueAnimator.ofInt(0, 255);
        contentFade = animation;
        animation.setDuration(CONTENT_FADE_MS);
        animation.setInterpolator(new android.view.animation.LinearInterpolator());
        animation.addUpdateListener(frame -> {
            contentAlpha = (int) frame.getAnimatedValue();
            if (isAttachedToWindow()) drawCard();
        });
        animation.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator finished) {
                if (contentFade == finished) {
                    contentFade = null;
                    previousContent = null;
                }
            }
        });
        // Don't start a nested draw while the current buffer is locked.
        post(() -> { if (contentFade == animation) animation.start(); });
    }

    private void stopContentFade() {
        ValueAnimator running = contentFade;
        contentFade = null;
        previousContent = null;
        contentAlpha = 255;
        if (running != null) {
            running.removeAllUpdateListeners();
            running.removeAllListeners();
            running.cancel();
        }
    }

    private void drawOverlayMenu(Canvas canvas, float width, float height) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        OverlayRenderer.drawSurface(canvas, paint, width, height, CARD_RADIUS,
                metrics, state.edgeHighlight, state.accent);
        float rowHeight = height / menuRows();
        float font = OverlayRenderer.textDp(TITLE_SP, metrics);
        for (int row = 0; row < menuRows(); row++) {
            OverlayTouch action = menuAction(row);
            String label = row == 0 ? "‹  " + text(R.string.overlay_action_back) : actionLabel(action);
            if (menu == OverlayMenu.SIZES && action.name().equals(placement.cardSize.name())) label += "  ✓";
            OverlayRenderer.drawCenteredText(canvas, paint, label, CARD_PAD, (row + .5f) * rowHeight,
                    font, actionEnabled(action) ? WINDOW_INK : WINDOW_MUTED, row == 0, width - 2f * CARD_PAD);
        }
    }
    private Rect usableBounds() {
        WindowMetrics metrics = getContext().getSystemService(WindowManager.class).getCurrentWindowMetrics();
        Insets insets = metrics.getWindowInsets().getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
        Rect bounds = new Rect(metrics.getBounds());
        bounds.inset(insets.left, insets.top, insets.right, insets.bottom);
        return bounds;
    }

    private SizeLimits sizeLimits() {
        return new SizeLimits(usableBounds(), getResources().getDisplayMetrics().density);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(value, max));
    }

    private static final class SizeLimits {
        final int width;
        final int height;
        final int minWidth;
        final int minHeight;
        final long halfArea;
        final float density;

        SizeLimits(Rect bounds, float density) {
            this.density = density;
            width = Math.max(1, (int) (bounds.width() / density));
            height = Math.max(1, (int) (bounds.height() / density));
            halfArea = (long) bounds.width() * bounds.height() / 2;
            minWidth = Math.min(MIN_WIDTH, width);
            minHeight = Math.min(MIN_HEIGHT, maxHeightFor(minWidth));
        }

        int maxWidthFor(int heightDp) {
            return Math.max(1, Math.min(width,
                    (int) (halfArea / Math.max(1, Math.round(heightDp * density)) / density)));
        }

        int maxHeightFor(int widthDp) {
            return Math.max(1, Math.min(height,
                    (int) (halfArea / Math.max(1, Math.round(widthDp * density)) / density)));
        }

    }


    private float sp(float value) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, getResources().getDisplayMetrics());
    }

    private int dp(int size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }

}
