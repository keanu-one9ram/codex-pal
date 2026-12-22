package com.codex.chatgptglyph;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.IOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import javax.net.ssl.HttpsURLConnection;

/** Fixed HTTPS hosts only; no request/response logging or redirects with credentials. */
final class CodexHttpTransport implements CodexProtocol.Transport {
    @Override public CodexProtocol.Reply send(String address, String method, String contentType,
                                              String body, Map<String, String> headers) throws IOException {
        URL url = new URL(address);
        if (!url.getProtocol().equals("https") || !(url.getHost().equals("auth.openai.com")
                || url.getHost().equals("chatgpt.com"))) throw new IOException("不允许的授权主机");
        HttpsURLConnection connection = (HttpsURLConnection) url.openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(10_000);
            connection.setReadTimeout(20_000);
            connection.setRequestMethod(method);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("User-Agent", "ChatGPTGlyph/" + BuildConfig.VERSION_NAME + " (Android)");
            for (Map.Entry<String, String> header : headers.entrySet()) {
                connection.setRequestProperty(header.getKey(), header.getValue());
            }
            if (body != null) {
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", contentType);
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                connection.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream stream = connection.getOutputStream()) { stream.write(bytes); }
            }
            int status = connection.getResponseCode();
            InputStream input = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
            if (input == null) return new CodexProtocol.Reply(status, "{}");
            try (InputStream stream = input; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096];
                int count;
                while ((count = stream.read(buffer)) != -1) {
                    if (output.size() + count > 1_048_576) throw new IOException("响应数据过大");
                    output.write(buffer, 0, count);
                }
                return new CodexProtocol.Reply(status, output.toString(StandardCharsets.UTF_8));
            }
        } finally { connection.disconnect(); }
    }
}
