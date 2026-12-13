package local.seransate;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Build;
import android.os.PatternMatcher;
import android.widget.Toast;

import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

final class AnalysisShare {
    static final String DSH_GO_PACKAGE = "io.github.ccch1mneyyy.dsh_app";
    private static final int MAX_LENGTH = 8000;
    private static final String MASK = UiTreeDigest.PASSWORD_MASK;
    private static final String PASSWORD = "密码|口令|password|passwd|pwd|passphrase";
    private static final String API_KEY = "密钥|api[ _-]?key|x-api-key";
    private static final String TOKEN = "token|access[_-]?token|refresh[_-]?token|client[_-]?secret";
    private static final Pattern URL_USER_INFO = Pattern.compile("(?i)(\\b(?:https?|wss?)://)[^\\s/<>\"'?#]+@");
    private static final Pattern URL_SECRET = Pattern.compile(
            "(?i)([?&#](?:" + PASSWORD + "|" + API_KEY + "|" + TOKEN
            + "|auth|authorization|secret|key|credential|sig|signature)=)"
            + "[^\\s&#<>\"']+");
    private static final Pattern SECRET_FIELD = Pattern.compile(
            "(?i)(?<![a-z0-9_?&#-])((?:" + PASSWORD + "|" + API_KEY + "|" + TOKEN
            + "|Authorization)[\"'*\\x60]*\\h*[:：=]\\h*)[^\\r\\n]*");
    private static final Pattern API_TOKEN = Pattern.compile("(?<![\\w-])sk-[\\w-]{8,}");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT);
    private static final ExecutorService PREPARATION = Executors.newSingleThreadExecutor();

    private AnalysisShare() {}

    static final class Result {
        final long timestamp;
        final AnalysisHistory.Source source;
        final String packageName;
        final String activityName;
        final ScreenAnalysisDecision.Source imageMode;
        final String question;
        final String answer;

        Result(long timestamp, AnalysisHistory.Source source, String packageName, String activityName,
                ScreenAnalysisDecision.Source imageMode, String question, String answer) {
            this.timestamp = timestamp;
            this.source = source;
            this.packageName = packageName;
            this.activityName = activityName;
            this.imageMode = imageMode;
            this.question = question;
            this.answer = answer;
        }

        Result(AnalysisJob job, AnalysisProvider.AnalysisResult result) {
            ComponentName page = job.request.historyPage();
            ScreenAnalysisDecision input = job.request.screenInput();
            timestamp = job.completedAt();
            source = job.source;
            packageName = page == null ? null : page.getPackageName();
            activityName = page == null ? null : page.getClassName();
            imageMode = input == null ? null : input.source;
            question = result.question;
            answer = result.answer;
        }
    }

    static boolean hasDshGo(Context context) {
        try {
            return context.getPackageManager().getApplicationInfo(DSH_GO_PACKAGE, 0).enabled;
        } catch (PackageManager.NameNotFoundException | SecurityException unavailable) {
            return false;
        }
    }

    static BroadcastReceiver watchDshGo(Context context, Runnable changed) {
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                changed.run();
            }
        };
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_PACKAGE_ADDED);
        filter.addAction(Intent.ACTION_PACKAGE_REMOVED);
        filter.addAction(Intent.ACTION_PACKAGE_CHANGED);
        filter.addDataScheme("package");
        filter.addDataSchemeSpecificPart(DSH_GO_PACKAGE, PatternMatcher.PATTERN_LITERAL);
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
        } else {
            context.registerReceiver(receiver, filter);
        }
        return receiver;
    }

    static void open(Context owner, Result result, boolean direct, String language) {
        Context strings = localized(owner, language);
        if (result == null || result.answer == null || result.answer.trim().isEmpty()) {
            showMessage(owner, strings, R.string.share_result_unavailable);
            return;
        }
        Context application = owner.getApplicationContext();
        PREPARATION.execute(() -> {
            String text;
            try {
                String apiKey = AnalysisProvider.load(application).apiKey;
                text = format(strings, result, apiKey);
            } catch (IOException | RuntimeException failure) {
                application.getMainExecutor().execute(() -> showMessage(owner, strings, R.string.share_result_unavailable));
                return;
            }
            application.getMainExecutor().execute(() -> {
                if (owner instanceof Activity) {
                    Activity activity = (Activity) owner;
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                }
                try {
                    owner.startActivity(AnalysisShareActivity.intent(owner, text, direct, language));
                } catch (ActivityNotFoundException | SecurityException | IllegalStateException failure) {
                    showMessage(owner, strings, direct ? R.string.share_dsh_go_failed : R.string.share_launch_failed);
                }
            });
        });
    }

    static Context localized(Context context, String language) {
        if (language == null) return context;
        Configuration config = new Configuration();
        config.setLocale("en".equals(language) ? Locale.ENGLISH : Locale.SIMPLIFIED_CHINESE);
        return context.createConfigurationContext(config);
    }

    private static void showMessage(Context owner, Context strings, int resource) {
        Toast.makeText(owner, strings.getString(resource), Toast.LENGTH_LONG).show();
    }

    private static String format(Context context, Result result, String apiKey) {
        String app = AnalysisHistory.appName(context, result.packageName);
        String page = result.activityName;
        if (page != null) page = page.substring(page.lastIndexOf('.') + 1);
        String appName = singleLine(redact(app, apiKey));
        String pageName = singleLine(redact(page, apiKey));
        String header = String.join(" · ", "Serans",
                appName.isEmpty() ? context.getString(R.string.share_unknown_app) : appName,
                pageName.isEmpty() ? context.getString(R.string.share_unknown_page) : pageName,
                context.getString(result.imageMode == null ? result.source.defaultQuestion : result.imageMode.label),
                DATE.withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(result.timestamp)));
        String question = singleLine(redact(result.question, apiKey));
        String answer = redact(result.answer, apiKey);
        String lead = question.isEmpty() ? header : header + '\n' + question;
        String text = lead + '\n' + answer;
        if (text.length() <= MAX_LENGTH) return text;

        String notice = "\n" + context.getString(R.string.share_truncated);
        int limit = MAX_LENGTH - notice.length();
        int lineEnd = text.lastIndexOf('\n', limit);
        // Keep whole lines where possible, with a prefix for an oversized first answer line.
        String prefix = lineEnd > lead.length() ? text.substring(0, lineEnd) : TextBoundaries.prefix(text, limit);
        return prefix + notice;
    }

    private static String singleLine(String text) {
        return text.replace('\n', ' ').trim();
    }

    private static String redact(String value, String apiKey) {
        if (value == null) return "";
        String text = value.replace("\r\n", "\n").replace('\r', '\n');
        text = AnalysisProvider.withoutCredential(text, apiKey);
        text = URL_USER_INFO.matcher(text).replaceAll("$1");
        text = URL_SECRET.matcher(text).replaceAll("$1" + MASK);
        text = SECRET_FIELD.matcher(text).replaceAll("$1" + MASK);
        text = API_TOKEN.matcher(text).replaceAll(MASK);
        return UiTreeDigest.redact(text, true).text.trim();
    }
}
