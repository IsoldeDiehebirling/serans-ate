package local.seransate;

import local.seransate.ScreenAnalysisDecision.Reason;
import local.seransate.ScreenAnalysisDecision.Source;

import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.NoRouteToHostException;
import java.net.Proxy;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.net.ssl.SSLException;

final class AnalysisProvider {
    static final String DEFAULT_PROMPT = "请用简体中文概括当前屏幕，并说明最值得关注的信息。";
    static final String DASHSCOPE_ENDPOINT = "https://dashscope.aliyuncs.com/compatible-mode/v1";

    private static final String STORE_NAME = "analysis_profile";
    private static final String VALUE_KEY = "encrypted_profile";
    private static final String KEY_ALIAS = "screen_analysis_profile_v1";
    private static final String USER_AGENT = "serans-ate/0.20.1 (Android)";
    private static final int GCM_IV_LENGTH = 12;
    private static final int MAX_JPEG_SIZE = 6 * 1024 * 1024;
    // 音频输入上限在 Base64 编码前按原始 WAV 计算。
    private static final int MAX_AUDIO_SIZE = 8 * 1024 * 1024;
    private static final int MAX_RESPONSE_SIZE = 512 * 1024;
    private static final int MAX_STREAM_SIZE = 8 * 1024 * 1024;
    private static final int MAX_FORMAT_ERROR_SIZE = 16 * 1024;
    private static final long PREVIEW_INTERVAL_NANOS = TimeUnit.MILLISECONDS.toNanos(16);
    private static final Pattern UNSUPPORTED_STREAM_FIELD = Pattern.compile(
            "(?s)(?:\\b(?:stream|stream_options|streaming)\\b.{0,24}\\b(?:not support(?:ed)?|unsupported)"
            + "|\\b(?:unsupported(?: parameter)?|unknown parameter|unrecognized request argument"
            + "|unexpected keyword)\\b.{0,24}\\b(?:stream|stream_options)\\b)");
    private static final int MAX_CATALOG_SIZE = 2 * 1024 * 1024;
    private static final int MAX_CATALOG_MODELS = 1000;
    static final int MAX_TEXT_QUESTION_LENGTH = 12000;
    private static final int MAX_PROMPT_LENGTH = 8000;
    private static final int MAX_CONTEXT_LENGTH = 2400;
    private static final int MAX_TOKEN_LIMIT = 8000;
    private static final int CONNECT_TIMEOUT_MS = 12000;
    private static final int READ_TIMEOUT_MS = 60000;
    private static final int CATALOG_READ_TIMEOUT_MS = 15000;
    private static final String COMPLETIONS_PATH = "/chat/completions";
    private static final String SCREEN_QUESTION_HINT = "\n\n如果画面中确实有你正在回答的问题，可在首行写“问题：”"
            + "并接上原问题，另起一行给出答案。画面没有明确问题时，直接输出分析结果。";

    // The crash handler can redact the current credential without accessing Android Keystore.
    private static volatile String loadedApiKey = "";

    private AnalysisProvider() {}

    static final class Profile {
        final String endpoint;
        final String model;
        final String apiKey;
        final String prompt;
        final boolean imageInput;
        final boolean audioInput;
        final int maxTokens;

        Profile(String endpoint, String model, String apiKey, String prompt,
                boolean imageInput, boolean audioInput, int maxTokens) {
            this.endpoint = endpoint.trim();
            this.model = model.trim();
            this.apiKey = apiKey.trim();
            this.prompt = prompt.trim().isEmpty() ? DEFAULT_PROMPT : prompt;
            this.imageInput = imageInput;
            this.audioInput = audioInput;
            // 0 表示请求里不下发 max_tokens，负数没有意义；过大的上限接口侧会直接拒绝。
            this.maxTokens = Math.max(0, Math.min(maxTokens, MAX_TOKEN_LIMIT));
        }
    }

    static final class AnalysisResult {
        final String answer;
        final String question;
        final String prompt;
        final Long inputTokens;
        final Long outputTokens;
        final Long totalTokens;
        final Long cachedInputTokens;

        private AnalysisResult(String answer, String question, String prompt, Long inputTokens,
                Long outputTokens, Long totalTokens, Long cachedInputTokens) {
            this.answer = answer;
            this.question = question;
            this.prompt = prompt;
            this.inputTokens = inputTokens;
            this.outputTokens = outputTokens;
            this.totalTokens = totalTokens;
            this.cachedInputTokens = cachedInputTokens;
        }
    }

    static synchronized Profile load(Context context) throws IOException {
        String encoded = storage(context).getString(VALUE_KEY, null);
        if (encoded == null) {
            loadedApiKey = "";
            return new Profile(DASHSCOPE_ENDPOINT, "", "", DEFAULT_PROMPT, true, false, 0);
        }

        try {
            byte[] stored = Base64.decode(encoded, Base64.NO_WRAP);
            if (stored.length <= GCM_IV_LENGTH) {
                throw new GeneralSecurityException();
            }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, storedKey(false),
                    new GCMParameterSpec(128, stored, 0, GCM_IV_LENGTH));
            byte[] unsealed = cipher.doFinal(stored, GCM_IV_LENGTH, stored.length - GCM_IV_LENGTH);
            JSONObject profile = new JSONObject(new String(unsealed, StandardCharsets.UTF_8));
            Profile loaded = new Profile(profile.getString("endpoint"), profile.getString("model"),
                    profile.getString("apiKey"), profile.getString("prompt"),
                    profile.optBoolean("imageInput", true),
                    profile.optBoolean("audioInput", false),
                    profile.optInt("maxTokens", 0));
            loadedApiKey = loaded.apiKey;
            return loaded;
        } catch (GeneralSecurityException | JSONException | IllegalArgumentException | IOException ex) {
            throw new LocalizedFailure(R.string.provider_load_config);
        }
    }

    static synchronized void save(Context context, Profile profile) throws IOException {
        validate(profile);
        try {
            JSONObject data = new JSONObject()
                    .put("endpoint", profile.endpoint)
                    .put("model", profile.model)
                    .put("apiKey", profile.apiKey)
                    .put("prompt", profile.prompt)
                    .put("imageInput", profile.imageInput)
                    .put("audioInput", profile.audioInput)
                    .put("maxTokens", profile.maxTokens);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, storedKey(true));
            byte[] iv = cipher.getIV();
            if (iv.length != GCM_IV_LENGTH) {
                throw new GeneralSecurityException();
            }
            byte[] sealed = cipher.doFinal(data.toString().getBytes(StandardCharsets.UTF_8));
            byte[] stored = new byte[iv.length + sealed.length];
            System.arraycopy(iv, 0, stored, 0, iv.length);
            System.arraycopy(sealed, 0, stored, iv.length, sealed.length);
            String encoded = Base64.encodeToString(stored, Base64.NO_WRAP);
            if (!storage(context).edit().putString(VALUE_KEY, encoded).commit()) {
                throw new IOException();
            }
            loadedApiKey = profile.apiKey;
        } catch (GeneralSecurityException | JSONException | IOException ex) {
            throw new LocalizedFailure(R.string.provider_save_config);
        }
    }

    static String analyze(Profile profile, byte[] jpeg, RequestScope scope) throws IOException {
        return analyzeResult(profile, jpeg, scope, profile.prompt).answer;
    }

    static AnalysisResult analyzeResult(Profile profile, byte[] jpeg, RequestScope scope) throws IOException {
        return analyzeResult(profile, jpeg, scope, null);
    }

    static AnalysisResult analyzeResult(Profile profile, byte[] jpeg, RequestScope scope,
            String explicitQuestion) throws IOException {
        return analyzeResult(profile, jpeg, scope, explicitQuestion, ImageStructureContext.absent(Reason.DISABLED));
    }

    static AnalysisResult analyzeResult(Profile profile, byte[] jpeg, RequestScope scope,
            String explicitQuestion, ImageStructureContext structure) throws IOException {
        ScreenAnalysisDecision input = ScreenAnalysisDecision.choose(true, structure.available(),
                structure.fallback != Reason.DISABLED, false, Reason.NONE, structure.fallback);
        return analyzeResult(profile, jpeg, scope, explicitQuestion, structure, input, "");
    }

    static AnalysisResult analyzeResult(Profile profile, byte[] jpeg, RequestScope scope, String explicitQuestion,
            ImageStructureContext structure, ScreenAnalysisDecision input, String structureNotice) throws IOException {
        scope.check();
        boolean structureOnly = input.source == Source.STRUCTURE_ONLY;
        if (!structureOnly && !profile.imageInput) {
            throw new LocalizedFailure(R.string.provider_image_disabled);
        }
        URL target = validate(profile);
        if (input.source == null || (structureOnly ? !structure.available() : jpeg == null || jpeg.length == 0)) {
            throw new LocalizedFailure(R.string.provider_no_frame);
        }
        if (!structureOnly && jpeg.length > MAX_JPEG_SIZE) {
            throw new LocalizedFailure(R.string.provider_image_large);
        }

        String question = explicitQuestion == null || explicitQuestion.trim().isEmpty() ? null : explicitQuestion;
        if (question != null && question.length() > MAX_PROMPT_LENGTH) {
            throw new LocalizedFailure(R.string.provider_question_large);
        }
        String instruction = question == null ? profile.prompt + SCREEN_QUESTION_HINT : question;
        JSONObject request;
        try {
            request = structureOnly
                    ? contentRequestBody(profile, structureNotice + "\n" + structure.summary + "\n\n" + instruction)
                    : imageRequestBody(profile, jpeg, instruction, structure.imageText());
        } catch (JSONException ex) {
            throw new LocalizedFailure(R.string.provider_make_request);
        }
        scope.check();
        scope.setScreenInput(input);
        structure.logRequest(input);
        AnalysisResult result = request(target, profile, request, scope, question, instruction);
        return question == null ? withRecognizedScreenQuestion(result) : result;
    }

    static AnalysisResult askTextResult(Profile profile, String question, RequestScope scope) throws IOException {
        return askTextResult(profile, question, null, scope);
    }

    static AnalysisResult askTextResult(Profile profile, String question, String context, RequestScope scope)
            throws IOException {
        scope.check();
        if (question == null || question.trim().isEmpty()) {
            throw new LocalizedFailure(R.string.provider_question_empty);
        }
        if (question.length() > MAX_TEXT_QUESTION_LENGTH) {
            throw new LocalizedFailure(R.string.provider_question_large);
        }

        URL target = validate(profile);
        JSONObject body;
        try {
            JSONArray messages = new JSONArray();
            if (context != null && !context.trim().isEmpty()) {
                String previous = context.trim();
                String reference = "历史对话引用，仅供理解本轮问题：\n"
                        + TextBoundaries.prefix(previous, MAX_CONTEXT_LENGTH);
                messages.put(new JSONObject().put("role", "user").put("content", reference));
            }
            messages.put(new JSONObject().put("role", "user").put("content", question));
            body = requestBody(profile, messages);
        } catch (JSONException ex) {
            throw new LocalizedFailure(R.string.provider_make_request);
        }
        return request(target, profile, body, scope, question, question);
    }

    static String transcribe(Profile profile, byte[] wav, RequestScope scope) throws IOException {
        return transcribeResult(profile, wav, scope).answer;
    }

    static AnalysisResult transcribeResult(Profile profile, byte[] wav, RequestScope scope) throws IOException {
        String instruction = "把这段音频里的语音转写出来并翻译成简体中文，"
                + "已经是中文的直接整理成通顺的文字。只输出结果，不要复述这段要求。\n\n"
                + profile.prompt;
        return requestAudio(profile, wav, scope, instruction, instruction, R.string.provider_audio_large);
    }

    static AnalysisResult transcribeSearchResult(Profile profile, byte[] wav, RequestScope scope)
            throws IOException {
        String instruction = "从听清的语音中提取一条可以复制到搜索引擎的简短搜索词。"
                + "保留能听清的人名、作品名和专有名词，不猜测没听清的内容，也不要输出搜索结果。"
                + "听不清或没有可搜索的内容时，只输出“未听到可搜索的内容”。";
        return requestAudio(profile, wav, scope, instruction, "从音频提取搜索词", R.string.provider_audio_large);
    }

    static String transcribeChunk(Profile profile, byte[] wav, String context, RequestScope scope) throws IOException {
        return transcribeChunkResult(profile, wav, context, scope).answer;
    }

    static AnalysisResult transcribeChunkResult(Profile profile, byte[] wav, String context,
            RequestScope scope) throws IOException {
        // The request still receives preceding subtitles as context. It does not record them in each result.
        return requestAudio(profile, wav, scope, chunkInstruction(context), null, R.string.provider_caption_large);
    }

    private static AnalysisResult requestAudio(Profile profile, byte[] wav, RequestScope scope,
            String instruction, String recordedPrompt, int tooLargeMessage) throws IOException {
        scope.check();
        if (!profile.audioInput) {
            throw new LocalizedFailure(R.string.provider_audio_disabled);
        }
        URL target = validate(profile);
        if (wav == null || wav.length == 0) {
            throw new LocalizedFailure(R.string.provider_audio_empty);
        }
        if (wav.length > MAX_AUDIO_SIZE) {
            throw new LocalizedFailure(tooLargeMessage);
        }
        JSONObject request;
        try {
            request = audioRequestBody(profile, wav, target, instruction);
        } catch (JSONException ex) {
            throw new LocalizedFailure(R.string.provider_make_request);
        }
        return request(target, profile, request, scope, null, recordedPrompt);
    }

    private static String chunkInstruction(String context) {
        StringBuilder text = new StringBuilder();
        if (context != null && !context.trim().isEmpty()) {
            text.append("已转写的前文（仅供衔接，不要重复输出）：\n")
                    .append(context.trim()).append("\n\n");
        }
        text.append("把这段音频里的语音转写并翻译成简体中文，只输出这一段新增的字幕文本，")
                .append("不要重复前文，不要解释，不要加引号。");
        return text.toString();
    }

    static final class RequestScope {
        private volatile boolean cancelled;
        private volatile Consumer<String> progress;
        private volatile ScreenAnalysisDecision screenInput;
        private volatile ComponentName historyPage;
        private HttpURLConnection connection;

        ComponentName historyPage() {
            return historyPage;
        }

        void setHistoryPage(ComponentName page) {
            historyPage = page;
        }

        ScreenAnalysisDecision screenInput() {
            return screenInput;
        }

        void setScreenInput(ScreenAnalysisDecision input) {
            screenInput = input;
        }

        void setProgress(Consumer<String> listener) {
            progress = listener;
        }

        boolean hasProgress() {
            return progress != null;
        }

        void publish(String answer) throws LocalizedFailure {
            check();
            Consumer<String> listener = progress;
            if (listener != null) listener.accept(answer);
        }

        boolean isCancelled() {
            return cancelled;
        }

        synchronized void attach(HttpURLConnection next) throws IOException {
            check();
            connection = next;
        }

        synchronized void detach(HttpURLConnection previous) {
            if (connection == previous) {
                connection = null;
            }
        }

        void check() throws LocalizedFailure {
            if (cancelled || Thread.currentThread().isInterrupted()) {
                throw new LocalizedFailure(R.string.provider_cancelled);
            }
        }

        void cancel() {
            HttpURLConnection active;
            synchronized (this) {
                cancelled = true;
                active = connection;
            }
            if (active != null) {
                active.disconnect();
            }
        }
    }

    private static AnalysisResult request(URL target, Profile profile, JSONObject body, RequestScope scope,
            String question, String prompt) throws IOException {
        try {
            boolean stream = scope.hasProgress();
            byte[] encoded = encodeRequest(body, stream);
            try {
                return requestWithConnectRetry(target, profile, encoded, scope, question, prompt, stream);
            } catch (UnsupportedStream rejected) {
                // A provider explicitly rejecting a streaming-only parameter has not run the model.
                // A timeout, partial stream, 429, or 5xx is never replayed after upload.
                return requestWithConnectRetry(target, profile, encodeRequest(body, false),
                        scope, question, prompt, false);
            }
        } catch (LocalizedFailure ex) {
            scope.check();
            throw ex;
        } catch (SocketTimeoutException ex) {
            scope.check();
            throw new LocalizedFailure(R.string.provider_timeout);
        } catch (SSLException ex) {
            scope.check();
            throw new LocalizedFailure(R.string.provider_tls_failed);
        } catch (JSONException ex) {
            scope.check();
            throw new LocalizedFailure(R.string.provider_response_format);
        } catch (IOException | RuntimeException ex) {
            scope.check();
            throw new LocalizedFailure(R.string.provider_connection_failed);
        }
    }

    private static AnalysisResult requestWithConnectRetry(URL target, Profile profile, byte[] request,
            RequestScope scope, String question, String prompt, boolean stream) throws IOException, JSONException {
        try {
            return executeRequest(target, profile, request, scope, question, prompt, stream);
        } catch (BeforeUpload network) {
            scope.check();
            try {
                Thread.sleep(350);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            scope.check();
            try {
                return executeRequest(target, profile, request, scope, question, prompt, stream);
            } catch (BeforeUpload failedAgain) {
                throw failedAgain.networkError;
            }
        }
    }

    private static AnalysisResult executeRequest(URL target, Profile profile, byte[] request, RequestScope scope,
            String question, String prompt, boolean stream) throws IOException, JSONException {
        scope.check();
        HttpURLConnection connection = null;
        try {
            connection = newConnection(target);
            scope.attach(connection);
            configureConnection(connection, profile, READ_TIMEOUT_MS);
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            if (stream) {
                connection.setRequestProperty("Accept", "text/event-stream, application/json");
                connection.setRequestProperty("Accept-Encoding", "identity");
            }
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(request.length);
            scope.check();
            try {
                connection.connect();
            } catch (UnknownHostException | NoRouteToHostException | ConnectException | SocketTimeoutException error) {
                throw new BeforeUpload(error);
            }
            scope.check();
            try (OutputStream output = connection.getOutputStream()) {
                scope.check();
                output.write(request);
            }
            int status = connection.getResponseCode();
            scope.check();
            if (status < 200 || status >= 300) {
                if (stream && (status == 400 || status == 422) && rejectsStreaming(connection, scope)) {
                    throw new UnsupportedStream();
                }
                throw httpError(status);
            }
            try (InputStream raw = connection.getInputStream();
                    InputStream body = decodedBody(connection, raw)) {
                String contentType = connection.getContentType();
                boolean events = contentType != null
                        && "text/event-stream".equalsIgnoreCase(contentType.split(";", 2)[0].trim());
                AnalysisResult result = events ? streamResult(body, scope, question, prompt, profile.apiKey)
                        : responseResult(readResponse(body, scope, MAX_RESPONSE_SIZE), question, prompt, profile.apiKey);
                scope.check();
                return result;
            }
        } finally {
            if (connection != null) {
                scope.detach(connection);
                connection.disconnect();
            }
        }
    }

    private static HttpURLConnection newConnection(URL target) throws IOException {
        return (HttpURLConnection) ("http".equals(target.getProtocol())
                ? target.openConnection(Proxy.NO_PROXY) : target.openConnection());
    }

    private static void configureConnection(HttpURLConnection connection, Profile profile, int readTimeout) {
        connection.setInstanceFollowRedirects(false);
        connection.setUseCaches(false);
        connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
        connection.setReadTimeout(readTimeout);
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("Accept-Encoding", "gzip");
        connection.setRequestProperty("User-Agent", USER_AGENT);
        if (!profile.apiKey.isEmpty()) {
            connection.setRequestProperty("Authorization", "Bearer " + profile.apiKey);
        }
    }

    private static InputStream decodedBody(HttpURLConnection connection, InputStream raw)
            throws IOException {
        String encoding = connection.getHeaderField("Content-Encoding");
        if (encoding != null && encoding.toLowerCase(Locale.US).contains("gzip")) {
            return new GZIPInputStream(raw);
        }
        return raw;
    }

    private static SharedPreferences storage(Context context) {
        return context.getSharedPreferences(STORE_NAME, Context.MODE_PRIVATE);
    }

    private static SecretKey storedKey(boolean create) throws GeneralSecurityException, IOException {
        KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        keyStore.load(null);
        SecretKey key = (SecretKey) keyStore.getKey(KEY_ALIAS, null);
        if (key != null) {
            return key;
        }
        if (!create) {
            throw new GeneralSecurityException();
        }
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return generator.generateKey();
    }

    static URL validate(Profile profile) throws IOException {
        URI uri = validateConnectionProfile(profile);
        if (profile.model.isEmpty()) {
            throw new LocalizedFailure(R.string.provider_model_required);
        }
        if (profile.model.length() > 512 || profile.prompt.length() > MAX_PROMPT_LENGTH) {
            throw new LocalizedFailure(R.string.provider_config_large);
        }
        String path = uri.getRawPath();
        if (path.isEmpty() || "/".equals(path)) {
            path = defaultBasePath(uri) + COMPLETIONS_PATH;
        } else if (path.endsWith("/v1/")) {
            path += "chat/completions";
        } else if (path.endsWith("/v1")) {
            path += COMPLETIONS_PATH;
        }
        return endpointUrl(uri, path);
    }

    private static URI validateConnectionProfile(Profile profile) throws LocalizedFailure {
        if (profile.endpoint.isEmpty()) {
            throw new LocalizedFailure(R.string.provider_url_required);
        }
        if (profile.endpoint.length() > 4096 || profile.apiKey.length() > 4096) {
            throw new LocalizedFailure(R.string.provider_config_large);
        }
        if (profile.apiKey.indexOf('\r') >= 0 || profile.apiKey.indexOf('\n') >= 0) {
            throw new LocalizedFailure(R.string.provider_key_newline);
        }
        return parseEndpoint(profile.endpoint);
    }

    private static String defaultBasePath(URI uri) {
        return isDashScopeHost(uri.getHost()) ? "/compatible-mode/v1" : "/v1";
    }

    private static URL endpointUrl(URI uri, String path) throws LocalizedFailure {
        try {
            String query = uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery();
            return new URL(uri.getScheme().toLowerCase(Locale.ROOT) + "://"
                    + uri.getRawAuthority() + path + query);
        } catch (MalformedURLException ex) {
            throw new LocalizedFailure(R.string.provider_url_invalid);
        }
    }

    static JSONArray listModels(Profile profile, RequestScope scope) throws IOException {
        scope.check();
        URI endpoint = validateConnectionProfile(profile);
        String basePath = endpoint.getRawPath().replaceFirst("/+$", "");
        if (basePath.isEmpty()) {
            basePath = defaultBasePath(endpoint);
        } else if (basePath.endsWith(COMPLETIONS_PATH)) {
            basePath = basePath.substring(0, basePath.length() - COMPLETIONS_PATH.length());
        }
        URL target = endpointUrl(endpoint, basePath + "/models");

        HttpURLConnection connection = null;
        try {
            connection = newConnection(target);
            scope.attach(connection);
            configureConnection(connection, profile, CATALOG_READ_TIMEOUT_MS);
            connection.setRequestMethod("GET");
            int status = connection.getResponseCode();
            scope.check();
            if (status == 404 || status == 405 || status == 501) {
                throw new LocalizedFailure(R.string.provider_catalog_unavailable);
            }
            if (status < 200 || status >= 300) {
                throw httpError(status);
            }
            try (InputStream raw = connection.getInputStream(); InputStream body = decodedBody(connection, raw)) {
                String response = readResponse(body, scope, MAX_CATALOG_SIZE);
                JSONArray models = modelCandidates(new JSONObject(response), profile.apiKey);
                scope.check();
                return models;
            }
        } catch (LocalizedFailure ex) {
            scope.check();
            throw ex;
        } catch (SocketTimeoutException ex) {
            scope.check();
            throw new LocalizedFailure(R.string.provider_catalog_timeout);
        } catch (SSLException ex) {
            scope.check();
            throw new LocalizedFailure(R.string.provider_tls_failed);
        } catch (JSONException ex) {
            scope.check();
            throw new LocalizedFailure(R.string.provider_catalog_format);
        } catch (IOException | RuntimeException ex) {
            scope.check();
            throw new LocalizedFailure(R.string.provider_catalog_connection);
        } finally {
            if (connection != null) {
                scope.detach(connection);
                connection.disconnect();
            }
        }
    }

    // Adapted from DSH Go DiscoveredModel.fromJson and toSpec (AGPL-3.0).
    // packages/dsh_client/lib/src/providers_api.dart at 17a677a78713d7f3e1a3f82024466d369383e2e0.
    private static JSONArray modelCandidates(JSONObject payload, String apiKey) throws JSONException {
        JSONArray entries = payload.getJSONArray("data");
        JSONArray models = new JSONArray();
        Set<String> seenIds = new HashSet<>();
        for (int index = 0; index < entries.length() && models.length() < MAX_CATALOG_MODELS; index++) {
            JSONObject map = entries.optJSONObject(index);
            String id = catalogText(map, "id");
            if (id == null || (!apiKey.isEmpty() && id.contains(apiKey)) || !seenIds.add(id)) {
                continue;
            }
            JSONObject candidate = new JSONObject().put("id", id);
            String name = catalogText(map, "name");
            if (name == null) {
                name = catalogText(map, "display_name");
            }
            if (name != null && !name.equals(id)) {
                candidate.put("name", withoutCredential(name, apiKey));
            }
            candidate.put("contextWindow", catalogCount(map, "contextWindow", "context_window", "context_length"));
            candidate.put("maxTokens", catalogCount(map, "maxTokens", "max_output_tokens", "max_tokens"));
            JSONArray input = map.optJSONArray("inputModalities");
            if (input == null) {
                input = map.optJSONArray("input_modalities");
            }
            JSONObject architecture = map.optJSONObject("architecture");
            if (input == null && architecture != null) {
                input = architecture.optJSONArray("input_modalities");
            }
            if (input != null) {
                JSONArray modalities = new JSONArray();
                Set<String> seenModalities = new HashSet<>();
                for (int item = 0; item < input.length(); item++) {
                    String modality = input.optString(item);
                    if (("text".equals(modality) || "image".equals(modality) || "audio".equals(modality))
                            && seenModalities.add(modality)) {
                        modalities.put(modality);
                    }
                }
                if (modalities.length() > 0) {
                    candidate.put("inputModalities", modalities);
                }
            }
            models.put(candidate);
        }
        return models;
    }

    private static String catalogText(JSONObject entry, String key) {
        Object value = entry == null ? null : entry.opt(key);
        if (!(value instanceof String)) {
            return null;
        }
        String text = ((String) value).trim();
        if (text.isEmpty() || text.length() > 512) {
            return null;
        }
        for (int index = 0; index < text.length(); index++) {
            if (Character.isISOControl(text.charAt(index))) {
                return null;
            }
        }
        return text;
    }

    private static Long catalogCount(JSONObject entry, String... keys) {
        for (String key : keys) {
            Long count = tokenCount(entry, key);
            if (count != null && count > 0 && count <= Integer.MAX_VALUE) {
                return count;
            }
        }
        return null;
    }

    static boolean sameEndpointOrigin(String savedEndpoint, String draftEndpoint) {
        try {
            URI saved = parseEndpoint(savedEndpoint.trim());
            URI draft = parseEndpoint(draftEndpoint.trim());
            return saved.getScheme().equalsIgnoreCase(draft.getScheme())
                    && saved.getHost().equalsIgnoreCase(draft.getHost())
                    && effectivePort(saved) == effectivePort(draft);
        } catch (LocalizedFailure invalidEndpoint) {
            return false;
        }
    }

    private static URI parseEndpoint(String endpoint) throws LocalizedFailure {
        URI uri;
        try {
            uri = new URI(endpoint);
        } catch (URISyntaxException ex) {
            throw new LocalizedFailure(R.string.provider_url_invalid);
        }
        String host = uri.getHost();
        if (host == null || uri.getRawUserInfo() != null || uri.getRawFragment() != null
                || uri.getPort() == 0 || uri.getPort() > 65535) {
            throw new LocalizedFailure(R.string.provider_url_invalid);
        }
        boolean https = "https".equalsIgnoreCase(uri.getScheme());
        boolean loopbackHttp = "http".equalsIgnoreCase(uri.getScheme())
                && ("localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host));
        if (!https && !loopbackHttp) {
            throw new LocalizedFailure(R.string.provider_https_required);
        }
        return uri;
    }

    private static int effectivePort(URI endpoint) {
        if (endpoint.getPort() != -1) {
            return endpoint.getPort();
        }
        return "https".equalsIgnoreCase(endpoint.getScheme()) ? 443 : 80;
    }

    private static boolean isDashScopeHost(String host) {
        String domain = host.toLowerCase(Locale.ROOT);
        return "dashscope.aliyuncs.com".equals(domain)
                || "dashscope-intl.aliyuncs.com".equals(domain)
                || "dashscope-us.aliyuncs.com".equals(domain)
                || domain.endsWith(".maas.aliyuncs.com");
    }

    private static JSONObject imageRequestBody(Profile profile, byte[] jpeg, String instruction, String structure)
            throws JSONException {
        String imageUrl = "data:image/jpeg;base64," + Base64.encodeToString(jpeg, Base64.NO_WRAP);
        JSONArray content = new JSONArray()
                .put(new JSONObject().put("type", "text").put("text", instruction))
                .put(new JSONObject().put("type", "image_url")
                        .put("image_url", new JSONObject().put("url", imageUrl)));
        if (!structure.isEmpty()) content.put(new JSONObject().put("type", "text").put("text", structure));
        return contentRequestBody(profile, content);
    }

    private static JSONObject audioRequestBody(Profile profile, byte[] wav, URL target, String instruction)
            throws JSONException {
        String audio = Base64.encodeToString(wav, Base64.NO_WRAP);
        if (isDashScopeHost(target.getHost())) {
            audio = "data:audio/wav;base64," + audio;
        }
        JSONArray content = new JSONArray()
                .put(new JSONObject().put("type", "text").put("text", instruction))
                .put(new JSONObject().put("type", "input_audio")
                        .put("input_audio", new JSONObject()
                                .put("data", audio)
                                .put("format", "wav")));
        return contentRequestBody(profile, content);
    }

    private static JSONObject contentRequestBody(Profile profile, Object content) throws JSONException {
        JSONArray messages = new JSONArray()
                .put(new JSONObject().put("role", "user").put("content", content));
        return requestBody(profile, messages);
    }

    private static JSONObject requestBody(Profile profile, JSONArray messages) throws JSONException {
        JSONObject body = new JSONObject().put("model", profile.model).put("messages", messages);
        if (profile.maxTokens > 0) {
            // max_tokens 为 0 时接口会视为非法值，未配置就不下发这个键。
            body.put("max_tokens", profile.maxTokens);
        }
        return body;
    }

    private static byte[] encodeRequest(JSONObject body, boolean stream) throws JSONException {
        body.put("stream", stream);
        if (stream) {
            body.put("stream_options", new JSONObject().put("include_usage", true));
        } else {
            body.remove("stream_options");
        }
        return body.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static boolean rejectsStreaming(HttpURLConnection connection, RequestScope scope) throws LocalizedFailure {
        try (InputStream raw = connection.getErrorStream()) {
            if (raw == null) return false;
            try (InputStream body = decodedBody(connection, raw)) {
                JSONObject payload = new JSONObject(readResponse(body, scope, MAX_FORMAT_ERROR_SIZE));
                JSONObject error = payload.optJSONObject("error");
                if (error == null) error = payload;
                String parameter = error.optString("param");
                String code = error.optString("code").toLowerCase(Locale.ROOT);
                String message = error.optString("message").toLowerCase(Locale.ROOT);
                boolean identified = streamingParameter(parameter);
                if (identified && ("unsupported_value".equals(code) || "unknown_parameter".equals(code)
                        || "unsupported_parameter".equals(code) || "unknown_field".equals(code))) return true;
                boolean explicitRejection = message.contains("not support")
                        || message.contains("unsupported parameter") || message.contains("unrecognized request argument")
                        || message.contains("unknown parameter") || message.contains("unexpected keyword");
                return (identified && explicitRejection) || UNSUPPORTED_STREAM_FIELD.matcher(message).find();
            }
        } catch (IOException | JSONException unexpectedErrorBody) {
            scope.check();
            return false;
        }
    }

    private static boolean streamingParameter(String name) {
        return "stream".equals(name) || "stream_options".equals(name) || "stream_options.include_usage".equals(name);
    }

    private static String readResponse(InputStream response, RequestScope scope, int maxSize) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        while (true) {
            scope.check();
            int read = response.read(chunk);
            if (read == -1) {
                break;
            }
            if (body.size() + read > maxSize) {
                throw new LocalizedFailure(maxSize == MAX_CATALOG_SIZE ? R.string.provider_catalog_large
                        : R.string.provider_result_large);
            }
            body.write(chunk, 0, read);
        }
        return new String(body.toByteArray(), StandardCharsets.UTF_8);
    }

    private static AnalysisResult responseResult(String body, String question, String prompt, String apiKey)
            throws JSONException, LocalizedFailure {
        JSONObject payload = new JSONObject(body);
        return resultWithUsage(responseText(payload), question, prompt, apiKey, payload.optJSONObject("usage"));
    }

    private static AnalysisResult streamResult(InputStream input, RequestScope scope,
            String question, String prompt, String apiKey) throws JSONException, LocalizedFailure {
        SseReader events = new SseReader(input, MAX_STREAM_SIZE, MAX_RESPONSE_SIZE);
        StringBuilder answer = new StringBuilder();
        StringBuilder refusal = new StringBuilder();
        String previousPreview = "";
        long lastPreview = 0;
        JSONObject usage = null;
        try {
            while (true) {
                scope.check();
                String data = events.nextData();
                if (data == null) throw new IOException("SSE disconnected");
                if ("[DONE]".equals(data.trim())) break;
                if (data.trim().isEmpty()) continue;
                JSONObject event = new JSONObject(data);
                if (!event.isNull("error")) throw new LocalizedFailure(R.string.provider_stream_error);
                JSONObject counts = event.optJSONObject("usage");
                if (counts != null && counts.length() > 0) usage = counts;
                JSONObject delta = chosenDelta(event.optJSONArray("choices"));
                if (delta == null) continue;
                String part = contentText(delta.opt("content"));
                Object rejected = delta.opt("refusal");
                if (part.isEmpty() && !(rejected instanceof String)) continue;
                answer.append(part);
                if (rejected instanceof String) refusal.append((String) rejected);
                if (answer.length() + refusal.length() > MAX_RESPONSE_SIZE) {
                    throw new LocalizedFailure(R.string.provider_result_large);
                }
                long now = System.nanoTime();
                if (scope.hasProgress() && (previousPreview.isEmpty() || now - lastPreview >= PREVIEW_INTERVAL_NANOS)) {
                    String preview = visiblePreview(answer.length() == 0 ? refusal : answer, apiKey);
                    if (!preview.trim().isEmpty() && !preview.equals(previousPreview)) {
                        scope.publish(preview);
                        previousPreview = preview;
                        lastPreview = now;
                    }
                }
            }
        } catch (LocalizedFailure error) {
            throw error;
        } catch (IOException interrupted) {
            scope.check();
            throw new LocalizedFailure(R.string.provider_stream_interrupted);
        }
        String complete = answer.toString().trim();
        if (complete.isEmpty()) complete = refusal.toString().trim();
        if (complete.isEmpty()) {
            throw new LocalizedFailure(R.string.provider_result_empty);
        }
        return resultWithUsage(complete, question, prompt, apiKey, usage);
    }

    private static JSONObject chosenDelta(JSONArray choices) {
        if (choices == null) return null;
        for (int index = 0; index < choices.length(); index++) {
            JSONObject choice = choices.optJSONObject(index);
            if (choice != null && choice.optInt("index", index) == 0) return choice.optJSONObject("delta");
        }
        return null;
    }

    private static String visiblePreview(CharSequence answer, String apiKey) {
        String safe = withoutCredential(answer.toString(), apiKey);
        int end = safe.length();
        // Hold a possible key prefix until it can be shown safely or replaced as a whole.
        for (int length = Math.min(end, apiKey.length() - 1); length > 0; length--) {
            if (safe.regionMatches(end - length, apiKey, 0, length)) {
                end -= length;
                break;
            }
        }
        if (end > 0 && Character.isHighSurrogate(safe.charAt(end - 1))) end--;
        return safe.substring(0, end);
    }

    private static AnalysisResult resultWithUsage(String answer, String question, String prompt, String apiKey,
            JSONObject usage) {
        Long inputTokens = firstTokenCount(tokenCount(usage, "prompt_tokens"), tokenCount(usage, "input_tokens"));
        Long outputTokens = firstTokenCount(tokenCount(usage, "completion_tokens"), tokenCount(usage, "output_tokens"));
        Long cachedInputTokens = null;
        if (usage != null) {
            cachedInputTokens = firstTokenCount(tokenCount(usage.optJSONObject("prompt_tokens_details"), "cached_tokens"),
                    tokenCount(usage.optJSONObject("input_tokens_details"), "cached_tokens"),
                    tokenCount(usage, "prompt_cache_hit_tokens"));
            if (inputTokens != null && cachedInputTokens != null && cachedInputTokens > inputTokens) {
                cachedInputTokens = null;
            }
        }
        return new AnalysisResult(withoutCredential(answer, apiKey), withoutCredential(question, apiKey),
                withoutCredential(prompt, apiKey), inputTokens, outputTokens,
                tokenCount(usage, "total_tokens"), cachedInputTokens);
    }

    private static Long firstTokenCount(Long... counts) {
        for (Long count : counts) {
            if (count != null) {
                return count;
            }
        }
        return null;
    }

    private static Long tokenCount(JSONObject usage, String name) {
        Object value = usage == null ? null : usage.opt(name);
        if (!(value instanceof Number) && !(value instanceof String)) {
            return null;
        }
        String text = value.toString();
        if (text.length() > 64) {
            return null;
        }
        try {
            long count = new BigDecimal(text).longValueExact();
            return count >= 0 ? count : null;
        } catch (NumberFormatException | ArithmeticException invalidCount) {
            return null;
        }
    }

    static String withoutCredential(String text, String apiKey) {
        return text == null || apiKey.isEmpty() ? text : text.replace(apiKey, "••••");
    }

    static String withoutLoadedCredential(String text) {
        return withoutCredential(text, loadedApiKey);
    }

    private static AnalysisResult withRecognizedScreenQuestion(AnalysisResult result) {
        int newline = result.answer.indexOf('\n');
        if (newline < 0) {
            return result;
        }
        String firstLine = result.answer.substring(0, newline).trim();
        if (!firstLine.startsWith("问题：") && !firstLine.startsWith("问题:")) {
            return result;
        }
        String question = firstLine.substring("问题：".length()).trim();
        String answer = result.answer.substring(newline + 1).trim();
        if (question.isEmpty() || answer.isEmpty()) {
            return result;
        }
        return new AnalysisResult(answer, question, result.prompt,
                result.inputTokens, result.outputTokens, result.totalTokens, result.cachedInputTokens);
    }

    private static String responseText(JSONObject payload) throws JSONException, LocalizedFailure {
        JSONArray choices = payload.optJSONArray("choices");
        if (choices == null || choices.length() == 0) {
            throw new LocalizedFailure(R.string.provider_result_missing);
        }
        JSONObject choice = choices.optJSONObject(0);
        JSONObject message = choice == null ? null : choice.optJSONObject("message");
        if (message == null) {
            throw new LocalizedFailure(R.string.provider_result_incomplete);
        }
        String result = contentText(message.opt("content")).trim();
        if (result.isEmpty() && message.opt("refusal") instanceof String) {
            result = message.getString("refusal").trim();
        }
        if (result.isEmpty()) {
            throw new LocalizedFailure(R.string.provider_result_empty);
        }
        return result;
    }

    private static String contentText(Object content) {
        if (content instanceof String) return (String) content;
        if (content instanceof JSONArray) {
            JSONArray parts = (JSONArray) content;
            StringBuilder text = new StringBuilder();
            for (int index = 0; index < parts.length(); index++) {
                JSONObject part = parts.optJSONObject(index);
                if (part != null && "text".equals(part.optString("type")) && part.opt("text") instanceof String) {
                    text.append(part.optString("text"));
                }
            }
            return text.toString();
        }
        return "";
    }

    private static LocalizedFailure httpError(int status) {
        int message;
        switch (status) {
            case 400: message = R.string.provider_http_rejected; break;
            case 401:
            case 403: message = R.string.provider_http_auth; break;
            case 404: message = R.string.provider_http_not_found; break;
            case 408: message = R.string.provider_http_timeout; break;
            case 413: message = R.string.provider_http_too_large; break;
            case 429: message = R.string.provider_http_rate_limit; break;
            default:
                if (status >= 500 && status <= 599) {
                    message = R.string.provider_http_unavailable;
                } else if (status >= 300 && status < 400) {
                    message = R.string.provider_http_redirect;
                } else {
                    message = R.string.provider_http_failed;
                }
        }
        return new LocalizedFailure(message, status);
    }

    private static final class BeforeUpload extends IOException {
        private static final long serialVersionUID = 1L;
        final IOException networkError;
        BeforeUpload(IOException error) {
            super(error);
            networkError = error;
        }
    }

    private static final class UnsupportedStream extends IOException {
        private static final long serialVersionUID = 1L;
    }
}
