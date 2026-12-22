package com.codex.chatgptglyph;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/** One ephemeral, PKCE-bound browser attempt. Never persisted or logged. */
final class BrowserAuthorization {
    final String state = random();
    final String nonce = random();
    final String verifier = random();
    final String clientId;
    final String redirectUri;

    BrowserAuthorization(String clientId, String redirectUri) {
        this.clientId = clientId;
        this.redirectUri = redirectUri;
    }

    String url() throws Exception {
        if (clientId.isEmpty()) throw new IOException("此版本尚未配置登录客户端");
        Map<String, String> query = new LinkedHashMap<>();
        query.put("response_type", "code");
        query.put("client_id", clientId);
        query.put("redirect_uri", redirectUri);
        query.put("scope", "openid profile email offline_access");
        query.put("state", state);
        query.put("nonce", nonce);
        query.put("code_challenge_method", "S256");
        query.put("code_challenge", Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII))));
        query.put("id_token_add_organizations", "true");
        query.put("codex_cli_simplified_flow", "true");
        query.put("originator", "chatgpt_glyph");
        return CodexProtocol.AUTH + "/oauth/authorize?" + form(query);
    }

    String callback(String target) throws IOException {
        try {
            URI uri = URI.create(target);
            if (uri.isAbsolute() || !"/auth/callback".equals(uri.getPath()) || uri.getRawFragment() != null)
                throw new IOException("回调路径无效");
            Map<String, String> query = new LinkedHashMap<>();
            String raw = uri.getRawQuery();
            if (raw == null) throw new IOException("缺少登录回调");
            for (String part : raw.split("&")) {
                String[] pair = part.split("=", 2);
                String key = URLDecoder.decode(pair[0], StandardCharsets.UTF_8);
                String value = pair.length < 2 ? "" : URLDecoder.decode(pair[1], StandardCharsets.UTF_8);
                if (query.put(key, value) != null) throw new IOException("重复的回调参数");
            }
            if (!MessageDigest.isEqual(state.getBytes(StandardCharsets.UTF_8),
                    query.getOrDefault("state", "").getBytes(StandardCharsets.UTF_8)))
                throw new IOException("登录回调校验失败，请重新登录");
            if (query.containsKey("error")) throw new Denied();
            String code = query.getOrDefault("code", "");
            if (code.isEmpty() || code.length() > 4096) throw new IOException("缺少有效授权码");
            return code;
        } catch (IllegalArgumentException error) {
            throw new IOException("登录回调格式无效");
        }
    }

    static final class Denied extends IOException {
        Denied() { super("已取消官方授权，可重新登录"); }
    }

    static String form(Map<String, String> fields) {
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, String> entry : fields.entrySet()) {
            if (out.length() > 0) out.append('&');
            out.append(URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8)).append('=')
                    .append(URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8));
        }
        return out.toString();
    }

    private static String random() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
