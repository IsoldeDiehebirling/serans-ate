package local.seransate;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/** Exercises the actual request path against a loopback server, without a provider or real API key. */
public final class AnalysisStreamingSmoke {
    private static final String KEY = "SK-QA-TEST-KEY";
    private static final String JSON = "application/json";
    private static final String SSE = "text/event-stream; charset=UTF-8";
    private static final String COMPLETE = "{\"choices\":[{\"message\":{\"content\":\"完整答案\"}}],"
            + "\"usage\":{\"prompt_tokens\":4,\"completion_tokens\":2,\"total_tokens\":6}}";

    public static void main(String[] args) throws Exception {
        framedEvents();
        textStreamWithUsage();
        nonStreamCompatibility();
        connectRecoversBeforeUpload();
        noReplayAfterDisconnect();
        noReplayAfterHttpError();
        System.out.println("SSE loopback checks passed (framing, partial answers, redaction, final usage,"
                + " JSON compatibility, pre-upload reconnect and no replay after upload).");
    }

    private static void connectRecoversBeforeUpload() throws Exception {
        int port;
        try (ServerSocket reservation = new ServerSocket()) {
            reservation.bind(new InetSocketAddress("127.0.0.1", 0));
            port = reservation.getLocalPort();
        }
        ScheduledExecutorService serverStartup = Executors.newSingleThreadScheduledExecutor();
        Future<Fixture> delayed = serverStartup.schedule(() -> new Fixture(port,
                (request, call, exchange) -> send(exchange, 200, JSON, COMPLETE)), 160, TimeUnit.MILLISECONDS);
        try {
            long started = System.nanoTime();
            AnalysisProvider.AnalysisResult recovered = AnalysisProvider.askTextResult(
                    Fixture.profile(port), "重连测试", withProgress());
            check("完整答案".equals(recovered.answer), "transient connect failure recovers before upload");
            check(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) >= 300,
                    "expected to exercise the before-upload backoff");
        } finally {
            try (Fixture fixture = delayed.get(2, TimeUnit.SECONDS)) {
                check(fixture.calls.get() == 1, "only the successful connection may upload a request");
                fixture.verify();
            } finally {
                serverStartup.shutdownNow();
            }
        }
    }

    private static void framedEvents() throws IOException {
        SseReader stream = new SseReader(new ByteArrayInputStream(("\ufeff: initial comment\r\n"
                + "event: message\rdata: 中文\rdata: 第二行\r\rdata: incomplete").getBytes(StandardCharsets.UTF_8)),
                1024, 128);
        check("中文\n第二行".equals(stream.nextData()), "SSE comments, BOM, CR/CRLF and multiline UTF-8");
        check(stream.nextData() == null, "unterminated final event must be discarded");
    }

    private static void textStreamWithUsage() throws Exception {
        CountDownLatch first = new CountDownLatch(1);
        AtomicLong firstMillis = new AtomicLong(-1L);
        List<String> previews = new ArrayList<>();
        try (Fixture fixture = new Fixture((request, call, exchange) -> {
            check(request.getBoolean("stream"), "request should ask for SSE");
            check(request.getJSONObject("stream_options").getBoolean("include_usage"), "request usage");
            check("identity".equals(exchange.getRequestHeaders().getFirst("Accept-Encoding")),
                    "stream does not request compressed response buffering");
            exchange.getResponseHeaders().set("Content-Type", SSE);
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream output = exchange.getResponseBody()) {
                event(output, "{\"choices\":[{\"index\":0,\"delta\":{\"reasoning_content\":\"private reasoning\",\"content\":\"答\"}}]}");
                check(first.await(1400, TimeUnit.MILLISECONDS), "first content did not arrive before stream completion");
                Thread.sleep(40);
                event(output, "{\"choices\":[{\"delta\":{\"content\":\"案 SK-QA-TE\"}}],"
                        + "\"usage\":{\"prompt_tokens\":999}}");
                Thread.sleep(40);
                event(output, "{\"choices\":[{\"delta\":{\"content\":\"ST-KEY \\uD83D\"}}]}");
                Thread.sleep(40);
                event(output, "{\"choices\":[{\"delta\":{\"content\":\"\\uDE00\"}}]}");
                event(output, "{\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}");
                event(output, "{\"choices\":[],\"usage\":{\"prompt_tokens\":45,\"completion_tokens\":14,"
                        + "\"total_tokens\":59,\"prompt_cache_hit_tokens\":21}}");
                event(output, "[DONE]");
            }
        })) {
            long started = System.nanoTime();
            AnalysisProvider.RequestScope scope = new AnalysisProvider.RequestScope();
            scope.setProgress(text -> {
                previews.add(text);
                firstMillis.compareAndSet(-1, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
                first.countDown();
            });
            AnalysisProvider.AnalysisResult result = fixture.ask(scope);
            check(fixture.calls.get() == 1, "stream must use one POST");
            check(firstMillis.get() >= 0 && firstMillis.get() < 1500, "first UTF-8 content is too slow on loopback");
            check("答案 •••• 😀".equals(result.answer), "redacted final Unicode response");
            check(result.inputTokens == 45 && result.outputTokens == 14 && result.totalTokens == 59
                    && result.cachedInputTokens == 21, "use final cumulative usage once");
            check(previews.size() >= 3 && "答".equals(previews.get(0)), "content is visible before completion");
            for (String preview : previews) {
                check(!preview.contains("SK-QA") && !preview.contains("private reasoning"),
                        "preview must redact a split key and omit reasoning");
                check(!Character.isHighSurrogate(preview.charAt(preview.length() - 1)),
                        "preview must not expose an unmatched high surrogate");
            }
            fixture.verify();
            System.out.println("Loopback first visible text: " + firstMillis.get() + " ms.");
        }
    }

    private static void nonStreamCompatibility() throws Exception {
        try (Fixture json = new Fixture((request, call, exchange) -> {
            check(request.getBoolean("stream"), "first compatible request asks for SSE");
            send(exchange, 200, JSON, COMPLETE);
        })) {
            check("完整答案".equals(json.ask(withProgress()).answer), "accept a regular JSON 200");
            check(json.calls.get() == 1, "JSON 200 must not replay the request");
            json.verify();
        }
        try (Fixture legacy = new Fixture((request, call, exchange) -> {
            if (call == 1) {
                check(request.getBoolean("stream"), "first legacy request asks for SSE");
                send(exchange, 400, JSON, "{\"error\":{\"param\":\"stream_options\","
                        + "\"code\":\"unsupported_parameter\",\"message\":\"unsupported\"}}");
            } else {
                check(!request.getBoolean("stream") && !request.has("stream_options"),
                        "explicit unsupported streaming is retried without streaming parameters");
                send(exchange, 200, JSON, COMPLETE);
            }
        })) {
            check("完整答案".equals(legacy.ask(withProgress()).answer), "respond to unsupported stream options");
            check(legacy.calls.get() == 2, "negotiation allows a single compatibility retry");
            legacy.verify();
        }
        try (Fixture deepSeek = new Fixture((request, call, exchange) -> {
            exchange.getResponseHeaders().set("Content-Type", SSE);
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream output = exchange.getResponseBody()) {
                event(output, "{\"choices\":[{\"delta\":{\"content\":\"完成\"},\"finish_reason\":\"stop\"}],"
                        + "\"usage\":{\"prompt_tokens\":7,\"completion_tokens\":2,\"total_tokens\":9}}");
                event(output, "[DONE]");
            }
        })) {
            AnalysisProvider.AnalysisResult result = deepSeek.ask(withProgress());
            check("完成".equals(result.answer) && result.totalTokens == 9, "accept usage on DeepSeek finish chunk");
            deepSeek.verify();
        }
    }

    private static void noReplayAfterDisconnect() throws Exception {
        try (Fixture fixture = new Fixture((request, call, exchange) -> {
            exchange.getResponseHeaders().set("Content-Type", SSE);
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream output = exchange.getResponseBody()) {
                if (call == 1) {
                    event(output, "{\"choices\":[{\"delta\":{\"content\":\"未完成\"}}],"
                            + "\"usage\":{\"total_tokens\":5}}");
                    return;
                }
                event(output, "{\"choices\":[{\"delta\":{\"content\":\"重新发送后完成\"}}],"
                        + "\"usage\":{\"total_tokens\":7}}");
                event(output, "[DONE]");
            }
        })) {
            try {
                fixture.ask(withProgress());
                throw new AssertionError("incomplete stream was counted as a result");
            } catch (IOException error) {
                check(error instanceof LocalizedFailure
                        && ((LocalizedFailure) error).messageRes == R.string.provider_stream_interrupted,
                        "show a safe retry hint");
            }
            check(fixture.calls.get() == 1, "a paid request must not be replayed after partial SSE");
            check(fixture.ask(withProgress()).totalTokens == 7 && fixture.calls.get() == 2,
                    "manual retry only returns the new completed usage");
            fixture.verify();
        }
    }

    private static void noReplayAfterHttpError() throws Exception {
        for (int status : new int[] { 429, 503 }) {
            try (Fixture fixture = new Fixture((request, call, exchange) -> {
                send(exchange, status, JSON, "{\"error\":{\"message\":\"provider error\"}}");
            })) {
                try {
                    fixture.ask(withProgress());
                    throw new AssertionError("HTTP error unexpectedly accepted");
                } catch (IOException error) {
                    check(error.getMessage().contains(String.valueOf(status)), "stable HTTP error message");
                }
                check(fixture.calls.get() == 1, "HTTP error must not blindly replay an upload");
                fixture.verify();
            }
        }
    }

    private static AnalysisProvider.RequestScope withProgress() {
        AnalysisProvider.RequestScope scope = new AnalysisProvider.RequestScope();
        scope.setProgress(preview -> {});
        return scope;
    }

    private static void event(OutputStream output, String content) throws IOException {
        output.write(("data: " + content + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        output.flush();
    }

    private static void send(HttpExchange exchange, int status, String mime, String payload) throws IOException {
        byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", mime);
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
    }

    private interface Handler {
        void serve(JSONObject request, int call, HttpExchange exchange) throws Exception;
    }

    private static final class Fixture implements AutoCloseable {
        private final HttpServer server;
        private final AnalysisProvider.Profile profile;
        private final AtomicReference<Throwable> failure = new AtomicReference<>();
        private final AtomicInteger calls = new AtomicInteger();

        Fixture(Handler handler) throws IOException {
            this(0, handler);
        }

        Fixture(int port, Handler handler) throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
            server.createContext("/v1/chat/completions", exchange -> {
                try {
                    check("POST".equals(exchange.getRequestMethod()), "expected one Chat Completions POST");
                    byte[] body = exchange.getRequestBody().readAllBytes();
                    handler.serve(new JSONObject(new String(body, StandardCharsets.UTF_8)),
                            calls.incrementAndGet(), exchange);
                } catch (Throwable error) {
                    failure.compareAndSet(null, error);
                } finally {
                    exchange.close();
                }
            });
            server.start();
            profile = profile(server.getAddress().getPort());
        }

        static AnalysisProvider.Profile profile(int port) {
            return new AnalysisProvider.Profile("http://127.0.0.1:" + port,
                    "fixture", KEY, "fixture", true, false, 32);
        }

        AnalysisProvider.AnalysisResult ask(AnalysisProvider.RequestScope scope) throws IOException {
            return AnalysisProvider.askTextResult(profile, "测试", scope);
        }

        void verify() {
            Throwable error = failure.get();
            if (error != null) throw new AssertionError("loopback server assertion", error);
        }

        @Override public void close() {
            server.stop(0);
        }
    }
}
