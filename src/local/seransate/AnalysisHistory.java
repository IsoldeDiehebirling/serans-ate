package local.seransate;

import android.content.ComponentName;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.net.MalformedURLException;
import java.net.URL;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;

final class AnalysisHistory extends SQLiteOpenHelper {
    enum Source {
        SCREEN("screen", R.string.history_source_screen),
        WINDOW_IMAGE("window-image", R.string.history_source_window_image),
        WINDOW_AUDIO("window-audio", R.string.history_source_audio),
        QUESTION("question", R.string.history_source_question);

        final String value;
        final int defaultQuestion;

        Source(String value, int defaultQuestion) {
            this.value = value;
            this.defaultQuestion = defaultQuestion;
        }
    }

    private static final String DATABASE = "analysis-history.db";
    private static final String RECORDS = "analysis_records";
    private static final String TOTALS = "usage_totals";
    private static final String USAGE = "usage_events";
    private static final String PACKAGE_INDEX = "CREATE INDEX analysis_records_package ON "
            + RECORDS + " (package_name)";
    private static final String USAGE_COLUMNS = "created_at, provider, model, input_tokens, output_tokens, "
            + "total_tokens";
    private static final String COLUMNS = "id, created_at, source, question, provider, model, "
            + "input_tokens, output_tokens, total_tokens, package_name, activity_name, image_mode, "
            + "CASE WHEN length(answer) > 180 THEN substr(answer, 1, 180) || '…' "
            + "ELSE answer END AS preview";
    private static final String MATCH = "instr(lower(question), lower(?)) > 0 "
            + "OR instr(lower(answer), lower(?)) > 0 OR instr(lower(provider), lower(?)) > 0 "
            + "OR instr(lower(model), lower(?)) > 0";

    private static AnalysisHistory shared;
    private final Context application;
    private long cachedRevision = -1;

    static synchronized AnalysisHistory get(Context context) {
        if (shared == null) {
            shared = new AnalysisHistory(context.getApplicationContext());
        }
        return shared;
    }

    private AnalysisHistory(Context application) {
        super(application, DATABASE, null, 3);
        this.application = application;
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + RECORDS + " (id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "created_at INTEGER NOT NULL, source TEXT NOT NULL, question TEXT NOT NULL, "
                + "answer TEXT NOT NULL, provider TEXT NOT NULL, model TEXT NOT NULL, "
                + "input_tokens INTEGER, output_tokens INTEGER, total_tokens INTEGER, "
                + "package_name TEXT, activity_name TEXT, image_mode TEXT)");
        db.execSQL(PACKAGE_INDEX);
        db.execSQL("CREATE TABLE " + TOTALS + " (id INTEGER PRIMARY KEY CHECK (id = 1), "
                + "revision INTEGER NOT NULL DEFAULT 0, request_count INTEGER NOT NULL DEFAULT 0, "
                + "reported_requests INTEGER NOT NULL DEFAULT 0, input_reports INTEGER NOT NULL DEFAULT 0, "
                + "output_reports INTEGER NOT NULL DEFAULT 0, total_reports INTEGER NOT NULL DEFAULT 0, "
                + "input_tokens TEXT NOT NULL DEFAULT '0', output_tokens TEXT NOT NULL DEFAULT '0', "
                + "total_tokens TEXT NOT NULL DEFAULT '0')");
        db.execSQL("INSERT INTO " + TOTALS + "(id) VALUES (1)");
        createUsageTable(db);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            createUsageTable(db);
            db.execSQL("INSERT INTO " + USAGE + " (" + USAGE_COLUMNS + ") SELECT "
                    + USAGE_COLUMNS + " FROM " + RECORDS);
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE " + RECORDS + " ADD COLUMN package_name TEXT");
            db.execSQL("ALTER TABLE " + RECORDS + " ADD COLUMN activity_name TEXT");
            db.execSQL("ALTER TABLE " + RECORDS + " ADD COLUMN image_mode TEXT");
            db.execSQL(PACKAGE_INDEX);
        }
    }

    private static void createUsageTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + USAGE + " (created_at INTEGER NOT NULL, "
                + "provider TEXT NOT NULL, model TEXT NOT NULL, "
                + "input_tokens INTEGER, output_tokens INTEGER, total_tokens INTEGER, cached_input_tokens INTEGER)");
    }

    synchronized long revision() {
        if (cachedRevision < 0) {
            cachedRevision = readRevision(getReadableDatabase());
        }
        return cachedRevision;
    }

    synchronized void append(long timestamp, Source source, String question, AnalysisProvider.Profile profile,
            AnalysisProvider.AnalysisResult result, AnalysisProvider.RequestScope request) {
        ContentValues row = new ContentValues();
        row.put("created_at", timestamp);
        row.put("source", source.value);
        row.put("question", redactKey(question.isEmpty() ? application.getString(source.defaultQuestion) : question, profile.apiKey));
        row.put("answer", redactKey(result.answer, profile.apiKey));
        row.put("provider", redactKey(endpointHost(profile.endpoint), profile.apiKey));
        row.put("model", redactKey(profile.model, profile.apiKey));
        row.put("input_tokens", result.inputTokens);
        row.put("output_tokens", result.outputTokens);
        row.put("total_tokens", result.totalTokens);
        ComponentName page = request.historyPage();
        if (page != null) {
            row.put("package_name", page.getPackageName());
            if (!page.getClassName().isEmpty()) row.put("activity_name", page.getClassName());
        }
        ScreenAnalysisDecision screenInput = request.screenInput();
        if ((source == Source.SCREEN || source == Source.WINDOW_IMAGE)
                && screenInput != null && screenInput.source != null) {
            row.put("image_mode", screenInput.source.name());
        }
        recordReply(timestamp, row.getAsString("provider"), row.getAsString("model"), result, row);
    }

    synchronized void recordUsageOnly(long timestamp, AnalysisProvider.Profile profile,
            AnalysisProvider.AnalysisResult result) {
        recordReply(timestamp, redactKey(endpointHost(profile.endpoint), profile.apiKey),
                redactKey(profile.model, profile.apiKey), result, null);
    }

    private void recordReply(long timestamp, String provider, String model, AnalysisProvider.AnalysisResult result,
            ContentValues historyRow) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues usageRow = new ContentValues();
        usageRow.put("created_at", timestamp);
        usageRow.put("provider", provider);
        usageRow.put("model", model);
        usageRow.put("input_tokens", result.inputTokens);
        usageRow.put("output_tokens", result.outputTokens);
        usageRow.put("total_tokens", result.totalTokens);
        usageRow.put("cached_input_tokens", result.cachedInputTokens);

        long revision;
        db.beginTransaction();
        try {
            if (historyRow != null) {
                db.insertOrThrow(RECORDS, null, historyRow);
            }
            db.insertOrThrow(USAGE, null, usageRow);
            boolean reported = result.inputTokens != null || result.outputTokens != null || result.totalTokens != null;
            String[] sums = addTokens(db, result);
            db.execSQL("UPDATE " + TOTALS + " SET revision = revision + 1, request_count = request_count + 1, "
                            + "reported_requests = reported_requests + ?, input_reports = input_reports + ?, "
                            + "output_reports = output_reports + ?, total_reports = total_reports + ?, "
                            + "input_tokens = ?, output_tokens = ?, total_tokens = ? WHERE id = 1",
                    new Object[]{reported ? 1 : 0, present(result.inputTokens), present(result.outputTokens),
                            present(result.totalTokens), sums[0], sums[1], sums[2]});
            revision = readRevision(db);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        cachedRevision = revision;
    }

    synchronized JSONObject list(String query, int offset, int limit, String filter, String packageName)
            throws JSONException {
        SQLiteDatabase db = getReadableDatabase();
        int batch = limit > 0 ? Math.min(limit, 100) : 20;
        String search = query == null ? "" : query.trim();
        StringBuilder where = new StringBuilder(" WHERE ").append(filterCondition(filter));
        List<String> args = new ArrayList<>();
        Map<String, String> appNames = new HashMap<>();
        boolean byApp = packageName != null && !packageName.isEmpty();
        if (byApp) {
            where.append(" AND package_name = ?");
            args.add(packageName);
        }
        if (!search.isEmpty()) {
            String matchingApps = matchingApps(db, search, byApp ? packageName : null, appNames);
            where.append(" AND (").append(MATCH);
            if (!matchingApps.isEmpty()) where.append(" OR package_name IN (").append(matchingApps).append(')');
            where.append(')');
            args.addAll(Arrays.asList(search, search, search, search));
        }
        args.add(String.valueOf(batch + 1));
        args.add(String.valueOf(Math.max(0, offset)));

        JSONArray items = new JSONArray();
        try (Cursor rows = db.rawQuery("SELECT " + COLUMNS + " FROM " + RECORDS
                + where + " ORDER BY id DESC LIMIT ? OFFSET ?", args.toArray(new String[0]))) {
            boolean found = rows.moveToFirst();
            while (found && items.length() < batch) {
                String name = appNames.computeIfAbsent(text(rows, "package_name"), this::appName);
                items.put(item(rows, false, name));
                found = rows.moveToNext();
            }
            return new JSONObject().put("items", items).put("hasMore", found).put("revision", revision());
        }
    }

    private String matchingApps(SQLiteDatabase db, String search, String packageName, Map<String, String> appNames) {
        String needle = search.toLowerCase(Locale.ROOT);
        if (packageName != null) {
            String name = appNames.computeIfAbsent(packageName, this::appName);
            return name.toLowerCase(Locale.ROOT).contains(needle) ? DatabaseUtils.sqlEscapeString(packageName) : "";
        }
        StringJoiner matches = new StringJoiner(", ");
        try (Cursor apps = db.rawQuery("SELECT DISTINCT package_name FROM " + RECORDS
                + " WHERE package_name IS NOT NULL", null)) {
            while (apps.moveToNext()) {
                String storedPackage = apps.getString(0);
                String name = appNames.computeIfAbsent(storedPackage, this::appName);
                if (name.toLowerCase(Locale.ROOT).contains(needle)) {
                    matches.add(DatabaseUtils.sqlEscapeString(storedPackage));
                }
            }
        }
        return matches.toString();
    }

    synchronized JSONObject apps() throws JSONException {
        JSONArray apps = new JSONArray();
        try (Cursor rows = getReadableDatabase().rawQuery("SELECT package_name, COUNT(*) AS records FROM "
                + RECORDS + " WHERE package_name IS NOT NULL GROUP BY package_name"
                + " ORDER BY records DESC, package_name", null)) {
            while (rows.moveToNext()) {
                String packageName = rows.getString(0);
                apps.put(new JSONObject().put("packageName", packageName).put("appName", appName(packageName))
                        .put("count", rows.getLong(1)));
            }
        }
        return new JSONObject().put("apps", apps);
    }

    private String appName(String packageName) {
        return appName(application, packageName);
    }

    static String appName(Context context, String packageName) {
        if (packageName == null || packageName.isEmpty()) return null;
        PackageManager packages = context.getPackageManager();
        try {
            CharSequence label = packages.getApplicationLabel(packages.getApplicationInfo(packageName, 0));
            return label != null && label.length() > 0 ? label.toString() : packageName;
        } catch (PackageManager.NameNotFoundException | SecurityException unavailable) {
            return packageName;
        }
    }

    private static String filterCondition(String filter) {
        switch (filter == null ? "all" : filter) {
            case "images":
                return "source IN ('screen', 'window-image')";
            case "audio":
                return "source = 'window-audio'";
            case "text":
                return "source = 'question'";
            default:
                return "1 = 1";
        }
    }

    synchronized String detail(String id) throws JSONException {
        try (Cursor row = getReadableDatabase().rawQuery("SELECT " + COLUMNS + ", answer FROM " + RECORDS
                + " WHERE id = ?", new String[]{id})) {
            return row.moveToFirst() ? item(row, true, appName(text(row, "package_name"))).toString() : "null";
        }
    }

    synchronized AnalysisShare.Result shareResult(String id) {
        try (Cursor row = getReadableDatabase().rawQuery("SELECT created_at, source, question, answer, "
                + "package_name, activity_name, image_mode FROM " + RECORDS + " WHERE id = ?", new String[]{id})) {
            if (!row.moveToFirst()) return null;
            Source source = Source.SCREEN;
            String savedSource = text(row, "source");
            for (Source candidate : Source.values()) {
                if (candidate.value.equals(savedSource)) source = candidate;
            }
            ScreenAnalysisDecision.Source imageMode = null;
            String savedMode = text(row, "image_mode");
            for (ScreenAnalysisDecision.Source candidate : ScreenAnalysisDecision.Source.values()) {
                if (candidate.name().equals(savedMode)) imageMode = candidate;
            }
            String question = text(row, "question");
            if (isDefaultQuestion(source, question)) question = "";
            return new AnalysisShare.Result(number(row, "created_at"), source, text(row, "package_name"),
                    text(row, "activity_name"), imageMode, question, text(row, "answer"));
        }
    }

    private boolean isDefaultQuestion(Source source, String question) {
        // Older rows use the localized source label for requests without a question.
        return application.getString(source.defaultQuestion).equals(question)
                || AnalysisShare.localized(application, "zh-CN").getString(source.defaultQuestion).equals(question)
                || AnalysisShare.localized(application, "en").getString(source.defaultQuestion).equals(question);
    }

    synchronized boolean delete(String id) {
        SQLiteDatabase db = getWritableDatabase();
        long revision;
        db.beginTransaction();
        try {
            if (db.delete(RECORDS, "id = ?", new String[]{id}) == 0) {
                return false;
            }
            db.execSQL("UPDATE " + TOTALS + " SET revision = revision + 1 WHERE id = 1");
            revision = readRevision(db);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        cachedRevision = revision;
        return true;
    }

    synchronized JSONObject tokenUsage() throws JSONException {
        try (Cursor totals = getReadableDatabase().query(TOTALS, null, "id = 1", null, null, null, null)) {
            if (!totals.moveToFirst()) {
                throw new IllegalStateException("No analysis usage totals");
            }
            long inputReports = number(totals, "input_reports");
            long outputReports = number(totals, "output_reports");
            long totalReports = number(totals, "total_reports");
            return new JSONObject()
                    .put("requestCount", number(totals, "request_count"))
                    .put("reportedRequests", number(totals, "reported_requests"))
                    .put("inputReports", inputReports).put("outputReports", outputReports).put("totalReports", totalReports)
                    .put("inputTokens", inputReports == 0 ? JSONObject.NULL : total(totals, "input_tokens"))
                    .put("outputTokens", outputReports == 0 ? JSONObject.NULL : total(totals, "output_tokens"))
                    .put("totalTokens", totalReports == 0 ? JSONObject.NULL : total(totals, "total_tokens"));
        }
    }

    // Adapted from DSH Go examples/plugins/dsh-go-example-usage/lib/tally.js (AGPL-3.0).
    // DSH sums disjoint uncached and cached input; our provider input already includes cached tokens.
    synchronized JSONObject detailedTokenUsage() throws JSONException {
        ZoneId zone = ZoneId.systemDefault();
        LocalDate today = Instant.ofEpochMilli(System.currentTimeMillis()).atZone(zone).toLocalDate();
        long weekStart = today.minusDays(6).atStartOfDay(zone).toInstant().toEpochMilli();
        long todayStart = today.atStartOfDay(zone).toInstant().toEpochMilli();
        long tomorrowStart = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        UsagePeriod lifetime = new UsagePeriod();
        UsagePeriod week = new UsagePeriod();
        UsagePeriod currentDay = new UsagePeriod();
        try (Cursor rows = getReadableDatabase().rawQuery(
                "SELECT " + USAGE_COLUMNS + ", cached_input_tokens FROM " + USAGE, null)) {
            while (rows.moveToNext()) {
                long timestamp = number(rows, "created_at");
                String provider = text(rows, "provider");
                String model = text(rows, "model");
                Long input = nullableToken(rows, "input_tokens");
                Long output = nullableToken(rows, "output_tokens");
                Long total = nullableToken(rows, "total_tokens");
                Long cached = nullableToken(rows, "cached_input_tokens");
                lifetime.add(provider, model, input, output, total, cached);
                if (timestamp >= weekStart && timestamp < tomorrowStart) {
                    week.add(provider, model, input, output, total, cached);
                    if (timestamp >= todayStart) {
                        currentDay.add(provider, model, input, output, total, cached);
                    }
                }
            }
        }
        // The original lifetime counters include replies deleted before the usage ledger existed.
        JSONObject lifetimeTotals = tokenUsage();
        long lifetimeRequests = lifetimeTotals.getLong("requestCount");
        JSONObject lifetimeJson = lifetime.toJson();
        if (lifetimeRequests > 0) {
            lifetimeJson.put("requestCount", lifetimeRequests)
                    .put("inputTokens", lifetimeTotals.get("inputTokens"))
                    .put("outputTokens", lifetimeTotals.get("outputTokens"))
                    .put("totalTokens", lifetimeTotals.get("totalTokens"));
        }
        return new JSONObject()
                .put("lifetime", lifetimeJson)
                .put("today", currentDay.toJson())
                .put("week", week.toJson())
                .put("legacyUnattributedRequests", Math.max(0, lifetimeRequests - lifetime.overall.requests));
    }

    private static final class UsagePeriod {
        final UsageTally overall = new UsageTally("", "");
        final Map<String, Map<String, UsageTally>> byProvider = new LinkedHashMap<>();

        void add(String provider, String model, Long input, Long output, Long total, Long cached) {
            overall.add(input, output, total, cached);
            byProvider.computeIfAbsent(provider, ignored -> new LinkedHashMap<>())
                    .computeIfAbsent(model, ignored -> new UsageTally(provider, model))
                    .add(input, output, total, cached);
        }

        JSONObject toJson() throws JSONException {
            List<UsageTally> models = new ArrayList<>();
            for (Map<String, UsageTally> provider : byProvider.values()) {
                models.addAll(provider.values());
            }
            models.sort(Comparator.comparingLong((UsageTally model) -> model.requests).reversed()
                    .thenComparing(model -> model.model).thenComparing(model -> model.provider));
            JSONArray rows = new JSONArray();
            for (UsageTally model : models) {
                rows.put(model.toJson().put("provider", model.provider).put("model", model.model));
            }
            return overall.toJson().put("byModel", rows);
        }
    }

    private static final class UsageTally {
        final String provider;
        final String model;
        long requests;
        BigInteger input;
        BigInteger output;
        BigInteger total;
        BigInteger cached;
        BigInteger cacheHitInput = BigInteger.ZERO;
        BigInteger cacheReportedInput = BigInteger.ZERO;

        UsageTally(String provider, String model) {
            this.provider = provider;
            this.model = model;
        }

        void add(Long reportedInput, Long reportedOutput, Long reportedTotal, Long reportedCached) {
            requests++;
            input = addReported(input, reportedInput);
            output = addReported(output, reportedOutput);
            total = addReported(total, reportedTotal);
            cached = addReported(cached, reportedCached);
            if (reportedInput != null && reportedCached != null) {
                cacheHitInput = cacheHitInput.add(amount(reportedCached));
                cacheReportedInput = cacheReportedInput.add(amount(reportedInput));
            }
        }

        JSONObject toJson() throws JSONException {
            Object cacheHitRate = JSONObject.NULL;
            if (cacheReportedInput.signum() > 0) {
                cacheHitRate = new BigDecimal(cacheHitInput)
                        .divide(new BigDecimal(cacheReportedInput), MathContext.DECIMAL64).doubleValue();
            }
            return new JSONObject()
                    .put("requestCount", requests)
                    .put("inputTokens", reportedOrEmpty(input))
                    .put("outputTokens", reportedOrEmpty(output))
                    .put("totalTokens", reportedOrEmpty(total))
                    .put("cachedInputTokens", cached == null ? JSONObject.NULL : cached)
                    .put("cacheHitRate", cacheHitRate);
        }

        private Object reportedOrEmpty(BigInteger tokens) {
            if (requests == 0) {
                return 0;
            }
            return tokens == null ? JSONObject.NULL : tokens;
        }

        private static BigInteger addReported(BigInteger sum, Long number) {
            if (number == null) {
                return sum;
            }
            return amount(number).add(sum == null ? BigInteger.ZERO : sum);
        }
    }

    private static String[] addTokens(SQLiteDatabase db, AnalysisProvider.AnalysisResult result) {
        try (Cursor totals = db.query(TOTALS, null, "id = 1", null, null, null, null)) {
            if (!totals.moveToFirst()) {
                throw new IllegalStateException("No analysis usage totals");
            }
            return new String[]{
                    total(totals, "input_tokens").add(amount(result.inputTokens)).toString(),
                    total(totals, "output_tokens").add(amount(result.outputTokens)).toString(),
                    total(totals, "total_tokens").add(amount(result.totalTokens)).toString(),
            };
        }
    }

    private static JSONObject item(Cursor row, boolean detail, String appName) throws JSONException {
        Object input = token(row, "input_tokens");
        Object output = token(row, "output_tokens");
        Object total = token(row, "total_tokens");
        Object usage = input == JSONObject.NULL && output == JSONObject.NULL && total == JSONObject.NULL
                ? JSONObject.NULL : new JSONObject().put("inputTokens", input).put("outputTokens", output).put("totalTokens", total);
        JSONObject json = new JSONObject().put("id", text(row, "id")).put("createdAt", number(row, "created_at"))
                .put("source", text(row, "source")).put("question", text(row, "question"))
                .put("preview", text(row, "preview")).put("provider", text(row, "provider"))
                .put("model", text(row, "model")).put("usage", usage)
                .put("packageName", text(row, "package_name")).put("appName", appName)
                .put("activityName", text(row, "activity_name")).put("imageMode", text(row, "image_mode"));
        if (detail) {
            json.put("answer", text(row, "answer"));
        }
        return json;
    }

    private static String endpointHost(String endpoint) {
        try {
            return new URL(endpoint).getHost();
        } catch (MalformedURLException invalid) {
            return "";
        }
    }

    private String redactKey(String text, String key) {
        return key.isEmpty() ? text : text.replace(key, application.getString(R.string.history_key_redacted));
    }

    private static long readRevision(SQLiteDatabase db) {
        try (Cursor row = db.rawQuery("SELECT revision FROM " + TOTALS + " WHERE id = 1", null)) {
            if (!row.moveToFirst()) {
                throw new IllegalStateException("No analysis history revision");
            }
            return row.getLong(0);
        }
    }

    private static String text(Cursor row, String column) {
        return row.getString(row.getColumnIndexOrThrow(column));
    }

    private static long number(Cursor row, String column) {
        return row.getLong(row.getColumnIndexOrThrow(column));
    }

    private static Object token(Cursor row, String column) {
        Long count = nullableToken(row, column);
        return count == null ? JSONObject.NULL : count;
    }

    private static Long nullableToken(Cursor row, String column) {
        int index = row.getColumnIndexOrThrow(column);
        return row.isNull(index) ? null : row.getLong(index);
    }

    private static int present(Long count) {
        return count == null ? 0 : 1;
    }

    private static BigInteger total(Cursor row, String column) {
        return new BigInteger(text(row, column));
    }

    private static BigInteger amount(Long count) {
        return count == null ? BigInteger.ZERO : BigInteger.valueOf(count);
    }
}
