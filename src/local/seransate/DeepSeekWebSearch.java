package local.seransate;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

import javax.net.ssl.SSLException;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class DeepSeekWebSearch {
    private static final String SEARCH_URL = "https://api.deepseek.com/v1/tools/search";
    private static final int CONNECT_TIMEOUT_MS = 8000;
    private static final int READ_TIMEOUT_MS = 15000;
    private static final int MAX_QUERY_LENGTH = 128;
    private static final int MAX_URL_LENGTH = 8192;
    private static final int MAX_RESPONSE_BYTES = 256 * 1024;
    private static final int RESULT_LIMIT = 8;

    private DeepSeekWebSearch() {}

    static boolean supports(String endpoint) {
        return endpoint != null && AnalysisProvider.sameEndpointOrigin(endpoint, SEARCH_URL);
    }

    // Call off the UI thread. The result is data for text rendering and intentional link taps.
    static JSONArray search(AnalysisProvider.Profile profile, String query, AnalysisProvider.RequestScope scope)
            throws IOException {
        scope.check();
        if (!supports(profile.endpoint)) {
            throw new LocalizedFailure(R.string.deepseek_search_unsupported);
        }
        String key = profile.apiKey;
        if (key.isEmpty()) {
            throw new LocalizedFailure(R.string.deepseek_key_required);
        }
        if (key.length() > 4096 || key.indexOf('\r') >= 0 || key.indexOf('\n') >= 0) {
            throw new LocalizedFailure(R.string.deepseek_key_invalid);
        }
        String term = query == null ? "" : trimmedQuery(query);
        if (term.isEmpty() || term.codePointCount(0, term.length()) > MAX_QUERY_LENGTH) {
            throw new LocalizedFailure(R.string.deepseek_search_length);
        }

        HttpURLConnection connection = null;
        try {
            byte[] body = new JSONObject().put("query", term).put("count", RESULT_LIMIT)
                    .put("need_content", false).toString().getBytes(StandardCharsets.UTF_8);
            // This operation always sends credentials to the official API endpoint.
            connection = (HttpURLConnection) new URL(SEARCH_URL).openConnection();
            scope.attach(connection);
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setRequestProperty("Authorization", "Bearer " + key);
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(body.length);
            try (OutputStream output = connection.getOutputStream()) {
                scope.check();
                output.write(body);
            }
            int status = connection.getResponseCode();
            scope.check();
            if (status != HttpURLConnection.HTTP_OK) {
                throw new LocalizedFailure(statusMessage(status), status);
            }
            try (InputStream input = connection.getInputStream()) {
                JSONArray results = parseResults(readBody(input, scope), key);
                scope.check();
                return results;
            }
        } catch (LocalizedFailure error) {
            scope.check();
            throw error;
        } catch (SocketTimeoutException error) {
            scope.check();
            throw new LocalizedFailure(R.string.deepseek_search_timeout);
        } catch (SSLException error) {
            scope.check();
            throw new LocalizedFailure(R.string.deepseek_search_tls);
        } catch (JSONException error) {
            scope.check();
            throw new LocalizedFailure(R.string.deepseek_search_format);
        } catch (IOException | RuntimeException error) {
            scope.check();
            throw new LocalizedFailure(R.string.deepseek_search_connection);
        } finally {
            if (connection != null) {
                scope.detach(connection);
                connection.disconnect();
            }
        }
    }

    private static String trimmedQuery(String query) {
        int start = 0;
        int end = query.length();
        while (start < end && isSpace(query.charAt(start))) {
            start++;
        }
        while (end > start && isSpace(query.charAt(end - 1))) {
            end--;
        }
        return query.substring(start, end);
    }

    private static boolean isSpace(char character) {
        return Character.isWhitespace(character) || Character.isSpaceChar(character) || character == '\u0085';
    }

    private static String readBody(InputStream input, AnalysisProvider.RequestScope scope) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        while (true) {
            scope.check();
            int length = input.read(chunk);
            if (length == -1) {
                break;
            }
            if (out.size() + length > MAX_RESPONSE_BYTES) {
                throw new LocalizedFailure(R.string.deepseek_search_large);
            }
            out.write(chunk, 0, length);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static JSONArray parseResults(String response, String key) throws JSONException {
        JSONArray rawResults = new JSONObject(response).getJSONArray("results");
        JSONArray results = new JSONArray();
        Set<String> urls = new HashSet<>();
        for (int index = 0; index < rawResults.length() && results.length() < RESULT_LIMIT; index++) {
            JSONObject raw = rawResults.optJSONObject(index);
            if (raw == null) {
                continue;
            }
            String url = safeUrl(text(raw, "url"), key);
            if (url == null || !urls.add(url)) {
                continue;
            }
            String title = excerpt(text(raw, "title"), key, 240);
            String snippet = excerpt(text(raw, "snippet"), key, 400);
            results.put(new JSONObject().put("title", title.isEmpty() ? url : title)
                    .put("url", url).put("snippet", snippet));
        }
        return results;
    }

    private static String text(JSONObject result, String field) {
        Object value = result.opt(field);
        return value instanceof String ? ((String) value).trim() : "";
    }

    private static String excerpt(String text, String key, int maxLength) {
        String redacted = key.isEmpty() ? text : text.replace(key, "••••");
        if (redacted.codePointCount(0, redacted.length()) <= maxLength) {
            return redacted;
        }
        return redacted.substring(0, redacted.offsetByCodePoints(0, maxLength)) + "…";
    }

    private static String safeUrl(String input, String key) {
        if (input.isEmpty() || input.length() > MAX_URL_LENGTH) {
            return null;
        }
        try {
            URI uri = new URI(input);
            if ((!"https".equalsIgnoreCase(uri.getScheme()) && !"http".equalsIgnoreCase(uri.getScheme()))
                    || uri.getHost() == null || uri.getRawUserInfo() != null || uri.getPort() == 0
                    || uri.getPort() > 65535) {
                return null;
            }
            if (!key.isEmpty() && (input.contains(key) || uri.getSchemeSpecificPart().contains(key)
                    || (uri.getFragment() != null && uri.getFragment().contains(key)))) {
                return null;
            }
            return uri.toASCIIString();
        } catch (URISyntaxException error) {
            return null;
        }
    }

    private static int statusMessage(int status) {
        switch (status) {
            case 401:
            case 403:
                return R.string.deepseek_search_key_rejected;
            case 402:
                return R.string.deepseek_search_no_balance;
            case 408:
            case 504:
                return R.string.deepseek_search_timeout;
            case 429:
                return R.string.deepseek_search_rate_limit;
            default:
                return R.string.deepseek_search_http_failed;
        }
    }
}
