package local.seransate;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.Image;
import android.media.ImageReader;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.WindowManager;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

public final class ScreenCaptureService extends Service {
    private static final String START = "local.seransate.START_SCREEN_CAPTURE";
    private static final String STOP = "local.seransate.STOP_SCREEN_CAPTURE";
    private static final String REQUEST_ID = "projectionRequestId";
    private static final String RESULT_CODE = "consentResultCode";
    private static final String RESULT_DATA = "consentData";
    private static final String CHANNEL_ID = "screen_analysis_session";
    private static final int NOTIFICATION_ID = 771;
    static final int MAX_IMAGE_EDGE = 1600;
    // HyperOS may return near-black RGBA pixels instead of zero for protected layers.
    private static final int PROJECTION_BLACK_CHANNEL_LIMIT = 16;
    private static final long CAPTURE_TIMEOUT_MS = 5000;
    private static final int AUDIO_SAMPLE_RATE = 16000;
    private static final int AUDIO_CHANNELS = 1;
    private static final int AUDIO_BITS_PER_SAMPLE = 16;
    private static final int AUDIO_BYTES_PER_SAMPLE = AUDIO_BITS_PER_SAMPLE / 8;
    private static final int AUDIO_BYTE_RATE = AUDIO_SAMPLE_RATE * AUDIO_CHANNELS * AUDIO_BYTES_PER_SAMPLE;
    private static final int AUDIO_BLOCK_ALIGN = AUDIO_CHANNELS * AUDIO_BYTES_PER_SAMPLE;
    private static final int AUDIO_BUFFER_FACTOR = 4;
    private static final int AUDIO_MIN_SECONDS = 3;
    private static final int AUDIO_MAX_SECONDS = 20;
    private static final long AUDIO_READ_GRACE_MS = 1500;
    private static final String TAG = "ScreenAudioCapture";
    static final String OBSCURED_FRAME = "capture_obscured";
    private static final int SUBTITLE_MIN_SECONDS = 2;
    private static final int SUBTITLE_MAX_SECONDS = 10;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    static final LiveCaptions CAPTIONS = new LiveCaptions();
    private static final ProjectionRequestGate REQUESTS = new ProjectionRequestGate();
    private static final CopyOnWriteArrayList<Runnable> STATE_LISTENERS = new CopyOnWriteArrayList<>();

    private static volatile ScreenCaptureService activeInstance;
    private static volatile String lastError;

    private HandlerThread workerThread;
    private Handler worker;
    private volatile boolean destroyed;
    private volatile boolean sessionActive;
    private volatile boolean ending;
    private int analysisHolds;
    private boolean projectionStopped;
    private MediaProjection projection;
    private long requestId;
    private MediaProjection.Callback projectionCallback;
    private VirtualDisplay display;
    private ImageReader reader;
    private CaptureCallback pending;
    private int displayWidth;
    private int displayHeight;
    private int density;
    private final Runnable captureTimeout = () -> failPending(getString(R.string.capture_timeout));
    private final Object audioLock = new Object();
    private volatile AudioRecord audioRecord;
    private volatile boolean audioStopRequested;
    private AudioCallback audioCallback;
    // 占用与检查必须在同一把锁里完成，否则两路调用会同时通过“未在录制”的判断。
    private boolean audioCapturing;
    // 分段录制的会话标识：停止后主线程上仍在排队的旧分段靠它作废，不再回调。
    private volatile Object subtitleSession;
    private volatile boolean subtitleStopped;
    private volatile SubtitleCallback subtitleCallback;
    private volatile AudioRecord subtitleRecord;

    public interface CaptureCallback {
        void onCaptured(byte[] jpeg);
        void onError(String message);
    }

    enum AudioSource { PLAYBACK, MICROPHONE }

    enum AudioFailure { NO_SIGNAL, RECORDER, PERMISSION, PROJECTION, BUSY, CANCELLED }

    interface AudioCallback {
        void onCaptured(byte[] wav);
        void onError(AudioFailure failure, String message);
    }

    public interface SubtitleCallback {
        void onChunk(byte[] wav);
        void onError(String message);
    }

    public static void start(Context context, int consentResultCode, Intent consentData) {
        if (consentResultCode != Activity.RESULT_OK || consentData == null) {
            throw new IllegalArgumentException("Screen capture consent was not granted");
        }
        long id = REQUESTS.reserve();
        if (id == 0) throw new IllegalStateException("Screen capture start or stop is already in progress");
        lastError = null;
        Intent intent = new Intent(context, ScreenCaptureService.class).setAction(START)
                .putExtra(REQUEST_ID, id)
                .putExtra(RESULT_CODE, consentResultCode)
                .putExtra(RESULT_DATA, consentData);
        try {
            if (context.startForegroundService(intent) == null) {
                throw new IllegalStateException("Screen capture service could not be started");
            }
        } catch (RuntimeException error) {
            REQUESTS.discardUnclaimed(id);
            throw error;
        }
    }

    public static void stop(Context context) {
        long id = REQUESTS.beginStop();
        if (id == 0) return;
        ScreenCaptureService service = activeInstance;
        if (service != null && service.requestId == id) {
            service.ending = true;
            service.sessionActive = false;
        }
        try {
            context.stopService(new Intent(context, ScreenCaptureService.class));
        } finally {
            // A delivery cancelled before onStartCommand may never get an onDestroy callback.
            REQUESTS.discardUnclaimed(id);
        }
    }

    public static boolean isActive() {
        ScreenCaptureService service = activeInstance;
        return service != null && service.sessionActive && !service.destroyed;
    }

    static ProjectionRequestGate.Phase phase() {
        return REQUESTS.phase();
    }

    static boolean isTransitioning() {
        return REQUESTS.isTransitioning();
    }

    public static void cancelPendingCapture() {
        ScreenCaptureService service = activeInstance;
        if (service != null) {
            service.worker.post(() -> service.failPending(service.getString(R.string.capture_cancelled)));
            service.abortAudioCapture();
        }
    }

    public static String getLastError() {
        return lastError;
    }

    static AnalysisHold holdForAnalysis() {
        ScreenCaptureService service = activeInstance;
        if (service == null) return null;
        synchronized (service.audioLock) {
            if (!service.sessionActive || service.ending) return null;
            service.analysisHolds++;
        }
        return new AnalysisHold(service);
    }

    static final class AnalysisHold implements AutoCloseable {
        private ScreenCaptureService owner;

        AnalysisHold(ScreenCaptureService owner) {
            this.owner = owner;
        }

        @Override
        public synchronized void close() {
            ScreenCaptureService service = owner;
            if (service == null) return;
            owner = null;
            synchronized (service.audioLock) {
                service.analysisHolds--;
            }
        }
    }

    public static void addStateListener(Runnable listener) {
        STATE_LISTENERS.addIfAbsent(listener);
    }

    public static void removeStateListener(Runnable listener) {
        STATE_LISTENERS.remove(listener);
    }

    public static void capture(Context context, CaptureCallback callback) {
        if (callback == null) {
            return;
        }
        ScreenCaptureService service = activeInstance;
        Handler handler = service == null ? null : service.worker;
        if (handler == null || !handler.post(() -> service.requestFrame(callback))) {
            postError(callback, context.getString(R.string.capture_not_active));
        }
    }

    static void captureAudio(Context context, int seconds, AudioSource source,
            BooleanSupplier captureAllowed, AudioCallback callback) {
        ScreenCaptureService service = activeInstance;
        Handler handler = service == null ? null : service.worker;
        if (handler == null || !handler.post(() -> service.beginAudioCapture(seconds, source, captureAllowed, callback))) {
            postAudioError(callback, AudioFailure.PROJECTION, context.getString(R.string.capture_audio_no_projection));
        }
    }

    public static void startSubtitles(Context context, int chunkSeconds, SubtitleCallback callback) {
        if (callback == null) {
            return;
        }
        ScreenCaptureService service = activeInstance;
        Handler handler = service == null ? null : service.worker;
        if (service == null || handler == null) {
            postSubtitleError(callback, context.getString(R.string.capture_audio_no_projection));
            return;
        }
        // 在这里同步占位：连点两次时第二次立刻失败，而不是等 worker 排到时才发现已在录。
        Object token = service.claimSubtitles(callback);
        if (token == null) {
            int message = service.destroyed ? R.string.capture_audio_no_projection : R.string.capture_audio_busy;
            postSubtitleError(callback, context.getString(message));
            return;
        }
        if (!handler.post(() -> service.startSubtitleRecording(token, chunkSeconds))) {
            service.abandonSubtitles(token);
            postSubtitleError(callback, context.getString(R.string.capture_audio_no_projection));
        }
    }

    public static void stopSubtitles() {
        ScreenCaptureService service = activeInstance;
        AudioRecord record = service == null ? null : service.endSubtitles();
        if (record != null) {
            // 阻塞中的 read() 只有 stop() 能唤醒，否则线程要等到下一段音频才退出。
            stopAudioRecord(record);
        }
    }

    public static boolean isSubtitlesActive() {
        ScreenCaptureService service = activeInstance;
        return service != null && service.subtitleSession != null && !service.subtitleStopped;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        workerThread = new HandlerThread("ScreenAnalysisCapture");
        workerThread.start();
        worker = new Handler(workerThread.getLooper());
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (!START.equals(action)) {
            if (STOP.equals(action) && intent.getLongExtra(REQUEST_ID, 0) != requestId) {
                if (requestId == 0) stopSelf(startId);
                return START_NOT_STICKY;
            }
            REQUESTS.beginStop(requestId);
            ending = true;
            sessionActive = false;
            if (requestId == 0) stopSelf(startId);
            else stopSelf();
            return START_NOT_STICKY;
        }

        if (requestId != 0) return START_NOT_STICKY;
        long id = intent.getLongExtra(REQUEST_ID, 0);
        boolean claimed = REQUESTS.claim(id);
        if (claimed) requestId = id;
        // 前台通知必须在本回调内尽快挂上，否则 startForegroundService 会超时。
        try {
            startForeground(NOTIFICATION_ID, buildNotification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } catch (RuntimeException exception) {
            if (claimed) {
                REQUESTS.beginStop(id);
                publishInactive(getString(R.string.capture_start_failed));
            }
            stopSelf(startId);
            return START_NOT_STICKY;
        }

        if (!claimed) {
            // Android can deliver an old foreground start after its request was revoked.
            stopSelf(startId);
            return START_NOT_STICKY;
        }

        int result = intent.getIntExtra(RESULT_CODE, Activity.RESULT_CANCELED);
        Intent consent = Build.VERSION.SDK_INT >= 33
                ? intent.getParcelableExtra(RESULT_DATA, Intent.class)
                : intent.getParcelableExtra(RESULT_DATA);
        if (!worker.post(() -> startProjection(result, consent))) {
            REQUESTS.beginStop(id);
            publishInactive(getString(R.string.capture_start_failed));
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        if (Build.VERSION.SDK_INT >= 34) {
            // Android 14 起由 onCapturedContentResize 上报真实捕获尺寸，这里不再重复重设。
            return;
        }
        Rect bounds = currentBounds();
        if (bounds == null) {
            return;
        }
        int width = bounds.width();
        int height = bounds.height();
        worker.post(() -> resizeProjection(width, height));
    }

    @Override
    public void onDestroy() {
        REQUESTS.beginStop(requestId);
        destroyed = true;
        ending = true;
        sessionActive = false;
        publishInactive(null);
        final HandlerThread thread = workerThread;
        Handler handler = worker;
        Runnable cleanup = () -> {
            try {
                releaseProjection();
            } finally {
                if (thread != null) thread.quitSafely();
                MAIN.post(() -> {
                    if (REQUESTS.finishCleanup(requestId)) notifyStateChanged();
                });
            }
        };
        if (handler == null || !handler.post(cleanup)) {
            cleanup.run();
        }
        super.onDestroy();
    }

    private void startProjection(int result, Intent consent) {
        if (!canStartProjection()) return;
        releaseProjection();
        if (!canStartProjection()) return;
        try {
            MediaProjection next = getSystemService(MediaProjectionManager.class).getMediaProjection(result, consent);
            if (next == null) {
                throw new IllegalStateException("Missing screen projection");
            }
            projection = next;
            projectionStopped = false;
            if (!canStartProjection()) {
                releaseProjection();
                return;
            }
            projectionCallback = new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    if (projection != next) {
                        return;
                    }
                    projectionStopped = true;
                    endProjection(ending ? null : "preempted");
                }

                @Override
                public void onCapturedContentResize(int width, int height) {
                    if (projection == next) {
                        resizeProjection(width, height);
                    }
                }
            };
            projection.registerCallback(projectionCallback, worker);

            Rect bounds = currentBounds();
            if (bounds == null) {
                throw new IllegalStateException("Missing display bounds");
            }
            displayWidth = bounds.width();
            displayHeight = bounds.height();
            density = getResources().getConfiguration().densityDpi;
            display = projection.createVirtualDisplay(getString(R.string.capture_channel_name), displayWidth, displayHeight,
                    density, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, null, null, worker);
            if (display == null) {
                throw new IllegalStateException("Missing virtual display");
            }
            if (!canStartProjection()) {
                releaseProjection();
                return;
            }
            sessionActive = true;
            MAIN.post(() -> {
                if (!destroyed && !ending && sessionActive && REQUESTS.activate(requestId)) {
                    activeInstance = this;
                    lastError = null;
                    notifyStateChanged();
                }
            });
        } catch (RuntimeException exception) {
            endProjection(canStartProjection() ? getString(R.string.capture_enable_failed) : null);
        }
    }

    private boolean canStartProjection() {
        return !destroyed && !ending && REQUESTS.isStarting(requestId);
    }

    private void endProjection(String error) {
        REQUESTS.beginStop(requestId);
        ending = true;
        sessionActive = false;
        releaseProjection();
        MAIN.post(() -> {
            if (destroyed) {
                return;
            }
            publishInactive(error);
            // 用无参 stopSelf：重复 START 会刷新 startId，带 startId 会停不掉。
            stopSelf();
        });
    }

    private void publishInactive(String error) {
        if (activeInstance == this) {
            CAPTIONS.stop();
            activeInstance = null;
            sessionActive = false;
            lastError = error;
            notifyStateChanged();
        } else if (activeInstance == null && error != null) {
            lastError = error;
            notifyStateChanged();
        }
    }

    private static void notifyStateChanged() {
        for (Runnable listener : STATE_LISTENERS) {
            listener.run();
        }
    }

    private void resizeProjection(int width, int height) {
        if (destroyed || display == null || width <= 0 || height <= 0) {
            return;
        }
        int nextDensity = getResources().getConfiguration().densityDpi;
        if (width == displayWidth && height == displayHeight && nextDensity == density) {
            return;
        }
        // 尺寸变化后旧 reader 的缓冲区已不匹配，等待中的请求必须明确失败，不能静默丢掉。
        failPending(getString(R.string.capture_size_changed));
        closeReader();
        try {
            display.resize(width, height, nextDensity);
        } catch (RuntimeException exception) {
            return;
        }
        displayWidth = width;
        displayHeight = height;
        density = nextDensity;
    }

    private void requestFrame(CaptureCallback callback) {
        if (destroyed || !sessionActive || display == null) {
            postError(callback, getString(R.string.capture_not_active));
            return;
        }
        String busy = audioBusyMessage();
        if (busy != null) {
            postError(callback, busy);
            return;
        }
        if (pending != null) {
            postError(callback, getString(R.string.capture_frame_busy));
            return;
        }
        pending = callback;
        try {
            attachReader();
        } catch (RuntimeException exception) {
            failPending(getString(R.string.capture_frame_unavailable));
            return;
        }
        if (!worker.postDelayed(captureTimeout, CAPTURE_TIMEOUT_MS)) {
            failPending(getString(R.string.capture_frame_unavailable));
        }
    }

    private void attachReader() {
        closeReader();
        reader = ImageReader.newInstance(displayWidth, displayHeight, PixelFormat.RGBA_8888, 2);
        reader.setOnImageAvailableListener(this::onFrameAvailable, worker);
        display.setSurface(reader.getSurface());
    }

    private void onFrameAvailable(ImageReader source) {
        if (source != reader || pending == null) {
            return;
        }

        byte[] jpeg;
        try (Image frame = source.acquireLatestImage()) {
            if (frame == null) {
                return;
            }
            jpeg = toJpeg(frame);
        } catch (RuntimeException exception) {
            failPending(getString(R.string.capture_frame_unreadable));
            return;
        }
        if (jpeg == null) {
            failPending(OBSCURED_FRAME);
            return;
        }
        CaptureCallback callback = takePending();
        if (callback == null) {
            return;
        }
        MAIN.post(() -> {
            if (activeInstance == this && sessionActive && !destroyed) {
                callback.onCaptured(jpeg);
            } else {
                callback.onError(getString(R.string.capture_not_active));
            }
        });
    }

    private static byte[] toJpeg(Image frame) {
        Image.Plane plane = frame.getPlanes()[0];
        int width = frame.getWidth();
        int height = frame.getHeight();
        int rowStride = plane.getRowStride();
        int pixelStride = plane.getPixelStride();
        if (pixelStride < Integer.BYTES) {
            throw new IllegalArgumentException("Invalid RGBA pixel stride");
        }
        ByteBuffer pixels = plane.getBuffer().order(ByteOrder.BIG_ENDIAN);
        int origin = pixels.position();
        float scale = Math.min(1f, MAX_IMAGE_EDGE / (float) Math.max(width, height));
        int outputWidth = Math.max(1, Math.round(width * scale));
        int outputHeight = Math.max(1, Math.round(height * scale));
        int[] colors = new int[outputWidth * outputHeight];
        for (int y = 0; y < outputHeight; y++) {
            int row = origin + y * height / outputHeight * rowStride;
            for (int x = 0; x < outputWidth; x++) {
                int rgba = pixels.getInt(row + x * width / outputWidth * pixelStride);
                colors[y * outputWidth + x] = 0xff000000 | (rgba >>> 8);
            }
        }
        if (CaptureFrameVisibility.mostlyBlack(colors, PROJECTION_BLACK_CHANNEL_LIMIT)) {
            return null;
        }
        Bitmap bitmap = Bitmap.createBitmap(colors, outputWidth, outputHeight, Bitmap.Config.ARGB_8888);
        try {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 85, output)) {
                throw new IllegalStateException("JPEG encoding failed");
            }
            return output.toByteArray();
        } finally {
            bitmap.recycle();
        }
    }

    private CaptureCallback takePending() {
        CaptureCallback callback = pending;
        pending = null;
        worker.removeCallbacks(captureTimeout);
        closeReader();
        return callback;
    }

    private void failPending(String message) {
        CaptureCallback callback = takePending();
        if (callback != null) {
            postError(callback, message);
        }
    }

    private static void postError(CaptureCallback callback, String message) {
        MAIN.post(() -> callback.onError(message));
    }

    private void closeReader() {
        ImageReader current = reader;
        reader = null;
        if (current == null) {
            return;
        }
        try {
            current.setOnImageAvailableListener(null, null);
        } catch (RuntimeException ignored) {
            // Listener removal is best effort.
        }
        if (display != null) {
            try {
                display.setSurface(null);
            } catch (RuntimeException ignored) {
                // Projection might already have ended.
            }
        }
        try {
            current.close();
        } catch (RuntimeException ignored) {
            // Closing an already released reader is harmless.
        }
    }

    private void releaseProjection() {
        abortAudioCapture();
        // 授权被撤销时字幕流必须自己结束；Service 销毁属于调用方主动收尾，不再回调。
        abortSubtitleCapture(destroyed ? null : getString(R.string.capture_audio_stopped));
        failPending(getString(R.string.capture_not_active));
        closeReader();
        VirtualDisplay endingDisplay = display;
        display = null;
        if (endingDisplay != null) {
            try {
                endingDisplay.release();
            } catch (RuntimeException ignored) {
                // Display might already have been released with the projection.
            }
        }
        MediaProjection endingProjection = projection;
        MediaProjection.Callback callback = projectionCallback;
        boolean alreadyStopped = projectionStopped;
        projection = null;
        projectionCallback = null;
        projectionStopped = false;
        if (endingProjection != null) {
            if (callback != null) {
                try {
                    endingProjection.unregisterCallback(callback);
                } catch (RuntimeException ignored) {
                    // Projection might already be gone.
                }
            }
            if (!alreadyStopped) {
                try {
                    endingProjection.stop();
                } catch (RuntimeException ignored) {
                    // The system may have stopped it first.
                }
            }
        }
    }

    private Rect currentBounds() {
        WindowManager manager = getSystemService(WindowManager.class);
        return manager == null ? null : manager.getMaximumWindowMetrics().getBounds();
    }

    private void beginAudioCapture(int seconds, AudioSource source, BooleanSupplier captureAllowed,
            AudioCallback callback) {
        if (!captureAllowed.getAsBoolean()) {
            postAudioError(callback, AudioFailure.CANCELLED, getString(R.string.analysis_cancelled));
            return;
        }
        if (!canUseAudioSession() || projection == null) {
            postAudioError(callback, AudioFailure.PROJECTION, getString(R.string.capture_audio_no_projection));
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            postAudioError(callback, AudioFailure.PERMISSION, getString(source == AudioSource.MICROPHONE
                    ? R.string.capture_microphone_permission : R.string.capture_audio_no_permission));
            return;
        }
        if (pending != null) {
            postAudioError(callback, AudioFailure.BUSY, getString(R.string.capture_screen_busy));
            return;
        }
        final MediaProjection authorizedProjection = projection;
        final int duration = Math.max(AUDIO_MIN_SECONDS, Math.min(AUDIO_MAX_SECONDS, seconds));
        String busy = null;
        synchronized (audioLock) {
            if (audioCapturing) {
                busy = getString(R.string.capture_audio_busy);
            } else if (subtitleSession != null) {
                // Wait for the subtitle reader to finish releasing its recorder.
                busy = getString(subtitleStopped ? R.string.capture_audio_busy : R.string.capture_subtitle_running);
            } else {
                audioCapturing = true;
                audioCallback = callback;
                audioStopRequested = false;
            }
        }
        if (busy != null) {
            postAudioError(callback, AudioFailure.BUSY, busy);
            return;
        }
        // Keep the frame worker available during audio capture.
        Thread thread = new Thread(() -> recordAudio(authorizedProjection, duration, source, captureAllowed),
                "ScreenAudioCapture");
        try {
            thread.start();
        } catch (RuntimeException exception) {
            Log.w(TAG, "Cannot start audio capture thread", exception);
            finishAudioCapture(null, AudioFailure.RECORDER, source, captureAllowed);
        }
    }

    private void recordAudio(MediaProjection authorizedProjection, int seconds, AudioSource source,
            BooleanSupplier captureAllowed) {
        AudioRecord record = null;
        byte[] wav = null;
        AudioFailure failure = null;
        int total = 0;
        long limit = 0;
        Runnable deadline = null;
        final int targetBytes = AUDIO_BYTE_RATE * seconds;
        final boolean microphone = source == AudioSource.MICROPHONE;
        try {
            if (!canContinueAudio(captureAllowed)) {
                failure = AudioFailure.CANCELLED;
                return;
            }
            int bufferSize = playbackBufferSize();
            record = createRecorder(authorizedProjection, bufferSize, source);
            synchronized (audioLock) {
                // Coordinate the last eligibility check and start with abortAudioCapture.
                if (!canContinueAudio(captureAllowed)) {
                    failure = AudioFailure.CANCELLED;
                    return;
                }
                audioRecord = record;
                record.startRecording();
            }
            if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                throw new IllegalStateException("AudioRecord did not start");
            }
            final AudioRecord started = record;
            long window = seconds * 1000L + (microphone ? 0 : AUDIO_READ_GRACE_MS);
            limit = SystemClock.elapsedRealtime() + window;
            // A playback recorder can remain blocked when nothing matches its capture configuration.
            deadline = () -> stopAudioRecord(started);
            MAIN.postDelayed(deadline, window);
            ByteArrayOutputStream pcm = new ByteArrayOutputStream(targetBytes);
            byte[] chunk = new byte[bufferSize];
            while (canContinueAudio(captureAllowed) && total < targetBytes && SystemClock.elapsedRealtime() < limit) {
                int read = record.read(chunk, 0, Math.min(chunk.length, targetBytes - total));
                if (read > 0) {
                    pcm.write(chunk, 0, read);
                    total += read;
                } else if (!canContinueAudio(captureAllowed) || SystemClock.elapsedRealtime() >= limit) {
                    // stop() may interrupt read() after a timeout.
                    break;
                } else if (read < 0) {
                    throw new IllegalStateException("AudioRecord read failed with " + read);
                } else {
                    SystemClock.sleep(5);
                }
            }
            if (!canContinueAudio(captureAllowed)) {
                failure = AudioFailure.CANCELLED;
            } else {
                byte[] samples = pcm.toByteArray();
                if (hasAudio(samples)) wav = toWav(samples);
                else failure = AudioFailure.NO_SIGNAL;
            }
        } catch (SecurityException exception) {
            Log.w(TAG, "Audio capture permission lost", exception);
            failure = AudioFailure.PERMISSION;
        } catch (RuntimeException exception) {
            if (!canContinueAudio(captureAllowed)) {
                failure = AudioFailure.CANCELLED;
            } else if (total == 0 && limit > 0 && SystemClock.elapsedRealtime() >= limit) {
                failure = AudioFailure.NO_SIGNAL;
            } else {
                Log.w(TAG, "Audio capture failed", exception);
                failure = AudioFailure.RECORDER;
            }
        } finally {
            if (deadline != null) MAIN.removeCallbacks(deadline);
            releaseAudioRecord(record);
            finishAudioCapture(wav, failure, source, captureAllowed);
        }
    }

    private boolean canUseAudioSession() {
        return activeInstance == this && sessionActive && !destroyed && !ending;
    }

    private boolean canContinueAudio(BooleanSupplier captureAllowed) {
        return !audioStopRequested && canUseAudioSession() && captureAllowed.getAsBoolean();
    }

    private static int playbackBufferSize() {
        int minimum = AudioRecord.getMinBufferSize(AUDIO_SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT);
        if (minimum <= 0) {
            throw new IllegalStateException("Invalid audio buffer size " + minimum);
        }
        return minimum * AUDIO_BUFFER_FACTOR;
    }

    private static AudioRecord createRecorder(MediaProjection projection, int bufferSize, AudioSource source) {
        AudioFormat format = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(AUDIO_SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build();
        AudioRecord.Builder builder = new AudioRecord.Builder().setAudioFormat(format)
                .setBufferSizeInBytes(bufferSize);
        if (source == AudioSource.MICROPHONE) {
            builder.setAudioSource(MediaRecorder.AudioSource.MIC);
        } else {
            AudioPlaybackCaptureConfiguration playback = new AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build();
            builder.setAudioPlaybackCaptureConfig(playback);
        }
        AudioRecord record = builder.build();
        if (record.getState() != AudioRecord.STATE_INITIALIZED) {
            releaseAudioRecord(record);
            throw new IllegalStateException("AudioRecord is not initialized");
        }
        return record;
    }

    private static void stopAudioRecord(AudioRecord record) {
        try {
            record.stop();
        } catch (RuntimeException ignored) {
            // 录制线程可能已经自行结束，这里只需要把阻塞中的 read() 唤醒。
        }
    }

    private static void releaseAudioRecord(AudioRecord record) {
        if (record == null) {
            return;
        }
        stopAudioRecord(record);
        try {
            record.release();
        } catch (RuntimeException exception) {
            Log.w(TAG, "Cannot release AudioRecord", exception);
        }
    }

    private void abortAudioCapture() {
        AudioRecord record;
        synchronized (audioLock) {
            if (!audioCapturing) {
                return;
            }
            audioStopRequested = true;
            record = audioRecord;
        }
        if (record != null) {
            stopAudioRecord(record);
        }
    }

    private void finishAudioCapture(byte[] wav, AudioFailure failure, AudioSource source,
            BooleanSupplier captureAllowed) {
        AudioCallback callback;
        final AudioFailure result;
        synchronized (audioLock) {
            result = canContinueAudio(captureAllowed) ? failure : AudioFailure.CANCELLED;
            audioCapturing = false;
            audioRecord = null;
            audioStopRequested = false;
            callback = audioCallback;
            audioCallback = null;
        }
        if (callback == null) return;
        MAIN.post(() -> {
            if (!captureAllowed.getAsBoolean()) {
                callback.onError(AudioFailure.CANCELLED, getString(R.string.analysis_cancelled));
            } else if (!canUseAudioSession()) {
                callback.onError(AudioFailure.CANCELLED, getString(R.string.capture_audio_stopped));
            } else if (result == null) {
                callback.onCaptured(wav);
            } else {
                callback.onError(result, getString(audioFailureMessage(result, source)));
            }
        });
    }

    private static int audioFailureMessage(AudioFailure failure, AudioSource source) {
        boolean microphone = source == AudioSource.MICROPHONE;
        switch (failure) {
            case NO_SIGNAL: return microphone ? R.string.capture_microphone_no_sound : R.string.capture_audio_no_sound;
            case RECORDER: return microphone ? R.string.capture_microphone_failed : R.string.capture_audio_failed;
            case PERMISSION: return microphone ? R.string.capture_microphone_permission : R.string.capture_audio_no_permission;
            case CANCELLED: return R.string.analysis_cancelled;
            default: throw new IllegalArgumentException("Unexpected recording failure " + failure);
        }
    }

    private static void postAudioError(AudioCallback callback, AudioFailure failure, String message) {
        MAIN.post(() -> callback.onError(failure, message));
    }

    private static void postSubtitleError(SubtitleCallback callback, String message) {
        MAIN.post(() -> callback.onError(message));
    }

    private String audioBusyMessage() {
        synchronized (audioLock) {
            if (subtitleSession != null && !subtitleStopped) {
                return getString(R.string.capture_subtitle_running);
            }
            if (audioCapturing) {
                return getString(R.string.capture_audio_busy);
            }
            return null;
        }
    }

    private Object claimSubtitles(SubtitleCallback callback) {
        Object token = new Object();
        synchronized (audioLock) {
            if (destroyed || ending || !sessionActive || subtitleSession != null || audioCapturing) {
                return null;
            }
            subtitleSession = token;
            subtitleCallback = callback;
            subtitleStopped = false;
            subtitleRecord = null;
        }
        return token;
    }

    private void abandonSubtitles(Object token) {
        synchronized (audioLock) {
            if (subtitleSession != token) {
                return;
            }
            subtitleSession = null;
            subtitleCallback = null;
            subtitleStopped = false;
            subtitleRecord = null;
        }
    }

    private AudioRecord endSubtitles() {
        synchronized (audioLock) {
            if (subtitleSession == null || subtitleStopped) {
                return null;
            }
            // 先作废会话：主线程上已排队的旧分段回调会自行丢弃，谁也不该在停止后再响。
            subtitleStopped = true;
            subtitleCallback = null;
            return subtitleRecord;
        }
    }

    private void startSubtitleRecording(Object token, int chunkSeconds) {
        if (subtitleStopped) {
            abandonSubtitles(token);
            return;
        }
        if (destroyed) {
            abandonSubtitles(token);
            return;
        }
        if (!sessionActive || projection == null) {
            finishSubtitleSession(token, getString(R.string.capture_audio_no_projection));
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            finishSubtitleSession(token, getString(R.string.capture_audio_no_permission));
            return;
        }
        if (pending != null) {
            finishSubtitleSession(token, getString(R.string.capture_screen_busy));
            return;
        }
        final MediaProjection source = projection;
        final int seconds = Math.max(SUBTITLE_MIN_SECONDS, Math.min(SUBTITLE_MAX_SECONDS, chunkSeconds));
        // 持续录制不能占用截帧的 worker，否则截屏请求会被一段段音频一直顶在后面。
        Thread thread = new Thread(() -> recordSubtitles(token, source, seconds), "ScreenSubtitleCapture");
        try {
            thread.start();
        } catch (RuntimeException exception) {
            Log.w(TAG, "Cannot start subtitle capture thread", exception);
            finishSubtitleSession(token, getString(R.string.capture_audio_failed));
        }
    }

    private void recordSubtitles(Object token, MediaProjection source, int seconds) {
        AudioRecord record = null;
        String error = null;
        final int chunkBytes = AUDIO_BYTE_RATE * seconds;
        try {
            int bufferSize = playbackBufferSize();
            record = createRecorder(source, bufferSize, AudioSource.PLAYBACK);
            synchronized (audioLock) {
                if (subtitleSession != token || subtitleStopped) {
                    return;
                }
                // 先登记再开录：stopSubtitles 只有拿到引用才能 stop() 唤醒阻塞中的 read()。
                subtitleRecord = record;
            }
            if (!subtitleStopped) {
                record.startRecording();
                if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                    throw new IllegalStateException("AudioRecord did not start");
                }
                byte[] pcm = new byte[chunkBytes];
                int offset = 0;
                while (!subtitleStopped && subtitleSession == token) {
                    int read = record.read(pcm, offset, Math.min(bufferSize, chunkBytes - offset));
                    if (read > 0) {
                        offset += read;
                        if (offset == chunkBytes) {
                            deliverSubtitleChunk(token, pcm);
                            offset = 0;
                        }
                    } else if (read < 0) {
                        throw new IllegalStateException("AudioRecord read failed with " + read);
                    } else {
                        // 无播放时阻塞读可能反复立即返回 0，让出一点时间避免空转。
                        SystemClock.sleep(5);
                    }
                }
            }
        } catch (SecurityException exception) {
            Log.w(TAG, "Subtitle audio permission lost", exception);
            error = subtitleStopped ? null : getString(R.string.capture_audio_no_permission);
        } catch (RuntimeException exception) {
            if (subtitleStopped || subtitleSession != token) {
                // 停止或撤销已经决定了结果，收尾时的异常不能再顶替它去回调。
                error = null;
            } else {
                Log.w(TAG, "Subtitle audio capture failed", exception);
                error = getString(R.string.capture_audio_failed);
            }
        } finally {
            synchronized (audioLock) {
                if (subtitleRecord == record) {
                    subtitleRecord = null;
                }
            }
            releaseAudioRecord(record);
            finishSubtitleSession(token, error);
        }
    }

    private void deliverSubtitleChunk(Object token, byte[] pcm) {
        SubtitleCallback callback;
        synchronized (audioLock) {
            if (subtitleSession != token || subtitleStopped) {
                return;
            }
            callback = subtitleCallback;
        }
        if (callback == null || !hasAudio(pcm)) {
            return;
        }
        byte[] wav = toWav(pcm);
        // 封包在主线程之外完成；投递到主线程后再核对会话，停止之后不再有任何分段。
        MAIN.post(() -> {
            if (!destroyed && sessionActive && subtitleSession == token && !subtitleStopped) {
                callback.onChunk(wav);
            }
        });
    }

    private void finishSubtitleSession(Object token, String error) {
        SubtitleCallback callback = null;
        synchronized (audioLock) {
            if (subtitleSession != token) {
                return;
            }
            subtitleSession = null;
            subtitleRecord = null;
            subtitleStopped = false;
            if (error != null) {
                callback = subtitleCallback;
            }
            subtitleCallback = null;
        }
        if (callback != null && !destroyed) {
            postSubtitleError(callback, error);
        }
    }

    private void abortSubtitleCapture(String message) {
        SubtitleCallback callback = null;
        AudioRecord record;
        synchronized (audioLock) {
            if (subtitleSession == null || subtitleStopped) {
                return;
            }
            subtitleStopped = true;
            record = subtitleRecord;
            if (message != null) {
                callback = subtitleCallback;
            }
            subtitleCallback = null;
        }
        if (record != null) {
            stopAudioRecord(record);
        }
        if (callback != null) {
            // 授权撤销不是调用方要求的停止，字幕界面需要知道这条流已经结束。
            postSubtitleError(callback, message);
        }
    }

    private static boolean hasAudio(byte[] pcm) {
        for (byte sample : pcm) {
            if (sample != 0) {
                return true;
            }
        }
        return false;
    }

    private static byte[] toWav(byte[] pcm) {
        int dataSize = pcm.length;
        ByteBuffer wav = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN);
        wav.put("RIFF".getBytes(StandardCharsets.US_ASCII));
        wav.putInt(36 + dataSize);
        wav.put("WAVE".getBytes(StandardCharsets.US_ASCII));
        wav.put("fmt ".getBytes(StandardCharsets.US_ASCII));
        wav.putInt(16);
        wav.putShort((short) 1);
        wav.putShort((short) AUDIO_CHANNELS);
        wav.putInt(AUDIO_SAMPLE_RATE);
        wav.putInt(AUDIO_BYTE_RATE);
        wav.putShort((short) AUDIO_BLOCK_ALIGN);
        wav.putShort((short) AUDIO_BITS_PER_SAMPLE);
        wav.put("data".getBytes(StandardCharsets.US_ASCII));
        wav.putInt(dataSize);
        wav.put(pcm);
        return wav.array();
    }

    private Notification buildNotification() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL_ID, getString(R.string.capture_channel_name),
                NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, ProbeActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Intent stopRequest = new Intent(this, ScreenCaptureService.class).setAction(STOP)
                .setIdentifier(Long.toString(requestId))
                .putExtra(REQUEST_ID, requestId);
        PendingIntent stop = PendingIntent.getService(this, 1, stopRequest, PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setContentTitle(getApplicationInfo().loadLabel(getPackageManager()))
                .setContentText(getString(R.string.capture_notification_message))
                .setContentIntent(open)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, getString(R.string.capture_notification_stop), stop).build())
                .build();
    }
}
