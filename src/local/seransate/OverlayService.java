package local.seransate;

import android.app.AppOpsManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.view.ContextThemeWrapper;
import android.view.Display;
import android.view.Gravity;
import android.view.WindowInsets;
import android.view.WindowManager;

import java.lang.ref.WeakReference;
import java.util.function.Consumer;

/** Owns the visible overlay independently of the settings task. Window changes run on the main thread. */
public final class OverlayService extends Service implements FloatingCard.Listener {
    interface ActivityListener extends FloatingCard.Listener {
        void openFromEntrance(OverlayEntrance.Action action);
        void runEntranceAction(OverlayEntrance.Action action);
        void entranceChanged();
        void restoreWindowAnalysis(String answer, boolean failed, boolean audio, boolean partial,
                ScreenAnalysisDecision screenInput, AnalysisShare.Result shareResult);
        void analysisChanged();
    }

    private static final String CHANNEL = "privacy_window";
    private static final int NOTIFICATION_ID = 1972;
    private static final String CLOSE = "local.seransate.action.CLOSE_FROM_NOTIFICATION";
    static final String ENTRANCE_FAILURES = "overlayEntranceFailures";
    private static final String REQUEST = "overlayRequest";
    private static volatile OverlayService current;
    private static WeakReference<ActivityListener> activity = new WeakReference<>(null);
    private static int nextRequest;
    private static OpenRequest pendingOpen;
    private static Consumer<ActivityListener> pendingAction;
    private static boolean entranceSuspended;
    private static boolean nodeActionsOpen;
    private static volatile OverlayEntrance.Mode blockedEntranceMode;
    private static volatile boolean entranceServiceUnavailable;

    private final OverlayWindowHost<FloatingCard> window = new OverlayWindowHost<>(FloatingCard.CAPTURE_NONE);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable checkPermission = this::refreshPermission;
    private final AppOpsManager.OnOpChangedListener appOpsListener = (op, name) -> {
        if (name == null || getPackageName().equals(name)) main.post(checkPermission);
    };
    private FloatingCard.Placement placement;
    private FloatingIsland entrance;
    private OverlayEntrance.Action firstFrameAction;
    private SharedPreferences preferences;
    private FloatingCard.RenderState latest;
    private volatile WindowAnalysis analysis;
    private FloatingCard.RenderState detachedResult;
    private BroadcastReceiver shareTargetChanges;
    private final Runnable projectionListener = this::onProjectionChanged;
    private final Runnable captionListener = this::onCaptionsChanged;
    private WindowManager manager;
    private Context windowContext;
    private boolean foreground;

    static void connect(ActivityListener listener) {
        activity = new WeakReference<>(listener);
        FloatingCard card = view();
        OverlayService service = current;
        if (service != null && card != null && service.detachedResult != null) {
            FloatingCard.RenderState result = service.detachedResult;
            service.detachedResult = null;
            listener.restoreWindowAnalysis(result.analysisResult, result.overlayAnalysisFailed, result.audioSource,
                    false, result.screenInput, result.shareResult);
        }
        if (card != null) card.post(card::drawCard);
    }

    static void disconnect(ActivityListener listener) {
        if (activity.get() != listener) return;
        OverlayService service = current;
        if (service != null) service.latest = listener.readState();
        activity.clear();
    }

    static void resumeAction(ActivityListener listener) {
        if (activity.get() != listener) return;
        Consumer<ActivityListener> work = pendingAction;
        pendingAction = null;
        if (work != null) work.accept(listener);
    }

    static FloatingCard view() {
        OverlayService service = current;
        return service == null ? null : service.window.view();
    }

    static boolean owns(FloatingCard view) {
        return view != null && view() == view;
    }

    static boolean captionSelection(boolean fallback) {
        OverlayService service = current;
        return service == null || service.window.view() == null ? fallback : service.latest.subtitleShown;
    }

    static boolean analysisBusy() {
        OverlayService service = current;
        return service != null && service.analysis != null;
    }

    static boolean submitAnalysis(AnalysisJob job, AnalysisJob.Work work, ScreenCaptureService.AnalysisHold hold,
            boolean usesProjection, FloatingCard.RenderState initial) {
        OverlayService service = current;
        if (service == null || service.window.protection() != FloatingCard.CAPTURE_SKIPPED
                || !Settings.canDrawOverlays(service) || service.analysis != null) return false;
        WindowAnalysis run = service.new WindowAnalysis(job, hold, usesProjection, initial);
        service.analysis = run;
        job.request.setProgress(run::receive);
        job.start(work, run);
        return true;
    }

    static void cancelAnalysis() {
        OverlayService service = current;
        if (service != null) service.clearAnalysis(true);
    }

    static void announceAnalysisHistoryChanged() {
        ActivityListener listener = activity.get();
        if (listener != null) listener.analysisChanged();
    }

    static int protection() {
        OverlayService service = current;
        return service == null ? FloatingCard.CAPTURE_NONE : service.window.protection();
    }

    static void suspendEntrance(boolean suspended) {
        entranceSuspended = suspended;
        OverlayService service = current;
        if (service != null) service.entrance.setSuspended(suspended || nodeActionsOpen);
    }

    static void setNodeActionsOpen(boolean open) {
        nodeActionsOpen = open;
        suspendEntrance(entranceSuspended);
    }

    static void refreshEntrance(Context owner, boolean activityResumed) {
        OverlayService service = current;
        if (service != null) {
            service.updateEntrance();
            service.stopIfIdle();
            return;
        }
        SharedPreferences prefs = owner.getSharedPreferences("appearance", MODE_PRIVATE);
        if (!activityResumed || !canKeepEntrance(owner, prefs)) return;
        try {
            owner.startForegroundService(new Intent(owner, OverlayService.class));
        } catch (IllegalStateException | SecurityException denied) {
            entranceServiceUnavailable = true;
        }
    }

    static void retryEntrance() {
        blockedEntranceMode = null;
        entranceServiceUnavailable = false;
    }

    static boolean canNotify(Context context) {
        NotificationManager notifications = context.getSystemService(NotificationManager.class);
        NotificationChannel channel = notifications.getNotificationChannel(CHANNEL);
        return notifications.areNotificationsEnabled()
                && (channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE);
    }

    static String entranceFallback(Context context, OverlayEntrance.Mode mode) {
        if (mode == OverlayEntrance.Mode.OFF) return "";
        if (entranceServiceUnavailable) return "app";
        if (mode == OverlayEntrance.Mode.NOTIFICATION) return canNotify(context) ? "" : "app";
        if (canMountEntrance(context, mode)) return "";
        return canNotify(context) ? "notification" : "app";
    }

    private static boolean canMountEntrance(Context context, OverlayEntrance.Mode mode) {
        return mode.floating() && mode != blockedEntranceMode && Settings.canDrawOverlays(context);
    }

    private static boolean canKeepEntrance(Context context, SharedPreferences prefs) {
        OverlayEntrance.Mode mode = OverlayEntrance.read(prefs);
        return mode != OverlayEntrance.Mode.OFF && (canMountEntrance(context, mode) || canNotify(context));
    }

    static void refreshEntranceStatus() {
        OverlayService service = current;
        if (service == null) return;
        if (Looper.myLooper() == Looper.getMainLooper()) service.updateEntranceStatus();
        else service.main.post(service::updateEntranceStatus);
    }

    static boolean requestOpen(Context owner, FloatingCard.OverlayForm form, boolean compatibility,
            OverlayEntrance.Action action) {
        return requestOpen(owner, form, compatibility, action, null);
    }

    static boolean requestOpen(Context owner, FloatingCard.OverlayForm form, boolean compatibility,
            OverlayEntrance.Action action, Consumer<FloatingCard> initializeCard) {
        OpenRequest request = new OpenRequest(++nextRequest, form, compatibility, action, initializeCard);
        pendingOpen = request;
        try {
            owner.startForegroundService(new Intent(owner, OverlayService.class).putExtra(REQUEST, request.id));
            return true;
        } catch (IllegalStateException | SecurityException denied) {
            if (pendingOpen == request) pendingOpen = null;
            return false;
        }
    }

    static void closeWindow() {
        pendingOpen = null;
        pendingAction = null;
        OverlayService service = current;
        if (service != null) service.removeWindow();
    }

    @Override public void onCreate() {
        super.onCreate();
        Display defaultDisplay = getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        Context display = createWindowContext(defaultDisplay, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null);
        windowContext = new ContextThemeWrapper(display, R.style.IsoldeTheme);
        manager = display.getSystemService(WindowManager.class);
        preferences = getSharedPreferences("appearance", MODE_PRIVATE);
        placement = new FloatingCard.Placement(preferences);
        entrance = new FloatingIsland(windowContext, manager, preferences,
                () -> preferences.getBoolean("web_reduceMotion", false), this::openFromEntrance,
                this::openSettings, this::removeFloatingEntrance, this::recordEntranceFailure);
        entrance.setSuspended(entranceSuspended || nodeActionsOpen);
        latest = new FloatingCard.RenderState("", "", preferences.getString("note", ""), 100, 0xffd3c9ff,
                false, false, false, false, false, false, false, false, true, true, false, false, false, false, null, null);
        shareTargetChanges = AnalysisShare.watchDshGo(this, () -> {
            FloatingCard card = window.view();
            if (card != null) card.refreshShareTarget();
        });
        getSystemService(AppOpsManager.class).startWatchingMode(
                AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, getPackageName(), appOpsListener);
        ScreenCaptureService.addStateListener(projectionListener);
        ScreenCaptureService.CAPTIONS.addListener(captionListener);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && CLOSE.equals(intent.getAction())) {
            close();
            stopIfIdle();
            return START_NOT_STICKY;
        }
        if (!foreground) {
            try {
                Notification notification = notification(false);
                if (Build.VERSION.SDK_INT >= 34) {
                    startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
                } else {
                    startForeground(NOTIFICATION_ID, notification);
                }
                foreground = true;
            } catch (IllegalStateException | SecurityException denied) {
                entranceServiceUnavailable = true;
                OpenRequest request = pendingOpen;
                if (request != null && intent != null && intent.getIntExtra(REQUEST, -1) == request.id) {
                    pendingOpen = null;
                    ActivityListener listener = activity.get();
                    if (listener != null) listener.lost(null, "attach_failed", getString(R.string.overlay_service_failed));
                }
                announceEntranceChanged();
                stopSelf(startId);
                return START_NOT_STICKY;
            }
        }
        current = this;
        entranceServiceUnavailable = false;
        updateEntrance();
        announceEntranceChanged();
        OpenRequest request = pendingOpen;
        if (request != null && intent != null && intent.getIntExtra(REQUEST, -1) == request.id) {
            pendingOpen = null;
            attach(request);
        } else {
            stopIfIdle();
        }
        return START_NOT_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        entrance.relayout();
    }

    @Override public void onDestroy() {
        unregisterReceiver(shareTargetChanges);
        getSystemService(AppOpsManager.class).stopWatchingMode(appOpsListener);
        ScreenCaptureService.removeStateListener(projectionListener);
        ScreenCaptureService.CAPTIONS.removeListener(captionListener);
        clearAnalysis(false);
        main.removeCallbacksAndMessages(null);
        entrance.release();
        firstFrameAction = null;
        OverlayWindowHost.Attachment<FloatingCard> old = window.retire();
        if (old != null) {
            ScreenCaptureService.CAPTIONS.stopForWindow();
            old.remove(FloatingCard::releaseControls);
        }
        if (current == this) current = null;
        FloatingCard.Listener listener = activity.get();
        if (old != null && listener != null) listener.detached();
        super.onDestroy();
    }

    private Notification notification(boolean cardOpen) {
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(CHANNEL,
                getString(R.string.overlay_service_channel), NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 1, activityIntent(), PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_privacy_tile)
                .setContentTitle(getString(R.string.overlay_service_channel))
                .setContentText(getString(R.string.overlay_service_message))
                .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true);
        if (cardOpen) {
            PendingIntent close = PendingIntent.getService(this, 2,
                    new Intent(this, OverlayService.class).setAction(CLOSE), PendingIntent.FLAG_IMMUTABLE);
            builder.addAction(new Notification.Action.Builder(null, getString(R.string.overlay_service_close), close).build());
        } else {
            Intent launch = activityIntent().setAction(PrivacyWindowShortcutActivity.ACTION);
            PendingIntent openWindow = PendingIntent.getActivity(this, 3, launch, PendingIntent.FLAG_IMMUTABLE);
            builder.addAction(new Notification.Action.Builder(null, getString(R.string.open_privacy_window), openWindow).build());
        }
        return builder.build();
    }

    private void updateNotification(boolean cardOpen) {
        if (foreground) getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, notification(cardOpen));
    }

    private boolean keepEntrance() {
        return canKeepEntrance(this, preferences);
    }

    private void updateEntrance() {
        OverlayEntrance.Mode mode = OverlayEntrance.read(preferences);
        entrance.setWindowOpen(window.view() != null);
        entrance.setMode(canMountEntrance(this, mode) ? mode : OverlayEntrance.Mode.OFF);
        updateEntranceStatus();
    }

    private void updateEntranceStatus() {
        if (current != this || window.view() != null || OverlayEntrance.read(preferences) != OverlayEntrance.Mode.BALL) {
            return;
        }
        FloatingCard.RenderState state = readState();
        int color = state.analysisPending ? 0xffe8a46b : state.overlayAnalysisFailed ? 0xffe06b6b
                : strictSessionReady() ? 0xff58c08a : 0xffa7aaa3;
        entrance.setStatus(color, state.analysisPending);
    }

    private void removeFloatingEntrance() {
        OverlayEntrance.write(preferences, OverlayEntrance.Mode.NOTIFICATION);
        retryEntrance();
        updateEntrance();
        stopIfIdle();
        announceEntranceChanged();
    }

    private void recordEntranceFailure() {
        OverlayEntrance.Mode mode = OverlayEntrance.read(preferences);
        if (!mode.floating() || mode == blockedEntranceMode) return;
        blockedEntranceMode = mode;
        int count = preferences.getInt(ENTRANCE_FAILURES, 0);
        if (count < Integer.MAX_VALUE) preferences.edit().putInt(ENTRANCE_FAILURES, count + 1).apply();
        entrance.setMode(OverlayEntrance.Mode.OFF);
        stopIfIdle();
        announceEntranceChanged();
    }

    private void announceEntranceChanged() {
        ActivityListener listener = activity.get();
        if (listener != null) listener.entranceChanged();
    }

    private Intent activityIntent() {
        return new Intent(this, ProbeActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    }

    private boolean strictSessionReady() {
        PrivacyBackend.Kind backend = PrivacyBackend.Kind.fromId(preferences.getString(RootPrivacySession.SELECTED, ""));
        return RootPrivacyInstrumentation.hasSession(backend == null ? PrivacyBackend.Kind.WIRELESS : backend);
    }

    private void attach(OpenRequest request) {
        if (window.view() != null) removeAttachment();
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        if (request.compatibility) flags |= WindowManager.LayoutParams.FLAG_SECURE;
        float density = windowContext.getResources().getDisplayMetrics().density;
        WindowManager.LayoutParams layout = new WindowManager.LayoutParams(
                Math.round(FloatingCard.CARD_WIDTH * density), Math.round(FloatingCard.CARD_HEIGHT * density),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT);
        layout.gravity = Gravity.TOP | Gravity.LEFT;
        layout.setFitInsetsTypes(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
        layout.setFitInsetsIgnoringVisibility(true);
        layout.setTitle(getApplicationInfo().loadLabel(getPackageManager()));
        FloatingCard card = new FloatingCard(windowContext, window, placement, this, layout,
                request.form, request.compatibility);
        if (request.compatibility ? !preferences.getBoolean("compatibilityWindow", false)
                : !strictSessionReady()) {
            lost(card, "session_unavailable", getString(R.string.overlay_service_session_unavailable));
            return;
        }
        if (!Settings.canDrawOverlays(this)) {
            lost(card, "overlay_permission_revoked", getString(R.string.overlay_service_permission));
            return;
        }
        try {
            entrance.setWindowOpen(true);
            firstFrameAction = request.action;
            if (request.initializeCard != null) request.initializeCard.accept(card);
            window.attach(card, manager, layout);
            main.postDelayed(checkPermission, 750L);
        } catch (WindowManager.BadTokenException | SecurityException failure) {
            firstFrameAction = null;
            lost(card, "attach_failed", getString(R.string.overlay_service_failed));
        }
    }

    private void refreshPermission() {
        main.removeCallbacks(checkPermission);
        boolean overlayAllowed = Settings.canDrawOverlays(this);
        if (!overlayAllowed) blockedEntranceMode = null;
        FloatingCard view = window.view();
        if (view == null) {
            updateEntrance();
            stopIfIdle();
            announceEntranceChanged();
        // During an Activity handoff this ROM reports a transient denial for the hidden card.
        // Keep polling. WindowManager still enforces the actual overlay permission.
        } else if (!overlayAllowed && !nodeActionsOpen && !FollowUpActivity.editing(view)) {
            lost(view, "overlay_permission_revoked", getString(R.string.overlay_service_permission));
        } else {
            main.postDelayed(checkPermission, 750L);
        }
    }

    private void removeAttachment() {
        firstFrameAction = null;
        main.removeCallbacks(checkPermission);
        clearAnalysis(false);
        OverlayWindowHost.Attachment<FloatingCard> old = window.retire();
        if (old != null) {
            ScreenCaptureService.CAPTIONS.stopForWindow();
            old.remove(FloatingCard::releaseControls);
        }
        if (old != null) updateNotification(false);
        updateEntrance();
    }

    private void removeWindow() {
        removeAttachment();
        stopIfIdle();
    }

    private void stopIfIdle() {
        if (pendingOpen != null || window.view() != null || keepEntrance()) return;
        if (current == this) current = null;
        if (foreground) stopForeground(STOP_FOREGROUND_REMOVE);
        foreground = false;
        stopSelf();
    }

    @Override public FloatingCard.RenderState readState() {
        FloatingCard.Listener listener = activity.get();
        if (listener != null) latest = listener.readState();
        FloatingCard.RenderState base = listener == null
                ? latest.withCaptions(ScreenCaptureService.CAPTIONS.snapshot()) : latest;
        WindowAnalysis run = analysis;
        return run == null ? base : base.withWindowAnalysis(run.answer, true, false, run.audio, run.partial, null, null);
    }

    @Override public void close() {
        FloatingCard.Listener listener = activity.get();
        if (listener != null) listener.close();
        else closeWindow();
    }

    private void openFromEntrance(OverlayEntrance.Action action) {
        if (window.view() != null || pendingOpen != null) return;
        if (!strictSessionReady() || !Settings.canDrawOverlays(this)) {
            dispatchToActivity(listener -> listener.openFromEntrance(OverlayEntrance.Action.OPEN));
            return;
        }
        ActivityListener listener = activity.get();
        if (action == OverlayEntrance.Action.OPEN || listener == null) {
            attach(new OpenRequest(0, FloatingCard.OverlayForm.CARD, false,
                    action == OverlayEntrance.Action.OPEN ? null : action));
        } else {
            listener.openFromEntrance(action);
        }
    }

    @Override public void act(FloatingCard.OverlayTouch action) {
        if (action == FloatingCard.OverlayTouch.SUBTITLE && activity.get() == null
                && ScreenCaptureService.CAPTIONS.snapshot().active) {
            ScreenCaptureService.CAPTIONS.stop();
            return;
        }
        dispatch(listener -> listener.act(action));
    }

    @Override public void sendStructureText(String text) {
        dispatch(listener -> listener.sendStructureText(text));
    }

    @Override public void openQuestion(FloatingCard view, String context) {
        dispatch(listener -> {
            if (window.owns(view)) listener.openQuestion(view, context);
        });
    }

    private void dispatch(Consumer<ActivityListener> work) {
        ActivityListener listener = activity.get();
        if (listener != null) {
            work.accept(listener);
            return;
        }
        dispatchToActivity(work);
    }

    private void dispatchToActivity(Consumer<ActivityListener> work) {
        pendingAction = work;
        main.postDelayed(() -> { if (pendingAction == work) pendingAction = null; }, 5000L);
        if (!openSettings()) pendingAction = null;
    }

    private boolean openSettings() {
        try {
            startActivity(activityIntent());
            return true;
        } catch (IllegalStateException | SecurityException denied) {
            return false;
        }
    }

    @Override public boolean excludeFromCapture(FloatingCard view) {
        FloatingCard.Listener listener = activity.get();
        return listener == null ? StrictSurfaceProtection.exclude(view) == StrictSurfaceProtection.Outcome.EXCLUDED
                : listener.excludeFromCapture(view);
    }

    @Override public void protectionUnavailable() {
        FloatingCard.Listener listener = activity.get();
        if (listener != null) listener.protectionUnavailable();
        else {
            RootPrivacyInstrumentation.invalidateSession();
            closeWindow();
        }
    }

    @Override public void surfaceReady(FloatingCard view) {
        FloatingCard.Listener listener = activity.get();
        if (listener != null) listener.surfaceReady(view);
    }

    @Override public void framePresented(boolean compatibility) {
        updateNotification(true);
        FloatingCard.Listener listener = activity.get();
        if (listener != null) listener.framePresented(compatibility);
        OverlayEntrance.Action action = firstFrameAction;
        firstFrameAction = null;
        FloatingCard card = window.view();
        if (action == null || compatibility || card == null) return;
        main.post(() -> {
            if (!window.owns(card) || window.protection() != FloatingCard.CAPTURE_SKIPPED
                    || !Settings.canDrawOverlays(this)) return;
            ActivityListener active = activity.get();
            if (active == null) {
                finishAnalysis(getString(R.string.overlay_entrance_media_unavailable), true, false, false);
            } else {
                active.runEntranceAction(action);
            }
        });
    }

    @Override public void suspended() {
        FloatingCard.Listener listener = activity.get();
        if (listener != null) listener.suspended();
    }

    @Override public void detached() {
        firstFrameAction = null;
        ScreenCaptureService.CAPTIONS.stopForWindow();
        clearAnalysis(false);
        FloatingCard.Listener listener = activity.get();
        if (listener != null) listener.detached();
        updateNotification(false);
        updateEntrance();
        stopIfIdle();
    }

    @Override public void lost(FloatingCard view, String code, String message) {
        FloatingCard.Listener listener = activity.get();
        if (listener != null) listener.lost(view, code, message);
        if (window.owns(view) || window.view() == null) removeWindow();
    }

    private void onProjectionChanged() {
        WindowAnalysis run = analysis;
        if (run != null && run.usesProjection && !ScreenCaptureService.isActive()) clearAnalysis(true);
    }

    private void onCaptionsChanged() {
        if (activity.get() != null || window.view() == null) return;
        String error = ScreenCaptureService.CAPTIONS.snapshot().error;
        if (error.isEmpty()) redrawWindow();
        else finishAnalysis(error, true, false, false);
    }

    private void clearAnalysis(boolean announce) {
        WindowAnalysis run = analysis;
        if (run != null) {
            run.job.cancel();
            run.release();
            analysis = null;
            if (announce) finishAnalysis(getString(R.string.analysis_job_cancelled), true, run.audio, false);
        }
        if (!announce) detachedResult = null;
    }

    private void finishAnalysis(String answer, boolean failed, boolean audio, boolean partial) {
        finishAnalysis(answer, failed, audio, partial, null, null);
    }

    private void finishAnalysis(String answer, boolean failed, boolean audio, boolean partial,
            ScreenAnalysisDecision screenInput, AnalysisShare.Result shareResult) {
        String visible = ProbeActivity.displayAnalysisText(answer);
        if (visible.isEmpty()) {
            visible = getString(R.string.analysis_job_empty);
            failed = true;
        }
        ActivityListener listener = activity.get();
        if (listener != null) {
            listener.restoreWindowAnalysis(visible, failed, audio, partial, screenInput, shareResult);
        } else {
            latest = latest.withWindowAnalysis(visible, false, failed, audio, false, screenInput, shareResult);
            detachedResult = latest;
            redrawWindow();
        }
    }

    private void redrawWindow() {
        FloatingCard card = window.view();
        if (card != null) card.drawCard();
    }

    private final class WindowAnalysis implements AnalysisJob.Owner {
        private static final long REFRESH_MS = 75;
        final AnalysisJob job;
        final boolean usesProjection;
        final boolean audio;
        private final ScreenCaptureService.AnalysisHold hold;
        private final Runnable draw = this::deliverLatest;
        private boolean queued;
        private boolean released;
        private String incoming = "";
        String answer;
        boolean partial;

        WindowAnalysis(AnalysisJob job, ScreenCaptureService.AnalysisHold hold, boolean usesProjection,
                FloatingCard.RenderState initial) {
            this.job = job;
            this.hold = hold;
            this.usesProjection = usesProjection;
            audio = initial.audioSource;
            answer = initial.analysisResult;
        }

        synchronized void receive(String text) {
            if (released || text == null || text.isEmpty()) return;
            incoming = text;
            if (queued) return;
            queued = true;
            main.postDelayed(draw, partial ? REFRESH_MS : 0);
        }

        private void deliverLatest() {
            synchronized (this) {
                queued = false;
                if (released) return;
                answer = ProbeActivity.displayAnalysisText(incoming);
                partial = !answer.isEmpty();
            }
            redrawWindow();
        }

        void release() {
            synchronized (this) {
                released = true;
                main.removeCallbacks(draw);
                incoming = "";
            }
            if (hold != null) hold.close();
        }

        @Override public boolean completed(AnalysisJob completed, AnalysisProvider.AnalysisResult result) {
            if (completed != job || analysis != this) return false;
            if (!Settings.canDrawOverlays(OverlayService.this)) {
                refreshPermission();
                return false;
            }
            if (usesProjection && !ScreenCaptureService.isActive()) {
                clearAnalysis(true);
                return false;
            }
            release();
            analysis = null;
            boolean empty = result.answer == null || result.answer.trim().isEmpty();
            AnalysisShare.Result shareResult = empty ? null : new AnalysisShare.Result(job, result);
            finishAnalysis(result.answer, empty, audio, false, job.request.screenInput(), shareResult);
            return !empty;
        }

        @Override public void failed(AnalysisJob completed, String message) {
            if (completed != job || analysis != this) return;
            release();
            analysis = null;
            finishAnalysis(message, true, audio, partial, job.request.screenInput(), null);
        }
    }

    private static final class OpenRequest {
        final int id;
        final FloatingCard.OverlayForm form;
        final boolean compatibility;
        final OverlayEntrance.Action action;

        final Consumer<FloatingCard> initializeCard;

        OpenRequest(int id, FloatingCard.OverlayForm form, boolean compatibility, OverlayEntrance.Action action) {
            this(id, form, compatibility, action, null);
        }

        OpenRequest(int id, FloatingCard.OverlayForm form, boolean compatibility,
                OverlayEntrance.Action action, Consumer<FloatingCard> initializeCard) {
            this.initializeCard = initializeCard;
            this.id = id;
            this.form = form;
            this.compatibility = compatibility;
            this.action = action;
        }
    }
}
