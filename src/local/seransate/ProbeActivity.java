package local.seransate;

import local.seransate.FloatingCard.OverlayForm;
import local.seransate.ScreenAnalysisDecision.Reason;
import static local.seransate.FloatingCard.CAPTURE_SECURE;
import static local.seransate.FloatingCard.CAPTURE_SKIPPED;
import static local.seransate.FloatingCard.CAPTURE_NONE;



import android.Manifest;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.AppOpsManager;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.app.NotificationManager;
import android.provider.Settings;
import android.text.InputType;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Date;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.io.IOException;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import android.widget.Toast;
import java.text.SimpleDateFormat;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.IntConsumer;

public final class ProbeActivity extends Activity {
    private static final String TAG = "CaptureProbe";
    private static final int PANEL = 0xfff7f8f2;
    private static final int BORDER = 0xffcdd3c6;
    private static final int INK = 0xff20251e;
    private static final int MUTED = 0xff535d51;
    private static final int ACCENT = 0xff546139;
    private static final int ACCENT_INK = 0xff20261a;
    private static final int MINT = 0xff365b3f;
    private static final int WARN = 0xff8a3e25;
    private static final int WINDOW_WARN = 0xffffb4a0;
    private static final int ANALYSIS_MAX_CHARS = 6000;
    private static final long ANALYSIS_STREAM_REFRESH_MS = 75;
    private static final int MIN_OPACITY = 25;
    private static final int AUDIO_PERMISSION_REQUEST = 32;
    private static final int AUDIO_SECONDS = 12;
    private static final String COMPATIBILITY_WINDOW = "compatibilityWindow";
    private static final int SCREEN_CONSENT = 31;
    private static final String MAGISK_PACKAGE = "com.topjohnwu.magisk";
    private static final String KERNEL_SU_NEXT_PACKAGE = "com.rifsxd.ksunext";
    private static final String SHIZUKU_MANAGER = "moe.shizuku.privileged.api";
    private static final int WORKSPACE_CONSENT = 33;
    private static final int DIAGNOSTIC_EXPORT = 34;
    private static final String DEFAULT_ACCESS = "workspace";
    private static final String SCREEN_CAPTURE_BACKEND = "screenCaptureBackend";
    private static final String IMAGE_STRUCTURE = "imageStructure";
    private static final String MICROPHONE_FALLBACK = "audioMicrophoneFallback";
    private static final String SCREEN_PROJECTION = "projection";
    private static final String SCREEN_ROOT = "root";
    private static final int[] PALETTES = {0xffd3c9ff, 0xff95efdc, 0xffa5ddff, 0xffffc79d};

    private SharedPreferences preferences;
    private String note;
    private int opacityPercent;
    private int paletteIndex;
    private boolean roundCorners = true;
    private boolean edgeHighlight = true;
    private AlertDialog compatibilityConfirmation;
    private FollowUpActivity.Request followUp;
    private PrivacySessionManager privacySessions;
    private WirelessPairingUi wirelessPairing;
    private volatile boolean rootManagerAvailable;
    private volatile boolean kernelSuNextAvailable;
    private ScreenRootAccess screenRootAccess;
    private boolean refreshScreenRootOnResume;
    private static final int CLOSED_STAGE_HEIGHT = 222;
    private static final int OPEN_STAGE_HEIGHT = 177;
    private SettingsPage currentPage;
    private WebView webView;
    private AppUpdates appUpdates;
    private volatile String statusText = "";
    private String versionName = "";
    private long versionCode;
    private String signingFingerprint = "";
    private volatile CrashReports.Record lastCrash;
    private volatile String hiddenApiStatus = "not_checked";
    private volatile String overlayFailure = "";
    private volatile String diagnosticExportStatus = "";
    private boolean diagnosticExportPending;
    private boolean diagnosticExportBundle;
    private volatile boolean projectionConsentPending;
    private String projectionConsentMode;
    private volatile String projectionStatus = "";
    private volatile String projectionError = "";
    private volatile AnalysisStatus webAnalysisStatus =
            new AnalysisStatus(0, false, false, false, "", false, false, null, null);
    private boolean analysisPending;
    private boolean analysisShown;
    private boolean analysisFailed;
    private boolean overlayAnalysisFailed;
    private boolean audioSource;
    private boolean modelImage = true;
    private volatile boolean modelAudio;
    private volatile AnalysisProvider.RequestScope analysisRequest;
    private AnalysisJob analysisJob;
    private AnalysisRetry windowRetry;
    private boolean analysisWithoutProjection;
    private ScreenCaptureService.AnalysisHold mediaProjectionHold;
    private AnalysisStream analysisStream;
    private AnalysisRetry analysisRetry;
    private AnalysisProvider.RequestScope overlayQuestionRequest;
    private AnalysisHistory.Source analysisSource;
    private boolean pendingAudioAfterPermission;
    private boolean pendingSubtitlesAfterPermission;
    private volatile boolean activityResumed;
    private volatile boolean playbackChecking;
    private volatile AudioCapability.Observation playbackObservation = AudioCapability.Observation.UNCHECKED;
    private volatile AnalysisProvider.RequestScope microphoneCapture;
    private AlertDialog microphoneOffer;
    private boolean privacyEntryPending;
    private boolean uiTreeDemoPending;
    private volatile boolean reviewingAccess;
    private AnalysisProvider.RequestScope accessReview;
    private boolean captionsOnOpen;
    private boolean workspaceWriteRequested;
    private final JSONArray diagnostics = new JSONArray();
    private WorkspaceAccess workspace;
    private String attachedDocument;
    private boolean subtitleShown;
    private final Runnable captionListener = this::onCaptionsChanged;
    private String analysisResult = "";
    private ScreenAnalysisDecision overlayScreenInput;
    private AnalysisShare.Result overlayShareResult;
    private BroadcastReceiver shareTargetChanges;
    private final ExecutorService analysisWorker = Executors.newSingleThreadExecutor();
    private final ExecutorService localDataWorker = Executors.newSingleThreadExecutor();
    private final ExecutorService accountWorker = Executors.newSingleThreadExecutor();
    private final ExecutorService catalogWorker = Executors.newSingleThreadExecutor();
    private final ExecutorService searchWorker = Executors.newSingleThreadExecutor();
    private final Object searchLock = new Object();
    private volatile JSONObject searchState = searchState(null, false, "");
    private AnalysisProvider.RequestScope searchRequest;
    private volatile List<String> searchLinks = java.util.Collections.emptyList();
    private final Object catalogLock = new Object();
    private volatile JSONObject catalog = catalogState(null, false, false, "");
    private AnalysisProvider.RequestScope catalogRequest;
    private final Object accountLock = new Object();
    private long accountRevision;
    private volatile JSONObject accountBalance = accountState(false, null);
    private AnalysisHistory history;
    private final Runnable projectionListener = this::updateProjectionStatus;
    private final android.os.Handler windowHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final AppOpsManager.OnOpChangedListener overlayPermissionListener = (op, packageName) -> {
        if (AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW.equals(op)
                && (packageName == null || getPackageName().equals(packageName))) {
            runOnUiThread(this::refreshOverlayPermission);
        }
    };

    private static final class AnalysisStatus {
        final long revision;
        final boolean pending;
        final boolean failed;
        final boolean textQuestion;
        final String result;
        final boolean partial;
        final boolean retryable;
        final ScreenAnalysisDecision screenInput;
        final AnalysisShare.Result shareResult;

        AnalysisStatus(long revision, boolean pending, boolean failed, boolean textQuestion, String result,
                boolean partial, boolean retryable, ScreenAnalysisDecision screenInput, AnalysisShare.Result shareResult) {
            this.revision = revision;
            this.pending = pending;
            this.failed = failed;
            this.textQuestion = textQuestion;
            this.result = result;
            this.partial = partial;
            this.retryable = retryable;
            this.screenInput = screenInput;
            this.shareResult = shareResult;
        }
    }

    private static final class AnalysisRetry {
        final Runnable action;
        final boolean textQuestion;
        final boolean webVisible;

        AnalysisRetry(Runnable action, boolean textQuestion, boolean webVisible) {
            this.action = action;
            this.textQuestion = textQuestion;
            this.webVisible = webVisible;
        }
    }

    private final class AnalysisStream {
        final AnalysisProvider.RequestScope request;
        final AnalysisRetry retry;
        private final Runnable deliver = this::showLatest;
        private String latest = "";
        private String visible = "";
        private boolean scheduled;
        private boolean received;
        private boolean stopped;

        AnalysisStream(AnalysisProvider.RequestScope request, AnalysisRetry retry) {
            this.request = request;
            this.retry = retry;
        }

        synchronized void receive(String answer) {
            if (stopped || answer == null || answer.isEmpty()) return;
            latest = displayAnalysisText(answer);
            if (latest.isEmpty() || scheduled) return;
            scheduled = true;
            windowHandler.postDelayed(deliver, received ? ANALYSIS_STREAM_REFRESH_MS : 0);
            received = true;
        }

        synchronized boolean stop() {
            stopped = true;
            latest = "";
            windowHandler.removeCallbacks(deliver);
            return received;
        }

        private void showLatest() {
            String text;
            synchronized (this) {
                scheduled = false;
                if (stopped) return;
                text = latest;
            }
            if (analysisStream != this || analysisRequest != request || !analysisPending
                    || text.equals(visible) || isFinishing() || isDestroyed()) return;
            visible = text;
            if (!retry.textQuestion) {
                analysisResult = text;
                redrawOverlay();
            }
            if (retry.webVisible) publishAnalysisStatus(false, text, retry.textQuestion, true);
        }
    }

    private enum SettingsPage { HOME, PRIVACY, ANALYSIS, APPEARANCE }

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        preferences = getSharedPreferences("appearance", MODE_PRIVATE);
        privacySessions = new PrivacySessionManager(this, preferences, this::pushState);
        wirelessPairing = new WirelessPairingUi(this, privacySessions);
        screenRootAccess = new ScreenRootAccess(this, this::pushState);
        refreshScreenRootOnResume = state != null && state.getBoolean("refreshScreenRootOnResume");
        try {
            android.content.pm.PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            versionName = info.versionName;
            versionCode = info.getLongVersionCode();
        } catch (PackageManager.NameNotFoundException ignored) {
            // Leave the app version unavailable if Android cannot resolve its package.
        }
        signingFingerprint = ReleaseIdentity.fingerprints(this);
        appUpdates = new AppUpdates(this, this::pushState, versionName, versionCode, signingFingerprint, state);
        CrashReports.importLegacy(this);
        lastCrash = CrashReports.latest(this);
        diagnosticExportPending = state != null && state.getBoolean("diagnosticExportPending");
        diagnosticExportBundle = state != null && state.getBoolean("diagnosticExportBundle");
        if (diagnosticExportPending) diagnosticExportStatus = "choosing";
        workspace = new WorkspaceAccess(this);
        history = AnalysisHistory.get(this);
        shareTargetChanges = AnalysisShare.watchDshGo(this, this::pushState);
        note = preferences.getString("note", "");
        opacityPercent = clamp(preferences.getInt("opacity", 100), MIN_OPACITY, 100);
        paletteIndex = clamp(preferences.getInt("color", 0), 0, PALETTES.length - 1);
        projectionConsentPending = state != null && state.getBoolean("projectionConsentPending");
        projectionConsentMode = state == null ? null : state.getString("projectionConsentMode");
        projectionStatus = state == null ? "" : state.getString("projectionStatus", "");
        projectionError = state == null ? "" : state.getString("projectionError", "");
        workspaceWriteRequested = state != null && state.getBoolean("workspaceWriteRequested");
        roundCorners = webStyleSetting("roundCorners");
        edgeHighlight = webStyleSetting("edgeHighlight");
        try {
            AnalysisProvider.Profile saved = AnalysisProvider.load(this);
            modelImage = saved.imageInput;
            modelAudio = saved.audioInput;
        } catch (IOException ignored) {
            // 配置读不出来时按默认能力渲染，用户重填一次即可。
        }
        boolean night = preferences.getInt("theme", 1) == 1;
        boolean showLaunchMark = state == null && getIntent().getBooleanExtra(SplashActivity.EXTRA_SHOW_LAUNCH_MARK, false);
        applyShellTheme(night || showLaunchMark);
        subtitleShown = OverlayService.captionSelection(ScreenCaptureService.CAPTIONS.snapshot().active);
        ScreenCaptureService.CAPTIONS.addListener(captionListener);
        OverlayService.connect(floatingCardListener);
        getSystemService(AppOpsManager.class).startWatchingMode(
                AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, getPackageName(), overlayPermissionListener);
        buildControls(night, showLaunchMark);
        appUpdates.restore();
        updateStatus(null);
        ScreenCaptureService.addStateListener(projectionListener);
        updateProjectionStatus();
        if (state != null && PrivacyWindowShortcutActivity.ACTION.equals(getIntent().getAction())) {
            privacyEntryPending = state.getBoolean("privacyEntryPending");
        } else {
            applyIntent(getIntent());
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        applyIntent(intent);
        if (activityResumed) OverlayService.resumeAction(floatingCardListener);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) showPendingUiTreeDemo();
    }

    private void showPendingUiTreeDemo() {
        if (!uiTreeDemoPending || !hasWindowFocus()) return;
        uiTreeDemoPending = false;
        UiTreeWindow.show(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        activityResumed = true;
        appUpdates.resumed();
        OverlayService.suspendEntrance(true);
        PackageManager packages = getPackageManager();
        rootManagerAvailable = packages.getLaunchIntentForPackage(MAGISK_PACKAGE) != null;
        kernelSuNextAvailable = packages.getLaunchIntentForPackage(KERNEL_SU_NEXT_PACKAGE) != null;
        if (refreshScreenRootOnResume) {
            refreshScreenRootOnResume = false;
            if (SCREEN_ROOT.equals(screenCaptureBackend())) screenRootAccess.refresh();
        }
        privacySessions.refresh();
        refreshOverlayPermission();
        switch (RootPrivacyInstrumentation.takePendingOpen(this)) {
            case READY:
                privacySessions.confirmSession();
                boolean restoreCard = preferences.contains(FollowUpActivity.RETURN_CARD);
                preferences.edit().remove(FollowUpActivity.RETURN_CARD).apply();
                showOverlay(restoreCard, null);
                break;
            case UNSUPPORTED:
                preferences.edit().remove(FollowUpActivity.RETURN_CARD).apply();
                hiddenApiStatus = "blocked";
                overlayFailure = "hidden_api_blocked";
                privacySessions.unsupportedSession();
                updateStatus(getString(R.string.privacy_strict_unavailable));
                break;
            case NONE:
                restoreInterruptedFollowUp();
                break;
        }
        openPrivacyEntryIfResumed();
        OverlayService.resumeAction(floatingCardListener);
        pushState();
    }

    @Override
    protected void onPause() {
        activityResumed = false;
        dismissMicrophoneOffer();
        if (microphoneCapture != null) cancelMediaWork(false);
        super.onPause();
    }

    @Override
    protected void onStop() {
        super.onStop();
        OverlayService.suspendEntrance(false);
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        appUpdates.save(state);
        state.putBoolean("projectionConsentPending", projectionConsentPending);
        state.putString("projectionConsentMode", projectionConsentMode);
        state.putString("projectionStatus", projectionStatus);
        state.putString("projectionError", projectionError);
        state.putBoolean("workspaceWriteRequested", workspaceWriteRequested);
        state.putBoolean("diagnosticExportPending", diagnosticExportPending);
        state.putBoolean("diagnosticExportBundle", diagnosticExportBundle);
        state.putBoolean("privacyEntryPending", privacyEntryPending);
        state.putBoolean("refreshScreenRootOnResume", refreshScreenRootOnResume);
        super.onSaveInstanceState(state);
    }

    @Override
    public void onBackPressed() {
        if (UiTreeWindow.hide()) return;
        if (webView != null) {
            webView.evaluateJavascript(
                    "window.__seransGoBack ? window.__seransGoBack() : false", handled -> {
                        if ("false".equals(handled) && !isFinishing()) {
                            if (OverlayService.view() == null && OverlayEntrance.read(preferences) == OverlayEntrance.Mode.OFF) {
                                super.onBackPressed();
                            } else {
                                moveTaskToBack(true);
                            }
                        }
                    });
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        UiTreeWindow.hidePanel(this);
        unregisterReceiver(shareTargetChanges);
        appUpdates.close();
        screenRootAccess.close();
        getSystemService(AppOpsManager.class).stopWatchingMode(overlayPermissionListener);
        if (compatibilityConfirmation != null) {
            compatibilityConfirmation.dismiss();
        }
        wirelessPairing.cancel();
        privacySessions.close();
        ScreenCaptureService.removeStateListener(projectionListener);
        ScreenCaptureService.CAPTIONS.removeListener(captionListener);
        WebView view = webView;
        webView = null;
        if (view != null) {
            view.removeJavascriptInterface("SeransBridge");
            if (view.getParent() instanceof ViewGroup) {
                ((ViewGroup) view.getParent()).removeView(view);
            }
            view.destroy();
        }
        dismissFollowUp();
        cancelAccessReview();
        cancelMediaWork(true);
        OverlayService.disconnect(floatingCardListener);
        analysisWorker.shutdownNow();
        localDataWorker.shutdown();
        accountWorker.shutdownNow();
        clearCatalog();
        catalogWorker.shutdownNow();
        cancelSearch();
        searchWorker.shutdownNow();
        super.onDestroy();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (appUpdates.onResult(requestCode, resultCode, data)) return;
        if (requestCode == DIAGNOSTIC_EXPORT) {
            completeDiagnosticExport(resultCode, data);
            return;
        }
        if (requestCode == WORKSPACE_CONSENT) {
            if (resultCode == RESULT_OK && data != null) {
                boolean writable = workspaceWriteRequested && "full".equals(accessMode());
                localDataWorker.execute(() -> {
                    try {
                        workspace.acceptDirectory(data, writable);
                        addDiagnostic(DiagnosticEvent.WORKSPACE_GRANTED);
                        runOnUiThread(() -> {
                            attachedDocument = null;
                            openWorkspace();
                        });
                    } catch (IOException | JSONException error) {
                        runOnUiThread(() -> updateStatus(error.getMessage()));
                    }
                });
            }
            workspaceWriteRequested = false;
            return;
        }
        if (requestCode != SCREEN_CONSENT) {
            return;
        }
        if (!projectionConsentPending) return;
        String requestedMode = projectionConsentMode;
        projectionConsentPending = false;
        projectionConsentMode = null;
        if ("web".equals(accessMode()) || !accessMode().equals(requestedMode)) {
            pushState();
            return;
        }
        if (resultCode != RESULT_OK || data == null) {
            setProjectionStatus("cancelled", "");
            return;
        }
        try {
            ScreenCaptureService.start(this, resultCode, data);
            setProjectionStatus("", "");
        } catch (RuntimeException error) {
            setProjectionStatus("failed", "");
        }
    }

    private void buildControls(boolean night, boolean showLaunchMark) {
        int textZoom = clamp(preferences.getInt("webTextZoom", 100), 80, 200);
        boolean motion = !preferences.getBoolean("web_reduceMotion", false) && ValueAnimator.areAnimatorsEnabled();
        StartupMark mark = showLaunchMark ? new StartupMark(this, motion, () -> applyShellTheme(night)) : null;
        webView = WebShell.create(this, new ShellBridge(), night, textZoom, mark == null ? null : mark::onContentReady);
        final android.view.GestureDetector treeGesture =
                new android.view.GestureDetector(this,
                        new android.view.GestureDetector.SimpleOnGestureListener() {
                            @Override
                            public void onLongPress(android.view.MotionEvent event) {
                                UiTreeWindow.show(ProbeActivity.this);
                            }
                        });
        webView.setOnTouchListener((view, event) -> {
            treeGesture.onTouchEvent(event);
            return false;
        });
        setContentView(webView);
        if (mark != null) {
            addContentView(mark, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        }
        currentPage = SettingsPage.HOME;
    }

    private void applyShellTheme(boolean night) {
        int color = night ? 0xff221c17 : 0xffeee8df;
        getWindow().setStatusBarColor(color);
        getWindow().setNavigationBarColor(color);
        getWindow().getDecorView().setSystemUiVisibility(night ? 0 :
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
    }

    private void updateProjectionStatus() {
        ProjectionRequestGate.Phase phase = ScreenCaptureService.phase();
        if (ScreenCaptureService.isActive()) {
            projectionStatus = "";
            projectionError = "";
        } else if (phase != ProjectionRequestGate.Phase.STARTING) {
            playbackObservation = AudioCapability.Observation.UNCHECKED;
            String error = ScreenCaptureService.getLastError();
            if (phase == ProjectionRequestGate.Phase.STOPPING) {
                cancelMediaWork(false, true);
                if (error == null) {
                    projectionStatus = "stopped";
                    projectionError = "";
                }
            }
            if ("preempted".equals(error)) {
                projectionStatus = "preempted";
                projectionError = "";
            } else if (error != null) {
                projectionStatus = "failed";
                projectionError = error;
            }
        }
        redrawOverlay();
        pushState();
    }

    private void toggleProjection() {
        if (projectionConsentPending || ScreenCaptureService.isTransitioning()) {
            return;
        }
        if (ScreenCaptureService.isActive()) {
            ScreenCaptureService.CAPTIONS.stop();
            cancelMediaWork(false, true);
            ScreenCaptureService.stop(this);
            setProjectionStatus("stopped", "");
            return;
        }
        String mode = accessMode();
        if ("web".equals(mode)) {
            setProjectionStatus("failed", getString(R.string.access_search_only));
            return;
        }
        try {
            MediaProjectionManager manager = getSystemService(MediaProjectionManager.class);
            Intent consent = Build.VERSION.SDK_INT >= 34 && "full".equals(mode)
                    ? manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                    : manager.createScreenCaptureIntent();
            projectionConsentMode = mode;
            projectionConsentPending = true;
            setProjectionStatus("", "");
            startActivityForResult(consent, SCREEN_CONSENT);
        } catch (RuntimeException error) {
            projectionConsentPending = false;
            projectionConsentMode = null;
            setProjectionStatus("failed", "");
        }
    }

    private void setProjectionStatus(String status, String error) {
        projectionStatus = status;
        projectionError = error;
        pushState();
    }

    private String reportedProjectionStatus() {
        if (projectionConsentPending) return "pending";
        switch (ScreenCaptureService.phase()) {
            case STARTING: return "starting";
            case STOPPING: return "stopping";
            default: return projectionStatus;
        }
    }

    private boolean screenCaptureBackendBusy() {
        return analysisBusy() || reviewingAccess || projectionConsentPending
                || ScreenCaptureService.isTransitioning();
    }

    private String screenCaptureBackend() {
        return SCREEN_ROOT.equals(preferences.getString(SCREEN_CAPTURE_BACKEND, SCREEN_PROJECTION))
                ? SCREEN_ROOT : SCREEN_PROJECTION;
    }

    private boolean structureRequested() {
        return preferences.getBoolean(IMAGE_STRUCTURE, true);
    }

    private void changeScreenCaptureBackend(String backend) {
        if (backend.equals(screenCaptureBackend())) return;
        if (screenCaptureBackendBusy()) {
            updateStatus(getString(R.string.screen_backend_busy));
            return;
        }
        if (SCREEN_ROOT.equals(backend)) {
            if (RootPrivacySession.findSu() == null) {
                updateStatus(getString(R.string.screen_backend_root_missing));
                return;
            }
            new AlertDialog.Builder(this)
                    .setTitle(R.string.screen_backend_root_title)
                    .setMessage(R.string.screen_backend_root_consent)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.screen_backend_root_use, (dialog, which) -> {
                        if (screenCaptureBackendBusy()) {
                            updateStatus(getString(R.string.screen_backend_busy));
                        } else {
                            saveScreenCaptureBackend(SCREEN_ROOT);
                        }
                    }).show();
            return;
        }
        saveScreenCaptureBackend(SCREEN_PROJECTION);
    }

    private void saveScreenCaptureBackend(String backend) {
        preferences.edit().putString(SCREEN_CAPTURE_BACKEND, backend).apply();
        clearAnalysisRetry(false);
        updateStatus(getString(SCREEN_ROOT.equals(backend)
                ? R.string.screen_backend_root_selected : R.string.screen_backend_projection_selected));
        if (SCREEN_ROOT.equals(backend)) screenRootAccess.refresh();
    }

    void analyzeScreen() {
        analyzeScreen(null, AnalysisHistory.Source.SCREEN);
    }

    private void analyzeScreen(String question, AnalysisHistory.Source source) {
        if (OverlayService.protection() == CAPTURE_SECURE) {
            updateStatus(getString(R.string.analysis_close_compat));
            return;
        }
        int action = structureRequested() ? R.string.analysis_access_screen_structure : R.string.analysis_access_screen;
        authorizeMedia(getString(action), () -> analyzeAuthorizedScreen(question, source));
    }

    private void analyzeAuthorizedScreen(String question, AnalysisHistory.Source source) {
        if (OverlayService.protection() == CAPTURE_SECURE) {
            updateStatus(getString(R.string.analysis_close_compat));
            return;
        }
        if (!canStartAnalysis()) {
            return;
        }
        clearAnalysisRetry(true);
        boolean useRoot = SCREEN_ROOT.equals(screenCaptureBackend());
        boolean useProjection = !useRoot && ScreenCaptureService.isActive();
        boolean includeStructure = structureRequested();
        Log.i(TAG, "Screen analysis requested, backend=" + screenCaptureBackend());
        preferences.edit()
                .putInt("stat_scanCount", preferences.getInt("stat_scanCount", 0) + 1)
                .putLong("stat_lastScan", System.currentTimeMillis())
                .apply();
        if (!modelImage) {
            finishAnalysis(getString(R.string.analysis_image_input_disabled), true);
            return;
        }
        if (!useRoot && !useProjection && !includeStructure) {
            finishAnalysis(getString(R.string.analysis_share_required), true);
            return;
        }
        KeyguardManager keyguard = getSystemService(KeyguardManager.class);
        if (!useProjection && keyguard.isKeyguardLocked()) {
            finishAnalysis(getString(R.string.screen_backend_unlock), true);
            return;
        }
        AnalysisProvider.Profile profile = profileForCapture();
        if (profile == null) {
            return;
        }
        AnalysisProvider.RequestScope request = new AnalysisProvider.RequestScope();
        if (activityResumed) request.setHistoryPage(getComponentName());
        analysisRequest = request;
        analysisSource = source;
        analysisWithoutProjection = !useProjection;
        if (useProjection) mediaProjectionHold = ScreenCaptureService.holdForAnalysis();
        analysisPending = true;
        analysisFailed = false;
        audioSource = false;
        startAnalysisStream(request, false, source != AnalysisHistory.Source.WINDOW_IMAGE,
                () -> analyzeScreen(question, source));
        showAnalysisText(getString(R.string.analysis_screen_pending));
        if (!useProjection) {
            collectScreenInputs(keyguard, useRoot, includeStructure, request, profile, source, question);
            return;
        }
        if (request.historyPage() == null && screenRootAccess.isAuthorized()) {
            Context application = getApplicationContext();
            analysisWorker.execute(() -> {
                if (request.isCancelled()) return;
                request.setHistoryPage(UiTreeReader.focusedActivity(application));
                runOnUiThread(() -> captureProjectedScreen(includeStructure, request, profile, source, question));
            });
        } else {
            captureProjectedScreen(includeStructure, request, profile, source, question);
        }
    }

    private void captureProjectedScreen(boolean includeStructure, AnalysisProvider.RequestScope request,
            AnalysisProvider.Profile profile, AnalysisHistory.Source source, String question) {
        if (analysisRequest != request || isFinishing() || isDestroyed()) return;
        Context application = getApplicationContext();
        ScreenCaptureService.capture(this, new ScreenCaptureService.CaptureCallback() {
            @Override
            public void onCaptured(byte[] jpeg) {
                Log.i(TAG, "Captured " + (jpeg == null ? -1 : jpeg.length) + " bytes");
                if (analysisRequest != request || !ScreenCaptureService.isActive()) {
                    return;
                }
                submitAnalysis(request, profile, source, () -> {
                    ImageStructureContext structure = ImageStructureContext.read(application, includeStructure, request);
                    if (request.historyPage() == null) request.setHistoryPage(structure.page);
                    return AnalysisProvider.analyzeResult(profile, jpeg, request, question, structure);
                });
            }

            @Override
            public void onError(String message) {
                Log.w(TAG, "Capture failed: " + message);
                failScreenFrame(request, message);
            }
        });
    }

    private void collectScreenInputs(KeyguardManager keyguard, boolean useRoot, boolean includeStructure,
            AnalysisProvider.RequestScope request, AnalysisProvider.Profile profile, AnalysisHistory.Source source,
            String question) {
        Context application = getApplicationContext();
        analysisWorker.execute(() -> {
            try {
                if (keyguard.isKeyguardLocked()) throw new LocalizedFailure(R.string.screen_backend_unlock);
                RootScreenCapture.Frame frame = null;
                Reason imageFailure = Reason.CAPTURE_FAILED;
                if (useRoot) {
                    if (request.historyPage() == null) request.setHistoryPage(UiTreeReader.focusedActivity(application));
                    try {
                        frame = RootScreenCapture.capture(application, request);
                    } catch (RootScreenCapture.Rejected blocked) {
                        imageFailure = Reason.BLOCKED;
                    } catch (IOException failed) {
                        request.check();
                    }
                }
                ImageStructureContext structure = ImageStructureContext.read(application, includeStructure, request);
                request.check();
                ScreenAnalysisDecision input = ScreenAnalysisDecision.choose(frame != null, structure.available(),
                        includeStructure, frame != null && frame.nearBlack, imageFailure, structure.fallback);
                if (structure.page != null && (request.historyPage() == null
                        || input.source == ScreenAnalysisDecision.Source.STRUCTURE_ONLY)) {
                    request.setHistoryPage(structure.page);
                }
                byte[] jpeg = input.imageReason == Reason.NONE ? frame.jpeg : null;
                runOnUiThread(() -> {
                    if (analysisRequest != request || isFinishing() || isDestroyed()) return;
                    if (keyguard.isKeyguardLocked()) {
                        failAnalysis(request, getString(R.string.screen_backend_unlock));
                        return;
                    }
                    if (input.imageReason == Reason.BLOCKED) addDiagnostic(DiagnosticEvent.CAPTURE_OBSCURED);
                    if (input.source == null) {
                        request.setScreenInput(input);
                        Log.i("SeransVision", "unavailable image=" + input.imageStatus() + " reason=" + input.reason().key()
                                + " structureReason=" + input.structureReason.key());
                        failAnalysis(request, getString(R.string.analysis_inputs_unavailable,
                                screenInputReason(getResources(), input)));
                        return;
                    }
                    String notice = input.source == ScreenAnalysisDecision.Source.STRUCTURE_ONLY
                            ? getString(R.string.analysis_structure_only_prompt, getString(input.imageReason.label)) : "";
                    submitAnalysis(request, profile, source,
                            () -> AnalysisProvider.analyzeResult(profile, jpeg, request, question, structure, input, notice));
                });
            } catch (IOException error) {
                runOnUiThread(() -> failAnalysis(request, LocalizedFailure.message(application, error)));
            }
        });
    }

    private void failScreenFrame(AnalysisProvider.RequestScope request, String message) {
        if (ScreenCaptureService.OBSCURED_FRAME.equals(message)) {
            addDiagnostic(DiagnosticEvent.CAPTURE_OBSCURED);
            message = getString(R.string.capture_obscured);
        }
        failAnalysis(request, message);
    }

    private void transcribeScreen() {
        authorizeMedia(getString(R.string.analysis_access_audio), this::transcribeAuthorizedScreen);
    }

    private void transcribeAuthorizedScreen() {
        transcribeAuthorizedScreen(ScreenCaptureService.AudioSource.PLAYBACK);
    }

    private void transcribeAuthorizedScreen(ScreenCaptureService.AudioSource source) {
        boolean microphone = source == ScreenCaptureService.AudioSource.MICROPHONE;
        if (!canStartAnalysis() || (microphone && !canOfferMicrophone())) {
            return;
        }
        clearAnalysisRetry(true);
        Log.i(TAG, "Audio requested, projection=" + ScreenCaptureService.isActive());
        if (!modelAudio) {
            finishAnalysis(getString(R.string.analysis_audio_input_disabled), true);
            return;
        }
        if (!ScreenCaptureService.isActive()) {
            finishAnalysis(getString(R.string.analysis_projection_required), true);
            return;
        }
        if (!recordAudioGranted()) {
            if (microphone) {
                finishAnalysis(getString(R.string.analysis_audio_permission), true);
                return;
            }
            pendingAudioAfterPermission = true;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, AUDIO_PERMISSION_REQUEST);
            return;
        }
        AnalysisProvider.Profile profile = profileForCapture();
        if (profile == null) {
            return;
        }
        AnalysisProvider.RequestScope request = new AnalysisProvider.RequestScope();
        if (activityResumed) request.setHistoryPage(getComponentName());
        analysisRequest = request;
        analysisSource = AnalysisHistory.Source.WINDOW_AUDIO;
        mediaProjectionHold = ScreenCaptureService.holdForAnalysis();
        analysisPending = true;
        analysisFailed = false;
        audioSource = true;
        if (microphone) microphoneCapture = request;
        else playbackChecking = true;
        showAnalysisText(getString(microphone ? R.string.audio_microphone_pending : R.string.analysis_audio_pending));
        ScreenCaptureService.captureAudio(this, AUDIO_SECONDS, source,
                () -> analysisRequest == request && (!microphone || microphoneCaptureAllowed(request)),
                new ScreenCaptureService.AudioCallback() {
            @Override
            public void onCaptured(byte[] wav) {
                if (analysisRequest != request) return;
                if (!ScreenCaptureService.isActive() || (microphone && !microphoneCaptureAllowed(request))) {
                    microphoneCapture = null;
                    playbackChecking = false;
                    failAnalysis(request, getString(R.string.analysis_cancelled));
                    return;
                }
                if (microphone) {
                    microphoneCapture = null;
                } else {
                    playbackChecking = false;
                    playbackObservation = AudioCapability.Observation.SIGNAL;
                }
                showAnalysisText(getString(R.string.analysis_audio_recognizing));
                submitAnalysis(request, profile, AnalysisHistory.Source.WINDOW_AUDIO,
                        () -> AnalysisProvider.transcribeSearchResult(profile, wav, request));
            }

            @Override
            public void onError(ScreenCaptureService.AudioFailure failure, String message) {
                if (analysisRequest != request) return;
                Log.w(TAG, "Audio capture failed: " + failure);
                if (microphone) {
                    microphoneCapture = null;
                    failAnalysis(request, message);
                    return;
                }
                playbackChecking = false;
                AudioCapability.Observation observation;
                switch (failure) {
                    case NO_SIGNAL: observation = AudioCapability.Observation.NO_SIGNAL; break;
                    case RECORDER: observation = AudioCapability.Observation.RECORDER_ERROR; break;
                    default: observation = null;
                }
                if (observation != null) playbackObservation = observation;
                boolean suggest = observation != null && preferences.getBoolean(MICROPHONE_FALLBACK, false);
                failAnalysis(request, suggest && !activityResumed
                        ? getString(R.string.audio_microphone_foreground) : message);
                if (suggest && canOfferMicrophone()) confirmMicrophoneFallback();
            }
        });
    }

    private boolean recordAudioGranted() {
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean foregroundForMicrophone() {
        return activityResumed && !getSystemService(KeyguardManager.class).isKeyguardLocked();
    }

    private boolean canOfferMicrophone() {
        return AudioCapability.canOfferMicrophone(preferences.getBoolean(MICROPHONE_FALLBACK, false),
                foregroundForMicrophone(), !isFinishing() && !isDestroyed() && modelAudio && recordAudioGranted()
                        && ScreenCaptureService.isActive() && !reviewingAccess && !"web".equals(accessMode())
                        && canStartAnalysis(), playbackObservation);
    }

    private boolean microphoneCaptureAllowed(AnalysisProvider.RequestScope request) {
        return microphoneCapture == request && foregroundForMicrophone()
                && preferences.getBoolean(MICROPHONE_FALLBACK, false);
    }

    private void confirmMicrophoneFallback() {
        if (microphoneOffer != null) return;
        AlertDialog offer = new AlertDialog.Builder(this)
                .setTitle(R.string.audio_microphone_title)
                .setMessage(getString(R.string.audio_microphone_message, AUDIO_SECONDS))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.audio_microphone_allow_once, (dialog, which) -> {
                    if (microphoneOffer == dialog) transcribeAuthorizedScreen(ScreenCaptureService.AudioSource.MICROPHONE);
                })
                .create();
        offer.setOnDismissListener(dialog -> {
            if (microphoneOffer == dialog) microphoneOffer = null;
        });
        microphoneOffer = offer;
        offer.show();
    }

    private void dismissMicrophoneOffer() {
        AlertDialog offer = microphoneOffer;
        microphoneOffer = null;
        if (offer != null) offer.dismiss();
    }

    private JSONObject audioCapabilitySnapshot() throws JSONException {
        boolean microphoneEnabled = preferences.getBoolean(MICROPHONE_FALLBACK, false);
        AudioCapability.Status capability = AudioCapability.evaluate(!"web".equals(accessMode()), modelAudio,
                ScreenCaptureService.isActive(), recordAudioGranted(), playbackChecking, microphoneEnabled,
                playbackObservation);
        return new JSONObject().put("status", capability.state).put("reason", capability.reason)
                .put("microphoneFallback", microphoneEnabled).put("microphoneRecording", microphoneCapture != null);
    }

    private void askTextQuestion(String question, String context) {
        askTextQuestion(question, context, false);
    }

    private void askTextQuestion(String question, String context, boolean showInWindow) {
        if (!canStartAnalysis()) {
            return;
        }
        clearAnalysisRetry(true);
        if (question.isEmpty()) {
            finishAnalysis(getString(R.string.analysis_question_required), true, !showInWindow);
            return;
        }
        AnalysisProvider.Profile profile = profileForCapture(!showInWindow);
        if (profile == null) {
            return;
        }
        AnalysisProvider.RequestScope request = new AnalysisProvider.RequestScope();
        request.setHistoryPage(showInWindow ? new ComponentName(this, FollowUpActivity.class) : getComponentName());
        analysisRequest = request;
        analysisSource = AnalysisHistory.Source.QUESTION;
        analysisPending = true;
        analysisFailed = false;
        startAnalysisStream(request, !showInWindow, !showInWindow,
                () -> askTextQuestion(question, context, showInWindow));
        if (showInWindow) {
            overlayQuestionRequest = request;
            audioSource = false;
            showAnalysisText(getString(R.string.analysis_answer_pending));
        } else {
            publishAnalysisStatus(false, getString(R.string.analysis_answer_pending), true);
        }
        submitAnalysis(request, profile, analysisSource,
                () -> AnalysisProvider.askTextResult(profile, question, context, request));
    }

    private AnalysisProvider.Profile profileForCapture() {
        return profileForCapture(false);
    }

    private AnalysisProvider.Profile profileForCapture(boolean textQuestion) {
        try {
            AnalysisProvider.Profile profile = AnalysisProvider.load(this);
            if (profile.endpoint.isEmpty() || profile.model.isEmpty()) {
                throw new IOException(getString(R.string.analysis_model_required));
            }
            return profile;
        } catch (IOException error) {
            finishAnalysis(LocalizedFailure.message(this, error), true, textQuestion);
            return null;
        }
    }

    private void startAnalysisStream(AnalysisProvider.RequestScope request, boolean textQuestion,
            boolean webVisible, Runnable retry) {
        AnalysisStream stream = new AnalysisStream(request, new AnalysisRetry(retry, textQuestion, webVisible));
        analysisStream = stream;
        request.setProgress(stream::receive);
    }

    private AnalysisRetry stopAnalysisStream() {
        AnalysisStream stream = analysisStream;
        analysisStream = null;
        return stream != null && stream.stop() ? stream.retry : null;
    }

    private void clearAnalysisRetry(boolean includeTextQuestion) {
        AnalysisRetry previousRetry = analysisRetry;
        if (previousRetry == null || (!includeTextQuestion && previousRetry.textQuestion)) return;
        analysisRetry = null;
        AnalysisStatus previous = webAnalysisStatus;
        if (previous.retryable) publishAnalysisStatus(false, previous.result, previous.textQuestion);
        if (!previousRetry.textQuestion) redrawOverlay();
    }

    private void retryAnalysis(boolean fromOverlay) {
        AnalysisRetry retry = analysisRetry;
        if (retry == null || !canStartAnalysis() || "web".equals(accessMode())
                || (fromOverlay ? retry.textQuestion : !retry.webVisible)) return;
        clearAnalysisRetry(true);
        retry.action.run();
    }

    private void submitAnalysis(AnalysisProvider.RequestScope request, AnalysisProvider.Profile profile,
            AnalysisHistory.Source source, AnalysisJob.Work work) {
        if (analysisRequest != request || isFinishing() || isDestroyed()) return;
        AnalysisJob job = new AnalysisJob(this, request, source, profile);
        boolean fromWindow = source == AnalysisHistory.Source.WINDOW_IMAGE || source == AnalysisHistory.Source.WINDOW_AUDIO
                || source == AnalysisHistory.Source.QUESTION && overlayQuestionRequest == request;
        if (fromWindow && OverlayService.protection() == CAPTURE_SKIPPED) {
            boolean usesProjection = source == AnalysisHistory.Source.WINDOW_AUDIO
                    || source == AnalysisHistory.Source.WINDOW_IMAGE && !analysisWithoutProjection;
            if (!OverlayService.submitAnalysis(job, work, mediaProjectionHold, usesProjection,
                    floatingCardListener.readState())) {
                failAnalysis(request, getString(R.string.analysis_job_unavailable));
                return;
            }
            AnalysisStream stream = analysisStream;
            windowRetry = stream == null ? null : stream.retry;
            stopAnalysisStream();
            analysisRequest = null;
            analysisSource = null;
            overlayQuestionRequest = null;
            mediaProjectionHold = null;
            analysisWithoutProjection = false;
            analysisPending = false;
            pushState();
            return;
        }
        analysisJob = job;
        job.start(work, new AnalysisJob.Owner() {
            @Override public boolean completed(AnalysisJob finished, AnalysisProvider.AnalysisResult result) {
                return completeAnalysis(finished, source, result);
            }

            @Override public void failed(AnalysisJob finished, String message) {
                if (analysisJob == finished) failAnalysis(finished.request, message);
            }
        });
    }

    private void failAnalysis(AnalysisProvider.RequestScope request, String message) {
        if (analysisRequest == request) {
            boolean textQuestion = analysisSource == AnalysisHistory.Source.QUESTION && overlayQuestionRequest != request;
            analysisRetry = stopAnalysisStream();
            analysisJob = null;
            overlayQuestionRequest = null;
            analysisRequest = null;
            analysisSource = null;
            analysisWithoutProjection = false;
            releaseMediaProjectionHold();
            finishAnalysis(message, true, textQuestion, request.screenInput());
        }
    }

    private boolean completeAnalysis(AnalysisJob job, AnalysisHistory.Source source,
            AnalysisProvider.AnalysisResult result) {
        if (analysisJob != job || analysisRequest != job.request || isDestroyed()) return false;
        stopAnalysisStream();
        analysisJob = null;
        analysisRequest = null;
        analysisSource = null;
        analysisWithoutProjection = false;
        releaseMediaProjectionHold();
        boolean textQuestion = source == AnalysisHistory.Source.QUESTION && overlayQuestionRequest != job.request;
        overlayQuestionRequest = null;
        boolean empty = result.answer == null || result.answer.trim().isEmpty();
        AnalysisShare.Result shareResult = empty || textQuestion ? null : new AnalysisShare.Result(job, result);
        finishAnalysis(result.answer, empty, textQuestion, job.request.screenInput(), shareResult);
        return !empty;
    }

    private void cancelMediaWork() {
        cancelMediaWork(false);
    }

    private void releaseMediaProjectionHold() {
        if (mediaProjectionHold == null) return;
        mediaProjectionHold.close();
        mediaProjectionHold = null;
    }

    private void cancelMediaWork(boolean includeTextQuestion) {
        cancelMediaWork(includeTextQuestion, false);
    }

    private void cancelMediaWork(boolean includeTextQuestion, boolean projectionOnly) {
        pendingAudioAfterPermission = false;
        pendingSubtitlesAfterPermission = false;
        if (projectionOnly && analysisWithoutProjection) return;
        dismissMicrophoneOffer();
        playbackChecking = false;
        microphoneCapture = null;
        clearAnalysisRetry(includeTextQuestion);
        boolean textQuestion = analysisSource == AnalysisHistory.Source.QUESTION && overlayQuestionRequest == null;
        if (analysisRequest != null && (includeTextQuestion || !textQuestion)) {
            if (analysisJob == null) analysisRequest.cancel();
            else analysisJob.cancel();
            analysisJob = null;
            stopAnalysisStream();
            overlayQuestionRequest = null;
            analysisRequest = null;
            analysisSource = null;
            analysisWithoutProjection = false;
            releaseMediaProjectionHold();
            analysisPending = false;
            analysisFailed = true;
            if (!textQuestion) {
                ScreenCaptureService.cancelPendingCapture();
                analysisShown = false;
                analysisResult = "";
                overlayShareResult = null;
            }
            publishAnalysisStatus(true, getString(R.string.analysis_cancelled), textQuestion);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode != AUDIO_PERMISSION_REQUEST) {
            return;
        }
        boolean granted = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
        if (pendingSubtitlesAfterPermission) {
            pendingSubtitlesAfterPermission = false;
            if (granted) {
                startAuthorizedSubtitles();
            } else {
                updateStatus(getString(R.string.captions_audio_permission));
            }
            return;
        }
        if (!pendingAudioAfterPermission) {
            return;
        }
        pendingAudioAfterPermission = false;
        if (granted) {
            transcribeAuthorizedScreen();
        } else {
            finishAnalysis(getString(R.string.analysis_audio_permission), true);
        }
    }

    private void finishAnalysis(String text, boolean failed) {
        finishAnalysis(text, failed, false);
    }

    private void finishAnalysis(String text, boolean failed, boolean textQuestion) {
        finishAnalysis(text, failed, textQuestion, null);
    }

    private void finishAnalysis(String text, boolean failed, boolean textQuestion, ScreenAnalysisDecision screenInput) {
        finishAnalysis(text, failed, textQuestion, screenInput, null);
    }

    private void finishAnalysis(String text, boolean failed, boolean textQuestion, ScreenAnalysisDecision screenInput,
            AnalysisShare.Result shareResult) {
        analysisPending = false;
        analysisFailed = failed;
        if (isDestroyed()) {
            return;
        }
        String message = displayAnalysisText(text);
        if (message.isEmpty()) {
            message = getString(R.string.analysis_empty_reply);
            analysisFailed = true;
        }
        Log.i(TAG, "Analysis finished failed=" + analysisFailed + " chars=" + message.length());
        if (textQuestion) {
            publishAnalysisStatus(true, message, true);
        } else {
            showAnalysisText(message, screenInput, analysisFailed ? null : shareResult);
        }
    }

    static String displayAnalysisText(String text) {
        String message = text == null ? "" : text.trim();
        return message.length() > ANALYSIS_MAX_CHARS
                ? TextBoundaries.prefix(message, ANALYSIS_MAX_CHARS) + "…" : message;
    }

    private void showAnalysisText(String text) {
        showAnalysisText(text, null, null);
    }

    private void showAnalysisText(String text, ScreenAnalysisDecision screenInput, AnalysisShare.Result shareResult) {
        analysisResult = text;
        overlayScreenInput = screenInput;
        overlayShareResult = shareResult;
        overlayAnalysisFailed = analysisFailed;
        subtitleShown = false;
        analysisShown = true;
        resetOverlayScroll();
        publishAnalysisStatus(!analysisPending, text, false, false, screenInput, shareResult);
    }

    private void publishAnalysisStatus(boolean finished, String result) {
        publishAnalysisStatus(finished, result, false);
    }

    private void publishAnalysisStatus(boolean finished, String result, boolean textQuestion) {
        publishAnalysisStatus(finished, result, textQuestion, false);
    }

    private void publishAnalysisStatus(boolean finished, String result, boolean textQuestion, boolean partial) {
        publishAnalysisStatus(finished, result, textQuestion, partial, null, null);
    }

    private void publishAnalysisStatus(boolean finished, String result, boolean textQuestion, boolean partial,
            ScreenAnalysisDecision screenInput, AnalysisShare.Result shareResult) {
        long revision = webAnalysisStatus.revision + (finished ? 1 : 0);
        boolean retryable = finished && analysisFailed && analysisRetry != null && analysisRetry.webVisible;
        webAnalysisStatus = new AnalysisStatus(revision, analysisPending, analysisFailed, textQuestion, result,
                partial, retryable, screenInput, shareResult);
        pushState();
    }

    private static String screenInputReason(Resources strings, ScreenAnalysisDecision input) {
        if (input.source == null) {
            return strings.getString(R.string.analysis_input_reasons, strings.getString(input.imageReason.label),
                    strings.getString(input.structureReason.label));
        }
        Reason reason = input.reason();
        return reason == Reason.NONE ? "" : strings.getString(reason.label);
    }

    private JSONObject screenInputLabels(ScreenAnalysisDecision input, Locale locale) throws JSONException {
        Configuration config = new Configuration();
        config.setLocale(locale);
        Resources strings = createConfigurationContext(config).getResources();
        return new JSONObject()
                .put("source", input.source == null ? "" : strings.getString(input.source.label))
                .put("reasonTitle", strings.getString(R.string.analysis_input_reason))
                .put("reason", screenInputReason(strings, input));
    }

    private boolean analysisBusy() {
        return analysisPending || OverlayService.analysisBusy();
    }

    private boolean canStartAnalysis() {
        return !analysisBusy() && !ScreenCaptureService.CAPTIONS.snapshot().active;
    }

    private boolean hasSubtitleContent() {
        LiveCaptions.Snapshot captions = ScreenCaptureService.CAPTIONS.snapshot();
        return captions.active || !captions.text.isEmpty();
    }

    private boolean canSwapContent() {
        return !analysisBusy() && (!analysisResult.isEmpty() || hasSubtitleContent());
    }

    private void toggleAnalysisView() {
        if (OverlayService.view() == null || !canSwapContent()) {
            return;
        }
        if (subtitleShown) {
            subtitleShown = false;
        } else if (analysisShown) {
            analysisShown = false;
            subtitleShown = hasSubtitleContent();
        } else if (!analysisResult.isEmpty()) {
            analysisShown = true;
        } else {
            subtitleShown = true;
        }
        resetOverlayScroll();
    }

    private void toggleSubtitles() {
        if (ScreenCaptureService.CAPTIONS.snapshot().active) {
            ScreenCaptureService.CAPTIONS.stop();
            redrawOverlay();
            updateStatus(getString(R.string.captions_stopped));
            return;
        }
        authorizeMedia(getString(R.string.captions_access_audio), this::startAuthorizedSubtitles);
    }

    private void startAuthorizedSubtitles() {
        if (analysisBusy() || ScreenCaptureService.CAPTIONS.snapshot().active) {
            return;
        }
        if (!modelAudio) {
            finishAnalysis(getString(R.string.analysis_audio_input_disabled), true);
            return;
        }
        if (!ScreenCaptureService.isActive()) {
            finishAnalysis(getString(R.string.analysis_projection_required), true);
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingSubtitlesAfterPermission = true;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, AUDIO_PERMISSION_REQUEST);
            return;
        }
        AnalysisProvider.Profile profile = profileForCapture();
        if (profile == null) {
            return;
        }
        if (ScreenCaptureService.CAPTIONS.start(this, profile, OverlayService.view() != null)) {
            clearAnalysisRetry(true);
            subtitleShown = true;
            analysisShown = false;
            FloatingCard card = OverlayService.view();
            if (card != null) card.followSubtitle();
            redrawOverlay();
            updateStatus(getString(R.string.captions_started));
        }
    }

    private void onCaptionsChanged() {
        LiveCaptions.Snapshot captions = ScreenCaptureService.CAPTIONS.snapshot();
        if (!captions.active && captions.text.isEmpty()) subtitleShown = false;
        if (!captions.error.isEmpty()) {
            finishAnalysis(captions.error, true);
            return;
        }
        redrawOverlay();
        pushState();
    }

    private String accessMode() {
        return preferences.getString("conversationAccess", DEFAULT_ACCESS);
    }

    private void authorizeMedia(String action, Runnable onAllowed) {
        authorizeAccess(action, false, onAllowed);
    }

    private void authorizeAccess(String action, boolean localPreview, Runnable onAllowed) {
        String access = accessMode();
        if ("web".equals(access)) {
            updateStatus(getString(R.string.access_search_only));
            return;
        }
        if (!"review".equals(access)) {
            onAllowed.run();
            return;
        }
        if (!activityResumed) {
            updateStatus(getString(R.string.access_confirm_in_app));
            return;
        }
        if (reviewingAccess || !canStartAnalysis()) {
            return;
        }
        AnalysisProvider.Profile profile = profileForCapture();
        if (profile == null) {
            return;
        }
        reviewingAccess = true;
        updateStatus(getString(R.string.access_reviewing));
        AnalysisProvider.RequestScope scope = new AnalysisProvider.RequestScope();
        accessReview = scope;
        analysisWorker.execute(() -> {
            String decision = "";
            AnalysisProvider.AnalysisResult report = null;
            try {
                report = AnalysisProvider.askTextResult(profile,
                        "你是权限审查员。用户点按发起了操作："
                        + action + "。这次审查只收到操作类型。"
                        + (localPreview ? "仅在已授权目录中本机预览这个用户选择的文件，判断是否可以直接预览。"
                                : "本次操作可能采集隐私内容并发送给模型，不可跳过用户确认。")
                        + " 只回复 ALLOW、CONFIRM 或 DENY。", scope);
                decision = report.answer == null ? "" : report.answer.trim();
            } catch (IOException ignored) {
                // A missing decision requires confirmation.
            }
            final boolean denied = "DENY".equals(decision);
            final boolean approved = localPreview && "ALLOW".equals(decision);
            recordReviewUsage(profile, report);
            runOnUiThread(() -> {
                if (accessReview != scope) {
                    return;
                }
                accessReview = null;
                reviewingAccess = false;
                if (isDestroyed() || !"review".equals(accessMode())) {
                    return;
                }
                if (denied || !activityResumed) {
                    updateStatus(denied ? getString(R.string.access_review_rejected) : getString(R.string.access_review_retry));
                    return;
                }
                if (approved) {
                    onAllowed.run();
                    return;
                }
                updateStatus(getString(R.string.access_confirmation_required));
                new AlertDialog.Builder(this)
                        .setTitle(getString(R.string.access_confirm_title))
                        .setMessage(getString(localPreview ? R.string.access_local_preview_message
                                : R.string.access_model_capture_message, action))
                        .setNegativeButton(android.R.string.cancel, (dialog, which) -> updateStatus(getString(R.string.access_confirm_cancelled)))
                        .setPositiveButton(getString(R.string.access_allow_once), (dialog, which) -> {
                            if ("review".equals(accessMode())) {
                                onAllowed.run();
                            }
                        })
                        .setOnCancelListener(dialog -> updateStatus(getString(R.string.access_confirm_cancelled)))
                        .show();
            });
        });
    }

    private void cancelAccessReview() {
        if (accessReview != null) {
            accessReview.cancel();
            accessReview = null;
        }
        reviewingAccess = false;
    }

    private void recordReviewUsage(AnalysisProvider.Profile profile, AnalysisProvider.AnalysisResult result) {
        addDiagnostic(result == null ? DiagnosticEvent.REVIEW_UNFINISHED : DiagnosticEvent.REVIEW_COMPLETE);
        if (result != null) {
            recordUsageOnly(profile, result);
        }
    }

    private void recordUsageOnly(AnalysisProvider.Profile profile, AnalysisProvider.AnalysisResult result) {
        try {
            localDataWorker.execute(() -> {
                try {
                    history.recordUsageOnly(System.currentTimeMillis(), profile, result);
                    runOnUiThread(this::pushState);
                } catch (RuntimeException error) {
                    Log.w(TAG, "Unable to record local usage");
                }
            });
        } catch (RejectedExecutionException ignored) {
            // Activity is stopping.
        }
    }

    private enum DiagnosticEvent {
        WORKSPACE_GRANTED(R.string.diagnostic_workspace_granted),
        CAPTURE_OBSCURED(R.string.diagnostic_capture_obscured),
        REVIEW_UNFINISHED(R.string.diagnostic_review_unfinished),
        REVIEW_COMPLETE(R.string.diagnostic_review_complete),
        BROWSER_SEARCH(R.string.diagnostic_browser_search),
        API_SEARCH_COMPLETE(R.string.diagnostic_api_search),
        WORKSPACE_COPY(R.string.diagnostic_workspace_copy),
        PROTECTION_UNAVAILABLE(R.string.diagnostic_protection_unavailable),
        COMPATIBILITY_OPEN(R.string.diagnostic_compatibility_open),
        STRICT_OPEN(R.string.diagnostic_strict_open);

        final int label;

        DiagnosticEvent(int label) {
            this.label = label;
        }
    }

    private void addDiagnostic(DiagnosticEvent event) {
        synchronized (diagnostics) {
            if (diagnostics.length() >= 24) {
                diagnostics.remove(0);
            }
            JSONObject item = new JSONObject();
            try {
                item.put("at", System.currentTimeMillis());
                item.put("code", event.name());
                item.put("event", getString(event.label));
                diagnostics.put(item);
            } catch (JSONException ignored) {
                // Fixed keys and a local message.
            }
        }
    }

    private JSONObject diagnosticReport() {
        JSONObject report = new JSONObject();
        try {
            JSONObject app = new JSONObject();
            app.put("versionName", versionName);
            app.put("versionCode", versionCode);
            app.put("androidApi", Build.VERSION.SDK_INT);
            app.put("signingFingerprintSha256", signingFingerprint);
            JSONObject backends = privacySessions.snapshot();
            boolean permission = Settings.canDrawOverlays(this);
            int protection = permission ? OverlayService.protection() : CAPTURE_NONE;
            String recent = overlayFailure;
            JSONObject overlayReport = new JSONObject();
            overlayReport.put("mode", protection == CAPTURE_SKIPPED ? "excluded"
                    : protection == CAPTURE_SECURE ? "secure" : "off");
            overlayReport.put("overlayAllowed", permission);
            OverlayEntrance.Mode entrance = OverlayEntrance.read(preferences);
            overlayReport.put("entrance", entrance.id);
            overlayReport.put("entranceFallback", OverlayService.entranceFallback(this, entrance));
            overlayReport.put("entranceAttachFailures", preferences.getInt(OverlayService.ENTRANCE_FAILURES, 0));
            overlayReport.put("hiddenApi", hiddenApiStatus);
            overlayReport.put("backend", backends.optString("selected"));
            overlayReport.put("sessionReady", backends.optBoolean("sessionReady"));
            String backendFailure = backends.optString("failure");
            overlayReport.put("backendFailure", backendFailure);
            overlayReport.put("recentFailure", recent.isEmpty() ? backendFailure : recent);
            report.put("schema", 2);
            report.put("app", app);
            report.put("overlay", overlayReport);
            report.put("audioCapability", audioCapabilitySnapshot());
            CrashReports.Record crash = lastCrash;
            report.put("crash", crash == null ? JSONObject.NULL : new JSONObject()
                    .put("id", crash.id).put("at", crash.at).put("kind", crash.summary.split("[:\\s]", 2)[0]));
            synchronized (diagnostics) {
                report.put("events", new JSONArray(diagnostics.toString()));
            }
        } catch (JSONException ignored) {
            return new JSONObject();
        }
        return report;
    }

    private JSONObject diagnosticSettings() throws JSONException {
        String quality = preferences.getString("renderQuality", "medium");
        if (!"low".equals(quality) && !"high".equals(quality)) quality = "medium";
        return new JSONObject()
                .put("schema", 1)
                .put("versionName", versionName).put("versionCode", versionCode)
                .put("channel", CrashReports.channel(this)).put("androidApi", Build.VERSION.SDK_INT)
                .put("theme", preferences.getInt("theme", 1) == 1 ? "night" : "day")
                .put("textZoom", preferences.getInt("webTextZoom", 100))
                .put("quality", quality)
                .put("overlayEntrance", OverlayEntrance.read(preferences).id)
                .put("compatibilityWindow", allowCompatibilityWindow())
                .put("overlayOpacity", opacityPercent).put("overlayPalette", paletteIndex)
                .put("roundCorners", webStyleSetting("roundCorners"))
                .put("edgeHighlight", webStyleSetting("edgeHighlight"))
                .put("screenCaptureBackend", screenCaptureBackend()).put("imageStructure", structureRequested())
                .put("structureRedaction", UiTreeWindow.redactionEnabled(this))
                .put("microphoneFallback", preferences.getBoolean(MICROPHONE_FALLBACK, false))
                .put("modelImageInput", modelImage).put("modelAudioInput", modelAudio)
                .put("webSearch", isWebSearchEnabled())
                .put("deepSeekSearch", preferences.getBoolean("web_deepSeekSearch", true))
                .put("reduceMotion", preferences.getBoolean("web_reduceMotion", false));
    }

    private void chooseDiagnosticExport(boolean bundle) {
        if (!activityResumed || diagnosticExportPending || "writing".equals(diagnosticExportStatus)) return;
        Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(bundle ? "application/zip" : "application/json")
                .putExtra(Intent.EXTRA_TITLE, bundle ? "serans-ate-diagnostics.zip" : "serans-ate-diagnostics.json");
        diagnosticExportPending = true;
        diagnosticExportBundle = bundle;
        diagnosticExportStatus = "choosing";
        pushState();
        try {
            startActivityForResult(create, DIAGNOSTIC_EXPORT);
        } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
            diagnosticExportPending = false;
            diagnosticExportStatus = "failed";
            pushState();
        }
    }

    private void completeDiagnosticExport(int resultCode, Intent data) {
        if (!diagnosticExportPending) return;
        diagnosticExportPending = false;
        Uri destination = data != null ? data.getData() : null;
        if (resultCode != RESULT_OK || destination == null) {
            diagnosticExportStatus = "cancelled";
            pushState();
            return;
        }
        if (!"content".equals(destination.getScheme())) {
            diagnosticExportStatus = "failed";
            pushState();
            return;
        }
        diagnosticExportStatus = "writing";
        pushState();
        boolean bundle = diagnosticExportBundle;
        localDataWorker.execute(() -> {
            boolean saved = false;
            try {
                JSONObject snapshot = bundle ? diagnosticSettings() : diagnosticReport();
                try (java.io.OutputStream target = getContentResolver().openOutputStream(destination, "wt")) {
                    if (target != null) {
                        if (bundle) CrashReports.writeBundle(this, target, snapshot);
                        else target.write(snapshot.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                        saved = true;
                    }
                }
            } catch (IOException | JSONException | SecurityException failure) {
                saved = false;
            }
            final String result = saved ? "saved" : "failed";
            runOnUiThread(() -> {
                diagnosticExportStatus = result;
                pushState();
            });
        });
    }

    private void acknowledgeCrashNotice() {
        CrashReports.Record visible = lastCrash;
        if (visible == null || !visible.unread) return;
        localDataWorker.execute(() -> {
            if (!CrashReports.markSeen(this, visible)) return;
            lastCrash = CrashReports.latest(this);
            pushState();
        });
    }

    private boolean isWebSearchEnabled() {
        return preferences.getBoolean("web_webSearch", true);
    }

    private void openWebSearch(String query) {
        if (!isWebSearchEnabled() || query.isEmpty()) {
            updateStatus(isWebSearchEnabled() ? getString(R.string.search_query_required) : getString(R.string.search_disabled));
            return;
        }
        Uri url = Uri.parse("https://www.bing.com/search").buildUpon()
                .appendQueryParameter("q", query).build();
        openDeviceSettings(new Intent(Intent.ACTION_VIEW, url));
        addDiagnostic(DiagnosticEvent.BROWSER_SEARCH);
    }

    private static JSONObject searchState(JSONArray hits, boolean loading, String error) {
        JSONObject state = new JSONObject();
        try {
            state.put("results", hits == null ? new JSONArray() : hits);
            state.put("loading", loading);
            state.put("error", error);
        } catch (JSONException ignored) {
            // Fixed fields.
        }
        return state;
    }

    private void cancelSearch() {
        synchronized (searchLock) {
            if (searchRequest != null) {
                searchRequest.cancel();
                searchRequest = null;
            }
            searchLinks = java.util.Collections.emptyList();
            searchState = searchState(null, false, "");
        }
    }

    private void runApiSearch(String query) {
        if (!isWebSearchEnabled() || !preferences.getBoolean("web_deepSeekSearch", true)) {
            return;
        }
        AnalysisProvider.RequestScope request = new AnalysisProvider.RequestScope();
        synchronized (searchLock) {
            cancelSearch();
            searchRequest = request;
            searchState = searchState(null, true, "");
        }
        try {
            searchWorker.execute(() -> {
                JSONObject result;
                List<String> links = new ArrayList<>();
                try {
                    AnalysisProvider.Profile profile = AnalysisProvider.load(this);
                    JSONArray hits = DeepSeekWebSearch.search(profile, query, request);
                    result = searchState(hits, false, "");
                    for (int i = 0; i < hits.length(); i++) {
                        links.add(hits.optJSONObject(i).optString("url"));
                    }
                } catch (IOException error) {
                    String message = LocalizedFailure.message(this, error);
                    result = searchState(null, false, message == null ? getString(R.string.search_failed) : message);
                }
                synchronized (searchLock) {
                    if (searchRequest != request) {
                        return;
                    }
                    searchRequest = null;
                    searchLinks = links;
                    searchState = result;
                }
                addDiagnostic(DiagnosticEvent.API_SEARCH_COMPLETE);
                runOnUiThread(this::pushState);
            });
        } catch (RejectedExecutionException ignored) {
            cancelSearch();
        }
        runOnUiThread(this::pushState);
    }

    private void openDeviceSettings(Intent intent) {
        try {
            startActivity(intent);
        } catch (RuntimeException error) {
            updateStatus(getString(R.string.system_entry_missing));
        }
    }

    private void openWorkspace() {
        if (isDestroyed()) {
            return;
        }
        String access = accessMode();
        if ("web".equals(access)) {
            updateStatus(getString(R.string.access_search_only_short));
            return;
        }
        boolean write = "full".equals(access);
        localDataWorker.execute(() -> {
            try {
                JSONObject grant = workspace.state();
                JSONArray entries = grant.optBoolean("selected")
                        ? workspace.list().optJSONArray("entries") : null;
                runOnUiThread(() -> showWorkspace(access, write, grant, entries));
            } catch (IOException | JSONException | RuntimeException error) {
                runOnUiThread(() -> updateStatus(error.getMessage()));
            }
        });
    }

    private void showWorkspace(String access, boolean write, JSONObject grant, JSONArray entries) {
        if (!activityResumed || !access.equals(accessMode())) {
            return;
        }
        boolean selected = grant.optBoolean("selected");
        int count = entries == null ? 0 : entries.length();
        String[] labels = new String[count];
        for (int i = 0; i < count; i++) {
            labels[i] = entries.optJSONObject(i).optString("name");
        }
        AlertDialog.Builder dialog = new AlertDialog.Builder(this)
                .setTitle(selected ? grant.optString("label", getString(R.string.workspace_title)) : getString(R.string.workspace_grant))
                .setNegativeButton(getString(R.string.native_done), (view, which) -> pushState())
                .setNeutralButton(getString(R.string.workspace_choose_folder), (view, which) -> {
                    workspaceWriteRequested = write;
                    try {
                        startActivityForResult(workspace.pickDirectory(write), WORKSPACE_CONSENT);
                    } catch (RuntimeException error) {
                        updateStatus(getString(R.string.workspace_file_picker_missing));
                    }
                });
        if (selected) {
            dialog.setPositiveButton(getString(R.string.workspace_revoke), (view, which) -> {
                attachedDocument = null;
                localDataWorker.execute(() -> {
                    try {
                        workspace.revoke();
                        runOnUiThread(() -> updateStatus(getString(R.string.workspace_revoked)));
                    } catch (IOException error) {
                        runOnUiThread(() -> updateStatus(error.getMessage()));
                    }
                });
            });
        }
        if (count == 0) {
            dialog.setMessage(selected ? getString(R.string.workspace_no_text) : getString(R.string.workspace_choose_system));
        } else {
            dialog.setItems(labels, (view, index) -> {
                JSONObject item = entries.optJSONObject(index);
                requestDocument(access, item, write && grant.optBoolean("writable"));
            });
        }
        dialog.show();
    }

    private void requestDocument(String access, JSONObject item, boolean writable) {
        Runnable open = () -> localDataWorker.execute(() -> {
            if (!access.equals(accessMode())) {
                return;
            }
            try {
                String contents = workspace.readText(item.optString("id"));
                runOnUiThread(() -> showDocument(access, item.optString("name"), contents, writable));
            } catch (IOException error) {
                runOnUiThread(() -> updateStatus(error.getMessage()));
            }
        });
        if ("review".equals(access)) {
            authorizeAccess(getString(R.string.workspace_read_single), true, open);
        } else {
            open.run();
        }
    }

    private void showDocument(String access, String name, String contents, boolean writable) {
        if (!activityResumed || !access.equals(accessMode())) {
            return;
        }
        AlertDialog.Builder dialog = new AlertDialog.Builder(this)
                .setTitle(name)
                .setMessage(contents)
                .setNegativeButton(getString(R.string.native_back), (view, which) -> openWorkspace())
                .setPositiveButton(getString(R.string.workspace_attach_next), (view, which) -> {
                    attachedDocument = "用户提供的文档内容：\n" + TextBoundaries.prefix(contents, 2300);
                    updateStatus(getString(R.string.workspace_attached));
                });
        if (writable) {
            dialog.setNeutralButton(getString(R.string.workspace_edit_copy), (view, which) -> editDocumentCopy(name, contents));
        }
        dialog.show();
    }

    private void editDocumentCopy(String name, String contents) {
        if (!"full".equals(accessMode())) {
            return;
        }
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setText(contents);
        input.setMaxLines(12);
        int extension = name.lastIndexOf('.');
        String stem = extension > 0 ? name.substring(0, extension) : name;
        String copy = TextBoundaries.prefix(stem, 40) + "-Serans-" + System.currentTimeMillis() + ".txt";
        new AlertDialog.Builder(this).setTitle(getString(R.string.workspace_edit_text_copy)).setView(input)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(getString(R.string.workspace_save_copy), (view, which) -> {
                    String output = input.getText().toString();
                    localDataWorker.execute(() -> {
                        if (!"full".equals(accessMode())) {
                            return;
                        }
                        try {
                            workspace.saveNewText(copy, output);
                            addDiagnostic(DiagnosticEvent.WORKSPACE_COPY);
                            runOnUiThread(() -> updateStatus(getString(R.string.workspace_saved, copy)));
                        } catch (IOException | JSONException error) {
                            runOnUiThread(() -> updateStatus(error.getMessage()));
                        }
                    });
                }).show();
    }

    private void launchMediaMode(String mode, String question) {
        if ("web".equals(accessMode())) {
            updateStatus(getString(R.string.access_search_only));
            return;
        }
        if ("captions".equals(mode) && ScreenCaptureService.CAPTIONS.snapshot().active) {
            toggleSubtitles();
            return;
        }
        boolean imageWithoutSharing = "vision".equals(mode)
                && (SCREEN_ROOT.equals(screenCaptureBackend()) || structureRequested());
        if (!ScreenCaptureService.isActive() && !imageWithoutSharing) {
            updateStatus(getString(R.string.analysis_share_required));
            return;
        }
        switch (mode) {
            case "vision":
                analyzeScreen(question, AnalysisHistory.Source.SCREEN);
                break;
            case "audio":
                transcribeScreen();
                break;
            case "captions":
                if (OverlayService.protection() != CAPTURE_NONE || !privacySessions.canDisplayStrict()) {
                    toggleSubtitles();
                } else {
                    captionsOnOpen = true;
                    showOverlay("skip");
                }
                break;
            default:
                break;
        }
    }

    private void resetOverlayScroll() {
        FloatingCard shown = OverlayService.view();
        if (shown != null) {
            shown.resetScroll();
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(value, max));
    }

    private void redrawOverlay() {
        FloatingCard shown = OverlayService.view();
        if (shown != null) shown.drawCard();
    }

    private void updateStatus(String message) {
        statusText = message != null ? message : "";
        if (webView != null) {
            pushState();
            return;
        }
        redrawOverlay();
    }

    private void applyIntent(Intent intent) {
        if (intent.getBooleanExtra(SplashActivity.EXTRA_UI_TREE_DEMO, false)) {
            intent.removeExtra(SplashActivity.EXTRA_UI_TREE_DEMO);
            uiTreeDemoPending = true;
            showPendingUiTreeDemo();
        }
        if (PrivacyWindowShortcutActivity.ACTION.equals(intent.getAction())) {
            privacyEntryPending = true;
            openPrivacyEntryIfResumed();
            return;
        }
        String mode = intent.getStringExtra("mode");
        if ("close".equals(mode)) {
            closeOverlay();
        } else if ("skip".equals(mode) || "secure".equals(mode)) {
            showOverlay("skip");
        }
    }

    private void openPrivacyEntryIfResumed() {
        if (!activityResumed || !privacyEntryPending) return;
        privacyEntryPending = false;
        FloatingCard shown = OverlayService.view();
        if (shown == null || shown.isCompatibility() || !shown.isAttachedToWindow()) {
            requestPrivacyWindow(false);
        }
    }

    void showOverlay(String mode) {
        showOverlay(false, null);
    }

    private void requestPrivacyWindow(boolean expandImmediately) {
        if (privacySessions.isPending()) {
            return;
        }
        if (!Settings.canDrawOverlays(this) || privacySessions.canDisplayStrict()) {
            showOverlay(expandImmediately, null);
            return;
        }
        if (!activityResumed) {
            android.widget.Toast.makeText(this, getString(R.string.privacy_start_in_app), android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        if (ScreenCaptureService.isActive() || analysisBusy() || reviewingAccess) {
            updateStatus(getString(R.string.privacy_stop_media_first));
            return;
        }
        updateStatus(null);
        privacySessions.launch();
    }

    private void openRootManager(String packageName, boolean forScreenCapture) {
        if (forScreenCapture && (!activityResumed || !SCREEN_ROOT.equals(screenCaptureBackend()))) return;
        Intent manager = getPackageManager().getLaunchIntentForPackage(packageName);
        if (manager == null) {
            if (MAGISK_PACKAGE.equals(packageName)) rootManagerAvailable = false;
            if (KERNEL_SU_NEXT_PACKAGE.equals(packageName)) kernelSuNextAvailable = false;
            updateStatus(getString(R.string.privacy_root_manual_grant));
            return;
        }
        try {
            startActivity(manager);
            if (forScreenCapture) refreshScreenRootOnResume = true;
        } catch (RuntimeException error) {
            updateStatus(getString(R.string.screen_root_manager_open_failed));
        }
    }

    private void switchPrivacyBackend(PrivacyBackend.Kind backend) {
        if (backend == null || privacySessions.isSelected(backend) || !activityResumed) {
            return;
        }
        Runnable apply = () -> {
            if (privacySessions.select(backend)) {
                wirelessPairing.cancel();
                closeOverlay();
            }
        };
        if (OverlayService.view() != null) {
            new AlertDialog.Builder(this).setTitle(getString(R.string.privacy_switch_title))
                    .setMessage(getString(R.string.privacy_switch_message))
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(getString(R.string.privacy_switch_confirm), (dialog, which) -> apply.run())
                    .show();
        } else {
            apply.run();
        }
    }

    private void showOverlay(boolean expandImmediately, OverlayEntrance.Action action) {
        boolean startCaptions = captionsOnOpen;
        closeOverlay();
        captionsOnOpen = startCaptions;
        if (!Settings.canDrawOverlays(this)) {
            overlayFailure = "overlay_permission_required";
            if (captionsOnOpen) {
                captionsOnOpen = false;
                toggleSubtitles();
                return;
            }
            openDeviceSettings(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
            updateStatus(getString(R.string.privacy_overlay_required));
            return;
        }
        if (!privacySessions.canDisplayStrict()) {
            updateStatus(getString(R.string.privacy_selected_session_required));
            return;
        }
        attachOverlay(expandImmediately || captionsOnOpen ? OverlayForm.CARD : OverlayForm.BALL, false, action);
    }


    private final OverlayService.ActivityListener floatingCardListener = new OverlayService.ActivityListener() {
        @Override public FloatingCard.RenderState readState() {
            boolean canRetry = analysisShown && overlayAnalysisFailed && !subtitleShown
                    && analysisRetry != null && !analysisRetry.textQuestion;
            boolean streaming = analysisStream != null && !analysisStream.retry.textQuestion
                    && !analysisStream.visible.isEmpty();
            LiveCaptions.Snapshot captions = ScreenCaptureService.CAPTIONS.snapshot();
            return new FloatingCard.RenderState(captions.text, analysisResult, note,
                    opacityPercent, PALETTES[paletteIndex], analysisPending, subtitleShown, analysisShown,
                    overlayAnalysisFailed, captions.active, modelImage, modelAudio, audioSource, roundCorners,
                    edgeHighlight, canStartAnalysis(), canSwapContent(), canRetry, streaming,
                    overlayScreenInput, overlayShareResult);
        }

        @Override public void restoreWindowAnalysis(String answer, boolean failed, boolean audio, boolean partial,
                ScreenAnalysisDecision screenInput, AnalysisShare.Result shareResult) {
            analysisRetry = failed && partial ? windowRetry : null;
            windowRetry = null;
            audioSource = audio;
            finishAnalysis(answer, failed, false, screenInput, shareResult);
        }

        @Override public void analysisChanged() { pushState(); }

        @Override public void openFromEntrance(OverlayEntrance.Action action) {
            if (action == OverlayEntrance.Action.OPEN || !Settings.canDrawOverlays(ProbeActivity.this)
                    || !privacySessions.canDisplayStrict()) {
                requestPrivacyWindow(true);
                return;
            }
            if (entranceMediaAvailable()) showOverlay(true, action);
        }

        @Override public void runEntranceAction(OverlayEntrance.Action action) {
            if (!entranceMediaAvailable()) return;
            boolean stoppingCaptions = action == OverlayEntrance.Action.CAPTIONS
                    && ScreenCaptureService.CAPTIONS.snapshot().active;
            if (!stoppingCaptions && !activityResumed) {
                if ("review".equals(accessMode())) {
                    finishAnalysis(getString(R.string.access_confirm_in_app), true);
                    return;
                }
                if (action != OverlayEntrance.Action.ANALYZE
                        && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    finishAnalysis(getString(R.string.overlay_entrance_audio_permission), true);
                    return;
                }
            }
            switch (action) {
                case ANALYZE: act(FloatingCard.OverlayTouch.ANALYZE); break;
                case CAPTIONS: act(FloatingCard.OverlayTouch.SUBTITLE); break;
                case AUDIO: act(FloatingCard.OverlayTouch.AUDIO); break;
                default: break;
            }
        }

        @Override public void entranceChanged() { pushState(); }

        @Override public void close() { closeOverlay(); }

        @Override public void act(FloatingCard.OverlayTouch action) {
            switch (action) {
                case ASK_AGAIN: retryAnalysis(true); break;
                case ANALYZE: analyzeScreen(null, AnalysisHistory.Source.WINDOW_IMAGE); break;
                case AUDIO: transcribeScreen(); break;
                case SUBTITLE: toggleSubtitles(); break;
                case SWAP_CONTENT: toggleAnalysisView(); break;
                default: break;
            }
        }

        @Override public void sendStructureText(String text) {
            String script = "window.__seransSendStructure && window.__seransSendStructure("
                    + JSONObject.quote(text) + ")";
            if (webView == null) {
                Toast.makeText(ProbeActivity.this, R.string.ui_tree_send_unavailable, Toast.LENGTH_LONG).show();
                return;
            }
            webView.evaluateJavascript(script, result -> {
                if (!"true".equals(result)) {
                    Toast.makeText(ProbeActivity.this, R.string.ui_tree_send_unavailable, Toast.LENGTH_LONG).show();
                }
            });
        }

        @Override public void openQuestion(FloatingCard card, String context) {
            showFollowUp(card, context);
        }

        @Override public boolean excludeFromCapture(FloatingCard view) {
            return ProbeActivity.this.excludeFromCapture(view);
        }

        @Override public void protectionUnavailable() {
            boolean captions = captionsOnOpen;
            closeOverlay();
            privacySessions.unsupportedSession();
            if (captions) toggleSubtitles();
            else showSkipUnavailable();
        }

        @Override public void surfaceReady(FloatingCard view) {
            if (captionsOnOpen) {
                view.post(() -> {
                    if (OverlayService.owns(view) && captionsOnOpen) {
                        captionsOnOpen = false;
                        toggleSubtitles();
                    }
                });
            }
        }

        @Override public void framePresented(boolean compatibility) {
            updateStatus(compatibility
                    ? getString(R.string.privacy_compat_active)
                    : getString(R.string.privacy_strict_active));
            addDiagnostic(compatibility ? DiagnosticEvent.COMPATIBILITY_OPEN : DiagnosticEvent.STRICT_OPEN);
        }

        @Override public void suspended() { updateStatus(getString(R.string.privacy_window_suspended)); }

        @Override public void detached() {
            dismissFollowUp();
            resetOverlayState();
            updateStatus(getString(R.string.overlay_window_lost));
        }

        @Override public void lost(FloatingCard view, String code, String message) {
            overlayLost(view, code, message);
        }
    };

    private void showFollowUp(FloatingCard card, String context) {
        if (!OverlayService.owns(card) || followUp != null || !canStartAnalysis()) return;
        try {
            followUp = FollowUpActivity.open(this, card,
                    () -> ScreenCaptureService.CAPTIONS.snapshot().active ? R.string.overlay_question_stop_subtitles
                            : analysisBusy() ? R.string.overlay_question_wait : 0,
                    question -> {
                        followUp = null;
                        if (question != null && OverlayService.owns(card)) {
                            card.prepareForQuestionResult();
                            askTextQuestion(question, context, true);
                        }
                    });
        } catch (RuntimeException failure) {
            Log.w(TAG, "Unable to open follow-up editor", failure);
            android.widget.Toast.makeText(this, R.string.overlay_question_unavailable,
                    android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    private boolean entranceMediaAvailable() {
        return !isFinishing() && !isDestroyed() && !analysisBusy() && !reviewingAccess
                && !projectionConsentPending && !ScreenCaptureService.isTransitioning();
    }

    private void attachOverlay(OverlayForm form, boolean compatibility) {
        attachOverlay(form, compatibility, null);
    }

    private void attachOverlay(OverlayForm form, boolean compatibility, OverlayEntrance.Action action) {
        overlayFailure = "";
        if (!OverlayService.requestOpen(this, form, compatibility, action)) {
            overlayLost(null, "attach_failed", getString(R.string.overlay_service_failed));
        }
    }

    private void refreshOverlayPermission() {
        if (isFinishing() || isDestroyed()) return;
        OverlayService.refreshEntrance(this, activityResumed);
        pushState();
    }

    private void overlayLost(FloatingCard view, String code, String message) {
        if (OverlayService.view() != null && !OverlayService.owns(view)) return;
        overlayFailure = code;
        boolean startCaptions = captionsOnOpen;
        closeOverlay();
        if (startCaptions) {
            toggleSubtitles();
            return;
        }
        updateStatus(message);
    }

    private boolean excludeFromCapture(SurfaceView view) {
        StrictSurfaceProtection.Outcome outcome = StrictSurfaceProtection.exclude(view);
        hiddenApiStatus = outcome.hiddenApiStatus;
        if (!outcome.failure.isEmpty()) overlayFailure = outcome.failure;
        return outcome == StrictSurfaceProtection.Outcome.EXCLUDED;
    }

    void closeOverlay() {
        dismissFollowUp();
        OverlayService.closeWindow();
        resetOverlayState();
        updateStatus(null);
    }

    private void restoreInterruptedFollowUp() {
        String mode = preferences.getString(FollowUpActivity.RETURN_CARD, "");
        if (mode.isEmpty()) return;
        FloatingCard card = OverlayService.view();
        if (FollowUpActivity.editing(card)) return;
        if (card != null) {
            card.setVisibility(View.VISIBLE);
        } else if ("compatibility".equals(mode)) {
            if (allowCompatibilityWindow()) showCompatibilityWindow();
        } else if (!privacySessions.canDisplayStrict()) {
            if (!Settings.canDrawOverlays(this)) {
                preferences.edit().remove(FollowUpActivity.RETURN_CARD).apply();
            }
            requestPrivacyWindow(true);
            return;
        } else {
            showOverlay(true, null);
        }
        preferences.edit().remove(FollowUpActivity.RETURN_CARD).apply();
    }

    private void dismissFollowUp() {
        if (followUp != null) {
            FollowUpActivity.Request request = followUp;
            followUp = null;
            request.cancel();
        }
    }

    private void resetOverlayState() {
        windowRetry = null;
        captionsOnOpen = false;
        cancelMediaWork();
    }

    private boolean allowCompatibilityWindow() {
        return preferences.getBoolean(COMPATIBILITY_WINDOW, false);
    }

    private void changeCompatibilityWindow(boolean enabled) {
        if (!enabled) {
            if (compatibilityConfirmation != null) {
                compatibilityConfirmation.dismiss();
            }
            preferences.edit().putBoolean(COMPATIBILITY_WINDOW, false).apply();
            FloatingCard shown = OverlayService.view();
            if (shown != null && shown.isCompatibility()) {
                closeOverlay();
            }
            pushState();
            return;
        }
        if (!activityResumed || allowCompatibilityWindow() || compatibilityConfirmation != null) {
            return;
        }
        showCompatibilityConfirmation(false, this::pushState);
    }

    private void requestCompatibilityWindow() {
        if (!activityResumed || compatibilityConfirmation != null) {
            return;
        }
        if (allowCompatibilityWindow()) {
            showCompatibilityWindow();
        } else {
            showCompatibilityConfirmation(false, this::showCompatibilityWindow);
        }
    }

    private void showCompatibilityWindow() {
        if (!Settings.canDrawOverlays(this)) {
            openDeviceSettings(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
            return;
        }
        closeOverlay();
        attachOverlay(OverlayForm.CARD, true);
    }

    private void showCompatibilityConfirmation(boolean finalConfirmation, Runnable onConfirmed) {
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(finalConfirmation ? getString(R.string.privacy_compat_final_title) : getString(R.string.privacy_compat_first_title))
                .setMessage(finalConfirmation
                        ? getString(R.string.privacy_compat_final_message)
                        : getString(R.string.privacy_compat_first_message))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(finalConfirmation ? getString(R.string.privacy_compat_allow) : getString(R.string.privacy_compat_continue), (confirmation, which) -> {
                    if (finalConfirmation) {
                        preferences.edit().putBoolean(COMPATIBILITY_WINDOW, true).apply();
                        onConfirmed.run();
                    } else {
                        showCompatibilityConfirmation(true, onConfirmed);
                    }
                })
                .create();
        dialog.setOnDismissListener(dismissed -> {
            if (compatibilityConfirmation == dialog) {
                compatibilityConfirmation = null;
            }
        });
        compatibilityConfirmation = dialog;
        dialog.show();
    }

    private void showSkipUnavailable() {
        addDiagnostic(DiagnosticEvent.PROTECTION_UNAVAILABLE);
        updateStatus(getString(R.string.privacy_skip_unavailable));
        if (!activityResumed) {
            android.widget.Toast.makeText(this, getString(R.string.privacy_skip_toast), android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.privacy_skip_title))
                .setMessage(getString(R.string.privacy_skip_message))
                .setPositiveButton(R.string.overlay_action_close, null)
                .show();
    }

    private final class SettingIcon extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final SettingsPage page;

        SettingIcon(SettingsPage page) {
            super(ProbeActivity.this);
            this.page = page;
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.scale(getWidth() / 40f, getHeight() / 40f);
            OverlayRenderer.fill(canvas, paint, 0, 0, 40, 40, 7, 0xffe7eadc);
            OverlayRenderer.outline(canvas, paint, 0.5f, 0.5f, 39.5f, 39.5f, 7, 0xffc6ceb5);
            if (page == SettingsPage.PRIVACY) {
                lock(canvas, paint, 9, 8, ACCENT);
                return;
            }
            paint.setColor(ACCENT);
            paint.setStrokeWidth(1.5f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            if (page == SettingsPage.ANALYSIS) {
                paint.setStyle(Paint.Style.STROKE);
                canvas.drawRoundRect(10, 12, 30, 28, 3, 3, paint);
                canvas.drawLine(13, 20, 27, 20, paint);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(20, 20, 2.4f, paint);
                return;
            }
            for (int i = 0; i < 3; i++) {
                int y = 13 + i * 7;
                canvas.drawLine(10, y, 30, y, paint);
                canvas.drawCircle(i == 1 ? 24 : 16, y, 2.4f, paint);
            }
        }
    }

    private static void lock(Canvas canvas, Paint paint, float x, float y, int color) {
        paint.setColor(color);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.65f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        canvas.drawArc(new RectF(x + 6, y + 3, x + 16, y + 15), 180, 180, false, paint);
        canvas.drawRoundRect(x + 3, y + 9, x + 19, y + 22, 3, 3, paint);
        canvas.drawLine(x + 11, y + 14, x + 11, y + 17, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private static void canvasText(Canvas canvas, Paint paint, String text, float x, float y, int size, int color, boolean bold) {
        paint.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        paint.setTextSize(size);
        paint.setColor(color);
        canvas.drawText(text, x, y, paint);
    }

    private LinearLayout column() {
        LinearLayout result = new LinearLayout(this);
        result.setOrientation(LinearLayout.VERTICAL);
        return result;
    }

    private void add(LinearLayout column, View view, int height, int margin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, height);
        params.topMargin = dp(margin);
        column.addView(view, params);
    }

    private TextView label(String text, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        view.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        return view;
    }

    private TextView action(String text, int color, int ink, int border) {
        TextView view = label(text, 14, ink, true);
        view.setGravity(Gravity.CENTER);
        view.setFocusable(true);
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(0x20546139), rounded(color, border, 11), null));
        return view;
    }

    private TextView accentAction(String text) {
        TextView view = action(text, 0xffc4ce9a, ACCENT_INK, 0);
        GradientDrawable surface = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xffe3e9ca, 0xffbcc791});
        surface.setCornerRadius(dp(11));
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(0x21546139), surface, null));
        return view;
    }

    private GradientDrawable rounded(int color, int border, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        if (border != 0) {
            shape.setStroke(dp(1), border);
        }
        return shape;
    }

    private int dp(int size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }

    /** 新版 HTML 界面与原生之间的桥，方法名/返回值与新版 UI 一致。 */
    private long historyRevision() {
        try {
            return history.revision();
        } catch (RuntimeException error) {
            return 0L;
        }
    }

    private static boolean validHistoryId(String id) {
        return id != null && id.matches("[1-9][0-9]{0,18}");
    }

    private static JSONObject accountState(boolean loading, JSONObject response) {
        JSONArray balances = response == null ? null : response.optJSONArray("balances");
        try {
            return new JSONObject().put("loading", loading)
                    .put("available", response != null && response.optBoolean("available"))
                    .put("balances", balances == null ? new JSONArray() : balances)
                    .put("checkedAt", response == null ? 0L : response.optLong("checkedAt"))
                    .put("error", response == null ? "" : response.optString("error"));
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private String localizedError(int message) {
        return "{\"error\":" + JSONObject.quote(getString(message)) + "}";
    }

    private JSONObject accountError() {
        try {
            return new JSONObject().put("error", getString(R.string.account_query_failed));
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private void refreshAccountBalance() {
        long revision;
        synchronized (accountLock) {
            if (accountBalance.optBoolean("loading")) {
                return;
            }
            revision = ++accountRevision;
            accountBalance = accountState(true, null);
        }
        pushState();
        try {
            accountWorker.execute(() -> {
                JSONObject response;
                try {
                    AnalysisProvider.Profile current;
                    synchronized (accountLock) {
                        if (revision != accountRevision) {
                            return;
                        }
                        current = AnalysisProvider.load(getApplicationContext());
                    }
                    response = DeepSeekAccount.fetch(getApplicationContext(), current);
                } catch (IOException | RuntimeException error) {
                    response = accountError();
                }
                JSONObject result = response;
                runOnUiThread(() -> finishAccountBalance(revision, result));
            });
        } catch (RejectedExecutionException error) {
            finishAccountBalance(revision, accountError());
        }
    }

    private void finishAccountBalance(long revision, JSONObject response) {
        synchronized (accountLock) {
            if (isDestroyed() || revision != accountRevision) {
                return;
            }
            accountBalance = accountState(false, response);
        }
        pushState();
    }

    private static JSONObject catalogState(JSONArray entries, boolean draft, boolean loading, String error) {
        JSONObject state = new JSONObject();
        try {
            state.put("models", entries == null ? new JSONArray() : entries);
            state.put("draft", draft);
            state.put("loading", loading);
            state.put("error", error);
        } catch (JSONException ignored) {
            // The values have fixed serializable types.
        }
        return state;
    }

    private void clearCatalog() {
        synchronized (catalogLock) {
            if (catalogRequest != null) {
                catalogRequest.cancel();
                catalogRequest = null;
            }
            catalog = catalogState(null, false, false, "");
        }
    }

    private void fetchModelCatalog(String address, String key, boolean draft, boolean clearKey) {
        AnalysisProvider.RequestScope request = new AnalysisProvider.RequestScope();
        synchronized (catalogLock) {
            clearCatalog();
            catalogRequest = request;
            catalog = catalogState(null, draft, true, "");
        }
        try {
            catalogWorker.execute(() -> {
                JSONObject state;
                try {
                    AnalysisProvider.Profile stored = AnalysisProvider.load(this);
                    String endpoint = !draft || address == null || address.trim().isEmpty() ? stored.endpoint : address.trim();
                    String enteredKey = !draft || key == null ? "" : key.trim();
                    String token = draft && clearKey ? "" : enteredKey.isEmpty() && endpoint.equals(stored.endpoint)
                            ? stored.apiKey : enteredKey;
                    AnalysisProvider.Profile requestProfile = new AnalysisProvider.Profile(endpoint, "", token,
                            stored.prompt, stored.imageInput, stored.audioInput, stored.maxTokens);
                    JSONArray models = AnalysisProvider.listModels(requestProfile, request);
                    state = catalogState(models, draft, false, models.length() == 0 ? getString(R.string.catalog_no_models) : "");
                } catch (IOException error) {
                    String message = LocalizedFailure.message(this, error);
                    state = catalogState(null, draft, false, message == null
                            ? getString(R.string.catalog_fetch_failed) : message);
                }
                synchronized (catalogLock) {
                    if (catalogRequest != request) {
                        return;
                    }
                    catalogRequest = null;
                    catalog = state;
                }
                runOnUiThread(this::pushState);
            });
        } catch (RejectedExecutionException ignored) {
            clearCatalog();
        }
        runOnUiThread(this::pushState);
    }

    private static boolean hasModality(JSONArray modalities, String modality) {
        for (int i = 0; i < modalities.length(); i++) {
            if (modality.equalsIgnoreCase(modalities.optString(i))) {
                return true;
            }
        }
        return false;
    }

    private final class ShellBridge {

        @JavascriptInterface
        public void showUiTree() {
            Log.i(TAG, "showUiTree bridge called");
            runOnUiThread(() -> UiTreeWindow.show(ProbeActivity.this));
        }

        @JavascriptInterface
        public String getState() {
            try {
                JSONObject state = new JSONObject();
                state.put("theme", preferences.getInt("theme", 1) == 1 ? "night" : "day");
                state.put("versionName", versionName);
                state.put("versionCode", versionCode);
                state.put("signingFingerprintSha256", signingFingerprint);
                CrashReports.Record crash = lastCrash;
                state.put("crashPending", crash != null && crash.unread);
                state.put("pendingCrashId", crash != null && crash.unread ? crash.id : "");
                state.put("diagnosticExportStatus", diagnosticExportStatus);
                state.put("workspace", workspace.state().optBoolean("selected"));
                boolean overlayAllowed = Settings.canDrawOverlays(ProbeActivity.this);
                int protection = overlayAllowed ? OverlayService.protection() : CAPTURE_NONE;
                state.put("windowOpen", protection != CAPTURE_NONE);
                state.put("windowProtection", protection == CAPTURE_SKIPPED
                        ? "excluded" : protection == CAPTURE_SECURE ? "secure" : "off");
                state.put("compatibilityWindow", allowCompatibilityWindow());
                state.put("privacyBackends", privacySessions.snapshot());
                state.put("rootManagerAvailable", rootManagerAvailable);
                state.put("kernelSuNextAvailable", kernelSuNextAvailable);
                state.put("status", statusText);
                state.put("screenCaptureBackend", screenCaptureBackend());
                state.put("imageStructure", structureRequested());
                state.put("structureSearchOnOpen", preferences.getBoolean(FloatingCard.STRUCTURE_SEARCH_ON_OPEN, false));
                state.put("audioCapability", audioCapabilitySnapshot());
                state.put("screenRootAccess", screenRootAccess.snapshot());
                state.put("projectionActive", ScreenCaptureService.isActive());
                state.put("projectionConsentPending", projectionConsentPending);
                state.put("projectionStatus", reportedProjectionStatus());
                state.put("projectionError", projectionError);
                LiveCaptions.Snapshot captions = ScreenCaptureService.CAPTIONS.snapshot();
                state.put("subtitleActive", captions.active);
                state.put("captionPreview", captions.preview);
                state.put("access", accessMode());
                state.put("webSearch", isWebSearchEnabled());
                state.put("deepSeekSearch", preferences.getBoolean("web_deepSeekSearch", true));
                state.put("magicContext", preferences.getBoolean("web_magicContext", false));
                state.put("reduceMotion", preferences.getBoolean("web_reduceMotion", false));
                OverlayEntrance.Mode entrance = OverlayEntrance.read(preferences);
                state.put("island", entrance.floating());
                state.put("overlayEntrance", entrance.id);
                state.put("entranceFallback", OverlayService.entranceFallback(ProbeActivity.this, entrance));
                state.put("notifications", getSystemService(NotificationManager.class).areNotificationsEnabled());
                state.put("background", getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName()));
                state.put("oemBackgroundFamily", OemBackgroundSettings.family());
                state.put("overlayAllowed", overlayAllowed);
                state.put("reviewingAccess", reviewingAccess);
                AnalysisStatus analysis = webAnalysisStatus;
                state.put("analysisRevision", analysis.revision);
                state.put("analysisPending", analysis.pending || OverlayService.analysisBusy());
                state.put("analysisFailed", analysis.failed);
                state.put("analysisIsText", analysis.textQuestion);
                state.put("analysisResult", analysis.result);
                state.put("analysisShareAvailable", analysis.shareResult != null);
                state.put("dshGoAvailable", AnalysisShare.hasDshGo(ProbeActivity.this));
                ScreenAnalysisDecision input = analysis.screenInput;
                state.put("analysisImageMode", input == null || input.source == null ? "" : input.source.key());
                if (input != null) {
                    state.put("analysisInputLabels", new JSONObject()
                            .put("zh-CN", screenInputLabels(input, Locale.SIMPLIFIED_CHINESE))
                            .put("en", screenInputLabels(input, Locale.ENGLISH)));
                }
                state.put("analysisPartial", analysis.partial);
                state.put("analysisRetryable", analysis.retryable);
                state.put("historyRevision", historyRevision());
                state.put("accountBalance", accountBalance);
                state.put("textZoom", preferences.getInt("webTextZoom", 100));
                JSONObject stats = new JSONObject();
                stats.put("blockCount", preferences.getInt("stat_blockCount", 0));
                stats.put("protectedMs", preferences.getLong("stat_protectedMs", 0L));
                stats.put("scanCount", preferences.getInt("stat_scanCount", 0));
                stats.put("lastScanAt", preferences.getLong("stat_lastScan", 0L));
                state.put("stats", stats);
                state.put("quality", preferences.getString("renderQuality", "medium"));
                JSONObject settings = new JSONObject();
                for (String key : new String[]{"bootStart", "hideIcon", "riskAlert",
                        "lowDisturb", "autoStart", "hideStatusInfo"}) {
                    settings.put(key, preferences.getBoolean("web_" + key, false));
                }
                settings.put("roundCorners", webStyleSetting("roundCorners"));
                settings.put("edgeHighlight", webStyleSetting("edgeHighlight"));
                state.put("settings", settings);
                return state.toString();
            } catch (Exception error) {
                return "{}";
            }
        }

        @JavascriptInterface
        public boolean setSetting(String key, boolean value) {
            if ("structureSearchOnOpen".equals(key)) {
                preferences.edit().putBoolean(FloatingCard.STRUCTURE_SEARCH_ON_OPEN, value).apply();
                return true;
            }
            if (!java.util.Arrays.asList("webSearch", "deepSeekSearch", "magicContext", "reduceMotion", "island",
                    "roundCorners", "edgeHighlight", "lowDisturb").contains(key)) {
                return false;
            }
            if ("island".equals(key)) return setOverlayEntrance(value ? "capsule" : "off");
            preferences.edit().putBoolean("web_" + key, value).apply();
            runOnUiThread(() -> applyWebSetting(key, value));
            return true;
        }

        @JavascriptInterface
        public boolean setOverlayEntrance(String mode) {
            OverlayEntrance.Mode selection = OverlayEntrance.Mode.parse(mode);
            if (selection == null) return false;
            runOnUiThread(() -> applyEntranceSelection(selection));
            return true;
        }

        @JavascriptInterface
        public void setMicrophoneFallback(boolean enabled) {
            runOnUiThread(() -> {
                preferences.edit().putBoolean(MICROPHONE_FALLBACK, enabled).apply();
                if (!enabled) {
                    dismissMicrophoneOffer();
                    if (microphoneCapture != null) cancelMediaWork(false);
                }
                pushState();
            });
        }

        @JavascriptInterface
        public void setScreenCaptureBackend(String backend) {
            if (SCREEN_PROJECTION.equals(backend) || SCREEN_ROOT.equals(backend)) {
                runOnUiThread(() -> changeScreenCaptureBackend(backend));
            }
        }

        @JavascriptInterface
        public void setImageStructure(boolean enabled) {
            runOnUiThread(() -> {
                preferences.edit().putBoolean(IMAGE_STRUCTURE, enabled).apply();
                Log.i(TAG, "Include page structure when analyzing images: " + enabled);
                pushState();
            });
        }

        @JavascriptInterface
        public void refreshScreenRootAccess() {
            runOnUiThread(() -> {
                if (activityResumed && SCREEN_ROOT.equals(screenCaptureBackend())) {
                    screenRootAccess.refresh();
                }
            });
        }

        @JavascriptInterface
        public void setScreenRootNotification(boolean enabled) {
            runOnUiThread(() -> {
                if (activityResumed && SCREEN_ROOT.equals(screenCaptureBackend())) {
                    screenRootAccess.setNotification(enabled);
                }
            });
        }

        @JavascriptInterface
        public boolean setConversationAccess(String access) {
            if (!java.util.Arrays.asList("web", "workspace", "full", "review").contains(access)) {
                return false;
            }
            runOnUiThread(() -> {
                if (access.equals(accessMode())) return;
                ScreenCaptureService.CAPTIONS.stop();
                OverlayService.cancelAnalysis();
                windowRetry = null;
                cancelMediaWork(true);
                cancelAccessReview();
                attachedDocument = null;
                // Keep the pending flag until Android returns, but discard that permission result.
                projectionConsentMode = null;
                preferences.edit().putString("conversationAccess", access).apply();
                if (ScreenCaptureService.isActive() || ScreenCaptureService.isTransitioning()) {
                    ScreenCaptureService.stop(ProbeActivity.this);
                    setProjectionStatus("stopped", "");
                } else {
                    pushState();
                }
            });
            return true;
        }

        @JavascriptInterface
        public void resetConversationAccess() {
            runOnUiThread(() -> {
                attachedDocument = null;
                cancelAccessReview();
                clearAnalysisRetry(true);
            });
            setConversationAccess(DEFAULT_ACCESS);
        }

        @JavascriptInterface
        public void openWorkspace() {
            runOnUiThread(ProbeActivity.this::openWorkspace);
        }

        @JavascriptInterface
        public void runMediaMode(String mode, String question) {
            final String input = question == null ? "" : question.trim();
            runOnUiThread(() -> launchMediaMode(mode, input));
        }

        @JavascriptInterface
        public void searchWeb(String query) {
            if (query != null && query.length() <= 2000) {
                runOnUiThread(() -> openWebSearch(query.trim()));
            }
        }

        @JavascriptInterface
        public void searchWithDeepSeek(String query) {
            if (query != null && !query.trim().isEmpty() && query.codePointCount(0, query.length()) <= 128) {
                runApiSearch(query.trim());
            }
        }

        @JavascriptInterface
        public String getSearchState() {
            return searchState.toString();
        }

        @JavascriptInterface
        public void cancelApiSearch() {
            cancelSearch();
        }

        @JavascriptInterface
        public void openSearchResult(int index) {
            List<String> links = searchLinks;
            if (isWebSearchEnabled() && index >= 0 && index < links.size()) {
                runOnUiThread(() -> openDeviceSettings(new Intent(Intent.ACTION_VIEW, Uri.parse(links.get(index)))));
            }
        }

        @JavascriptInterface
        public void openSystemSettings(String screen) {
            if ("oemStartup".equals(screen) || "oemBackground".equals(screen)) {
                runOnUiThread(() -> {
                    if (activityResumed && !OemBackgroundSettings.open(ProbeActivity.this, "oemStartup".equals(screen))) {
                        updateStatus(getString(R.string.oem_settings_unavailable));
                    }
                });
                return;
            }
            if ("rootManager".equals(screen)) {
                runOnUiThread(() -> openRootManager(MAGISK_PACKAGE, false));
                return;
            }
            if ("screenCaptureMagisk".equals(screen)) {
                runOnUiThread(() -> openRootManager(MAGISK_PACKAGE, true));
                return;
            }
            if ("screenCaptureKernelSuNext".equals(screen)) {
                runOnUiThread(() -> openRootManager(KERNEL_SU_NEXT_PACKAGE, true));
                return;
            }
            if ("shizuku".equals(screen)) {
                runOnUiThread(() -> {
                    Intent manager = getPackageManager().getLaunchIntentForPackage(SHIZUKU_MANAGER);
                    if (manager == null) {
                        updateStatus(getString(R.string.privacy_shizuku_required));
                    } else {
                        openDeviceSettings(manager);
                    }
                });
                return;
            }
            final Intent intent;
            switch (screen) {
                case "notifications":
                    intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
                    break;
                case "background":
                    intent = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
                    break;
                case "permissions":
                    intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()));
                    break;
                case "overlay":
                    intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()));
                    break;
                default:
                    return;
            }
            runOnUiThread(() -> openDeviceSettings(intent));
        }

        @JavascriptInterface
        public String getDiagnostics() {
            synchronized (diagnostics) {
                return diagnostics.toString();
            }
        }

        @JavascriptInterface
        public String getDiagnosticReport() {
            return diagnosticReport().toString();
        }

        @JavascriptInterface
        public void exportDiagnosticReport() {
            runOnUiThread(() -> chooseDiagnosticExport(false));
        }

        @JavascriptInterface
        public String getCrashReports() {
            try {
                return CrashReports.list(ProbeActivity.this).toString();
            } catch (JSONException failure) {
                return "[]";
            }
        }

        @JavascriptInterface
        public String getCrashReportText(String id) {
            try {
                return CrashReports.text(ProbeActivity.this, id);
            } catch (IOException failure) {
                return "";
            }
        }

        @JavascriptInterface
        public void exportDiagnosticBundle() {
            runOnUiThread(() -> chooseDiagnosticExport(true));
        }

        @JavascriptInterface
        public boolean clearCrashReports() {
            if ("choosing".equals(diagnosticExportStatus) || "writing".equals(diagnosticExportStatus)) return false;
            boolean cleared = CrashReports.clear(ProbeActivity.this);
            lastCrash = CrashReports.latest(ProbeActivity.this);
            pushState();
            return cleared;
        }

        @JavascriptInterface
        public void dismissCrashNotice() {
            runOnUiThread(ProbeActivity.this::acknowledgeCrashNotice);
        }

        @JavascriptInterface
        public String getAppUpdate() {
            return appUpdates.snapshot();
        }

        @JavascriptInterface
        public void checkAppUpdate() {
            runOnUiThread(() -> { if (activityResumed) appUpdates.check(); });
        }

        @JavascriptInterface
        public void downloadAppUpdate() {
            runOnUiThread(() -> { if (activityResumed) appUpdates.download(); });
        }

        @JavascriptInterface
        public void chooseAppUpdateFile() {
            runOnUiThread(() -> { if (activityResumed) appUpdates.chooseFile(); });
        }

        @JavascriptInterface
        public void installAppUpdate() {
            runOnUiThread(() -> { if (activityResumed) appUpdates.install(); });
        }

        @JavascriptInterface
        public void saveTheme(String theme) {
            boolean night = "night".equals(theme);
            preferences.edit().putInt("theme", night ? 1 : 0).apply();
            runOnUiThread(() -> applyShellTheme(night));
        }

        @JavascriptInterface
        public void setQuality(String quality) {
            preferences.edit().putString("renderQuality", quality).apply();
        }

        @JavascriptInterface
        public void setTextZoom(int zoom) {
            final int clamped = Math.max(80, Math.min(200, zoom));
            preferences.edit().putInt("webTextZoom", clamped).apply();
            runOnUiThread(() -> {
                if (webView != null) {
                    webView.getSettings().setTextZoom(clamped);
                }
            });
        }

        @JavascriptInterface
        public void openWindow() {
            runOnUiThread(() -> requestPrivacyWindow(false));
        }

        @JavascriptInterface
        public void openCompatibilityWindow() {
            runOnUiThread(ProbeActivity.this::requestCompatibilityWindow);
        }

        @JavascriptInterface
        public void selectPrivacyBackend(String backend) {
            PrivacyBackend.Kind selected = PrivacyBackend.Kind.fromId(backend);
            runOnUiThread(() -> switchPrivacyBackend(selected));
        }

        @JavascriptInterface
        public void refreshPrivacyBackends() {
            runOnUiThread(privacySessions::refresh);
        }

        @JavascriptInterface
        public void startWirelessPairing() {
            runOnUiThread(wirelessPairing::show);
        }

        @JavascriptInterface
        public void closeWindow() {
            runOnUiThread(ProbeActivity.this::closeOverlay);
        }

        @JavascriptInterface
        public void setCompatibilityWindow(boolean enabled) {
            runOnUiThread(() -> changeCompatibilityWindow(enabled));
        }

        @JavascriptInterface
        public void analyzeScreen() {
            runOnUiThread(ProbeActivity.this::analyzeScreen);
        }

        @JavascriptInterface
        public void analyzeQuestion(String question) {
            String input = question == null ? null : question.trim();
            runOnUiThread(() -> ProbeActivity.this.analyzeScreen(input, AnalysisHistory.Source.SCREEN));
        }

        @JavascriptInterface
        public void retryAnalysis() {
            runOnUiThread(() -> ProbeActivity.this.retryAnalysis(false));
        }

        @JavascriptInterface
        public void askTextQuestion(String question) {
            askWithContext(question, "");
        }

        @JavascriptInterface
        public void askWithContext(String question, String context) {
            submitTextQuestion(question, context, false);
        }

        @JavascriptInterface
        public void askStructureQuestion(String question, String context) {
            submitTextQuestion(question, context, true);
        }

        private void submitTextQuestion(String question, String context, boolean fromStructure) {
            String input = question == null ? "" : question.trim();
            String previous = context == null || !preferences.getBoolean("web_magicContext", false)
                    ? "" : TextBoundaries.prefix(context, 2400);
            runOnUiThread(() -> {
                if ("web".equals(accessMode())) {
                    if (!fromStructure) openWebSearch(input);
                } else if (fromStructure) {
                    ProbeActivity.this.askTextQuestion(input, previous);
                } else {
                    String attachment = attachedDocument;
                    if (!input.isEmpty() && canStartAnalysis()) {
                        attachedDocument = null;
                    }
                    ProbeActivity.this.askTextQuestion(input, attachment == null ? previous : attachment);
                }
            });
        }

        @JavascriptInterface
        public String getHistory(String query, int offset, int limit) {
            return getHistoryFiltered(query, offset, limit, "all");
        }

        @JavascriptInterface
        public String getHistoryFiltered(String query, int offset, int limit, String filter) {
            return getHistoryForApp(query, offset, limit, filter, "");
        }

        @JavascriptInterface
        public String getHistoryForApp(String query, int offset, int limit, String filter, String packageName) {
            try {
                return history.list(query, offset, limit, filter, packageName).toString();
            } catch (RuntimeException | JSONException error) {
                return localizedError(R.string.history_load_failed);
            }
        }

        @JavascriptInterface
        public String getHistoryApps() {
            try {
                return history.apps().toString();
            } catch (RuntimeException | JSONException error) {
                return localizedError(R.string.history_load_failed);
            }
        }

        @JavascriptInterface
        public String getHistoryItem(String id) {
            if (!validHistoryId(id)) {
                return "null";
            }
            try {
                return history.detail(id);
            } catch (RuntimeException | JSONException error) {
                return "null";
            }
        }

        @JavascriptInterface
        public void shareHistoryItem(String id, boolean direct, String language) {
            AnalysisShare.Result result = null;
            if (validHistoryId(id)) {
                try {
                    result = history.shareResult(id);
                } catch (RuntimeException unavailable) {
                    // The share flow reports an unavailable record.
                }
            }
            AnalysisShare.Result selected = result;
            runOnUiThread(() -> AnalysisShare.open(ProbeActivity.this, selected, direct, language));
        }

        @JavascriptInterface
        public void shareAnalysis(long revision, boolean direct, String language) {
            runOnUiThread(() -> {
                AnalysisStatus current = webAnalysisStatus;
                AnalysisShare.Result selected = current.revision == revision && !current.pending
                        ? current.shareResult : null;
                AnalysisShare.open(ProbeActivity.this, selected, direct, language);
            });
        }

        @JavascriptInterface
        public void copyHistoryAnswer(String answer) {
            if (answer != null && !answer.isEmpty()) {
                runOnUiThread(() -> {
                    if (UiTreeWindow.copyText(ProbeActivity.this, R.string.overlay_clipboard_label, answer)) {
                        Toast.makeText(ProbeActivity.this, R.string.overlay_copied, Toast.LENGTH_SHORT).show();
                    }
                });
            }
        }

        @JavascriptInterface
        public boolean deleteHistoryItem(String id) {
            if (!validHistoryId(id)) {
                return false;
            }
            try {
                boolean deleted = history.delete(id);
                if (deleted) {
                    runOnUiThread(ProbeActivity.this::pushState);
                }
                return deleted;
            } catch (RuntimeException error) {
                return false;
            }
        }

        @JavascriptInterface
        public String getTokenUsage() {
            try {
                return history.tokenUsage().toString();
            } catch (RuntimeException | JSONException error) {
                return localizedError(R.string.history_usage_failed);
            }
        }

        @JavascriptInterface
        public String getDetailedTokenUsage() {
            try {
                return history.detailedTokenUsage().toString();
            } catch (RuntimeException | JSONException error) {
                return localizedError(R.string.history_usage_failed);
            }
        }

        @JavascriptInterface
        public String getModelCatalog() {
            return catalog.toString();
        }

        @JavascriptInterface
        public void refreshModelCatalog(String endpoint, String key, boolean draft, boolean clearKey) {
            fetchModelCatalog(endpoint, key, draft, clearKey);
        }

        @JavascriptInterface
        public String selectCatalogModel(String selected) {
            JSONArray entries = catalog.optJSONArray("models");
            if (selected == null || entries == null || catalog.optBoolean("draft")) {
                return getString(R.string.catalog_stale);
            }
            try {
                for (int i = 0; i < entries.length(); i++) {
                    JSONObject entry = entries.optJSONObject(i);
                    if (entry == null || !selected.equals(entry.optString("id"))) {
                        continue;
                    }
                    AnalysisProvider.Profile saved = AnalysisProvider.load(ProbeActivity.this);
                    JSONArray modalities = entry.optJSONArray("inputModalities");
                    boolean image = modalities == null ? saved.imageInput : hasModality(modalities, "image");
                    boolean audio = modalities == null ? saved.audioInput : hasModality(modalities, "audio");
                    return saveAnalysisConfig(saved.endpoint, "", selected, image, audio, false);
                }
            } catch (IOException error) {
                return getString(R.string.model_config_read_failed);
            }
            return getString(R.string.catalog_reload);
        }

        @JavascriptInterface
        public void refreshAccountBalance() {
            runOnUiThread(ProbeActivity.this::refreshAccountBalance);
        }

        @JavascriptInterface
        public void toggleProjection() {
            runOnUiThread(ProbeActivity.this::toggleProjection);
        }

        @JavascriptInterface
        public void toggleSubtitles() {
            runOnUiThread(() -> launchMediaMode("captions", ""));
        }

        @JavascriptInterface
        public void openPermissionSettings() {
            runOnUiThread(() -> startActivity(new Intent(
                    android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    android.net.Uri.parse("package:" + getPackageName()))));
        }

        @JavascriptInterface
        public void showToast(String text) {
            runOnUiThread(() -> android.widget.Toast.makeText(
                    ProbeActivity.this, text, android.widget.Toast.LENGTH_SHORT).show());
        }

        @JavascriptInterface
        public void goBack() {
            runOnUiThread(() -> {
                if (webView != null) {
                    webView.evaluateJavascript(
                            "window.__seransShowPage&&window.__seransShowPage(0)", null);
                }
            });
        }

        @JavascriptInterface
        public String saveAnalysisConfig(String endpoint, String apiKey, String model,
                boolean imageInput, boolean audioInput, boolean clearKey) {
            try {
                AnalysisProvider.Profile current = AnalysisProvider.load(ProbeActivity.this);
                String address = endpoint == null ? "" : endpoint.trim();
                String draftEndpoint = address.isEmpty() ? current.endpoint : address;
                String enteredKey = apiKey == null ? "" : apiKey.trim();
                boolean sameOrigin = AnalysisProvider.sameEndpointOrigin(current.endpoint, draftEndpoint);
                if (clearKey && !enteredKey.isEmpty()) {
                    return getString(R.string.model_key_clear_prompt);
                }
                String nextKey = !clearKey && sameOrigin && enteredKey.isEmpty() ? current.apiKey : enteredKey;
                AnalysisProvider.Profile next = new AnalysisProvider.Profile(draftEndpoint,
                        model == null ? current.model : model, nextKey, current.prompt,
                        imageInput, audioInput, current.maxTokens);
                AnalysisProvider.validate(next);
                if (!sameOrigin && !current.apiKey.isEmpty() && !clearKey && enteredKey.isEmpty()) {
                    return getString(R.string.model_provider_changed);
                }
                boolean credentialsChanged = !current.endpoint.equals(next.endpoint) || !current.apiKey.equals(next.apiKey);
                synchronized (accountLock) {
                    AnalysisProvider.save(ProbeActivity.this, next);
                    if (credentialsChanged) {
                        accountRevision++;
                        accountBalance = accountState(false, null);
                        clearCatalog();
                    }
                }
                boolean changed = credentialsChanged
                        || !current.model.equals(next.model) || current.imageInput != next.imageInput
                        || current.audioInput != next.audioInput;
                runOnUiThread(() -> {
                    if (isDestroyed()) {
                        return;
                    }
                    if (changed) {
                        ScreenCaptureService.CAPTIONS.stop();
                        OverlayService.cancelAnalysis();
                        windowRetry = null;
                        cancelMediaWork(true);
                        cancelAccessReview();
                    }
                    modelImage = next.imageInput;
                    modelAudio = next.audioInput;
                    redrawOverlay();
                    updateStatus(getString(R.string.model_config_saved));
                });
                return "";
            } catch (IOException error) {
                String message = LocalizedFailure.message(ProbeActivity.this, error);
                return message == null || message.isEmpty() ? getString(R.string.model_config_save_failed) : message;
            }
        }

        /** 新增：读取当前配置（apiKey 只回是否已填，不回明文）。 */
        @JavascriptInterface
        public String getAnalysisConfig() {
            try {
                AnalysisProvider.Profile profile = AnalysisProvider.load(ProbeActivity.this);
                JSONObject json = new JSONObject();
                json.put("endpoint", profile.endpoint);
                json.put("model", profile.model);
                json.put("hasKey", !profile.apiKey.isEmpty());
                json.put("imageInput", profile.imageInput);
                json.put("audioInput", profile.audioInput);
                json.put("balanceSupported", DeepSeekAccount.supports(profile.endpoint));
                json.put("searchSupported", DeepSeekWebSearch.supports(profile.endpoint));
                return json.toString();
            } catch (Exception error) {
                return "{}";
            }
        }

        /** 新增：小窗配色与透明度（旧版外观页的能力）。 */
        @JavascriptInterface
        public void setOverlayStyle(int colorIndex, int opacity) {
            int color = clamp(colorIndex, 0, PALETTES.length - 1);
            int alpha = clamp(opacity, MIN_OPACITY, 100);
            preferences.edit().putInt("color", color).putInt("opacity", alpha).apply();
            runOnUiThread(() -> {
                paletteIndex = color;
                opacityPercent = alpha;
                redrawOverlay();
            });
        }

        @JavascriptInterface
        public void setRoundCorners(boolean value) {
            setSetting("roundCorners", value);
        }

        @JavascriptInterface
        public void setEdgeHighlight(boolean value) {
            setSetting("edgeHighlight", value);
        }

        @JavascriptInterface
        public String getOverlayStyle() {
            try {
                JSONObject json = new JSONObject();
                json.put("color", clamp(preferences.getInt("color", 0), 0, PALETTES.length - 1));
                json.put("opacity", clamp(preferences.getInt("opacity", 100), MIN_OPACITY, 100));
                json.put("roundCorners", webStyleSetting("roundCorners"));
                json.put("edgeHighlight", webStyleSetting("edgeHighlight"));
                return json.toString();
            } catch (Exception error) {
                return "{}";
            }
        }
    }

    private boolean webStyleSetting(String key) {
        return preferences.getBoolean("web_" + key, preferences.getBoolean(key, true));
    }

    private void applyWebSetting(String key, boolean value) {
        if ("lowDisturb".equals(key)) {
            opacityPercent = value ? 70 : 100;
            preferences.edit().putInt("opacity", opacityPercent).apply();
        } else if ("roundCorners".equals(key)) {
            roundCorners = value;
        } else if ("edgeHighlight".equals(key)) {
            edgeHighlight = value;
        } else if (("webSearch".equals(key) || "deepSeekSearch".equals(key)) && !value) {
            cancelSearch();
        }
        redrawOverlay();
    }

    private void applyEntranceSelection(OverlayEntrance.Mode selection) {
        OverlayEntrance.write(preferences, selection);
        OverlayService.retryEntrance();
        OverlayService.refreshEntrance(this, activityResumed);
        if (activityResumed && selection.floating() && !Settings.canDrawOverlays(this)) {
            openDeviceSettings(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } else if (activityResumed && selection == OverlayEntrance.Mode.NOTIFICATION
                && !OverlayService.canNotify(this)) {
            openDeviceSettings(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
        }
        pushState();
    }

    private void pushState() {
        OverlayService.refreshEntranceStatus();
        WebView view = webView;
        if (view == null) {
            return;
        }
        view.post(() -> {
            if (webView == view) {
                view.evaluateJavascript("window.__seransRefreshStats&&window.__seransRefreshStats()", null);
            }
        });
    }

}
