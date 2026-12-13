package local.seransate;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLException;

final class DeepSeekAccount {
    private static final String BALANCE_URL = "https://api.deepseek.com/user/balance";
    private static final int CONNECT_TIMEOUT_MS = 8000;
    private static final int READ_TIMEOUT_MS = 10000;
    private static final int MAX_RESPONSE_BYTES = 32 * 1024;
    private static final Pattern AMOUNT = Pattern.compile("-?[0-9]{1,30}(\\.[0-9]{1,18})?");

    private DeepSeekAccount() {}

    static boolean supports(String endpoint) {
        return endpoint != null && AnalysisProvider.sameEndpointOrigin(endpoint, BALANCE_URL);
    }

    static JSONObject fetch(Context context, AnalysisProvider.Profile profile) {
        if (!supports(profile.endpoint)) {
            return error(context.getString(R.string.account_balance_unsupported));
        }
        String key = profile.apiKey;
        if (key.isEmpty()) {
            return error(context.getString(R.string.deepseek_key_required));
        }
        if (key.length() > 4096 || key.indexOf('\r') >= 0 || key.indexOf('\n') >= 0) {
            return error(context.getString(R.string.deepseek_key_invalid));
        }

        HttpsURLConnection connection = null;
        try {
            // Only this fixed endpoint can receive the key. Redirects must stay disabled.
            connection = (HttpsURLConnection) new URL(BALANCE_URL).openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setRequestMethod("GET");
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("Authorization", "Bearer " + key);

            int status = connection.getResponseCode();
            if (status == HttpURLConnection.HTTP_UNAUTHORIZED
                    || status == HttpURLConnection.HTTP_FORBIDDEN) {
                return error(context.getString(R.string.account_balance_key_rejected));
            }
            if (status != HttpURLConnection.HTTP_OK) {
                return error(context.getString(R.string.account_balance_unavailable));
            }
            try (InputStream input = connection.getInputStream()) {
                return parseBalance(readBody(input));
            }
        } catch (SocketTimeoutException ex) {
            return error(context.getString(R.string.account_balance_timeout));
        } catch (SSLException ex) {
            return error(context.getString(R.string.account_balance_tls));
        } catch (JSONException ex) {
            return error(context.getString(R.string.account_balance_read_failed));
        } catch (IOException | RuntimeException ex) {
            return error(context.getString(R.string.account_balance_connection));
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static String readBody(InputStream input) throws IOException, JSONException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int read;
        while ((read = input.read(buffer)) != -1) {
            if (body.size() + read > MAX_RESPONSE_BYTES) {
                throw new JSONException("Balance response exceeds limit");
            }
            body.write(buffer, 0, read);
        }
        return new String(body.toByteArray(), StandardCharsets.UTF_8);
    }

    private static JSONObject parseBalance(String body) throws JSONException {
        JSONObject response = new JSONObject(body);
        Object available = response.get("is_available");
        if (!(available instanceof Boolean)) {
            throw new JSONException("Invalid availability");
        }
        JSONArray source = response.getJSONArray("balance_infos");
        JSONArray balances = new JSONArray();
        for (int index = 0; index < source.length(); index++) {
            JSONObject entry = source.getJSONObject(index);
            Object currency = entry.get("currency");
            Object amount = entry.get("total_balance");
            if ((!"CNY".equals(currency) && !"USD".equals(currency))
                    || !(amount instanceof String) || !AMOUNT.matcher((String) amount).matches()) {
                throw new JSONException("Invalid balance entry");
            }
            balances.put(new JSONObject().put("currency", currency).put("amount", amount));
        }
        return new JSONObject().put("available", available).put("balances", balances)
                .put("checkedAt", System.currentTimeMillis());
    }

    private static JSONObject error(String message) {
        try {
            return new JSONObject().put("error", message);
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
