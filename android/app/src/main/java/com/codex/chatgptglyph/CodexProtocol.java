package com.codex.chatgptglyph;

import org.json.JSONObject;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/** Native HTTPS adapter for Codex device authorization and account usage. */
final class CodexProtocol {
    static final String AUTH = "https://auth.openai.com";
    static final String VERIFY = AUTH + "/codex/device";
    static final String USAGE = "https://chatgpt.com/backend-api/wham/usage";
    // Same compatibility backend used by the installed official Codex client.
    // This is not a public, stable HTTP contract; failure must not disable quota.
    static final String PROFILE = "https://chatgpt.com/backend-api/wham/profiles/me";
    interface Transport {
        Reply send(String url, String method, String contentType, String body,
                   Map<String, String> headers) throws IOException;
    }
    static final class Reply {
        final int status;
        final String body;
        Reply(int status, String body) { this.status = status; this.body = body; }
        JSONObject json() throws Exception { return new JSONObject(body); }
    }
    static final class Failure extends IOException {
        final int status;
        final boolean loginRequired;
        Failure(int status, String message, boolean loginRequired) {
            super(message); this.status = status; this.loginRequired = loginRequired;
        }
    }
    static final class Device {
        final String id, code;
        int intervalSeconds;
        Device(JSONObject json) throws Exception {
            id = json.getString("device_auth_id");
            code = json.optString("user_code", json.optString("usercode", ""));
            if (id.isEmpty() || code.isEmpty()) throw new IOException("授权响应缺少验证码");
            intervalSeconds = Math.max(5, Math.min(60, json.optInt("interval", 5)));
        }
    }
    static final class Session {
        final String access, refresh, idToken, accountId, email, clientId;
        final long expiresAt;
        Session(JSONObject json, Session previous, String clientId, long now) throws Exception {
            access = json.getString("access_token");
            if (access.isEmpty()) throw new IOException("授权响应缺少访问令牌");
            refresh = json.optString("refresh_token", previous == null ? "" : previous.refresh);
            idToken = json.optString("id_token", previous == null ? "" : previous.idToken);
            JSONObject identity = claims(idToken);
            JSONObject accessClaims = claims(access);
            String account = account(identity);
            if (account.isEmpty()) account = account(accessClaims);
            accountId = account.isEmpty() && previous != null ? previous.accountId : account;
            if (accountId.isEmpty()) throw new IOException("账号不包含 Codex 账户标识，请重新授权");
            email = identity.optString("email", previous == null ? "" : previous.email);
            this.clientId = clientId;
            long jwtExpiry = accessClaims.optLong("exp", 0) * 1000L;
            expiresAt = json.has("expires_at_ms") ? json.getLong("expires_at_ms")
                    : jwtExpiry > now ? jwtExpiry
                    : now + Math.max(60, json.optLong("expires_in", 3600)) * 1000L;
        }
        JSONObject stored() throws Exception {
            return new JSONObject().put("access_token", access).put("refresh_token", refresh)
                    .put("id_token", idToken).put("expires_at_ms", expiresAt)
                    .put("client_id", clientId);
        }
    }

    private final Transport transport;
    final String clientId;
    CodexProtocol(Transport transport, String clientId) {
        this.transport = transport; this.clientId = clientId;
    }
    Device start() throws Exception {
        if (clientId.isEmpty()) throw new IOException("此发布版本尚未配置登录客户端");
        Reply reply = postJson("/api/accounts/deviceauth/usercode",
                new JSONObject().put("client_id", clientId));
        check(reply, "获取登录验证码");
        return new Device(reply.json());
    }
    Session browserExchange(BrowserAuthorization attempt, String code, long now) throws Exception {
        LinkedHashMap<String, String> fields = new LinkedHashMap<>();
        fields.put("grant_type", "authorization_code");
        fields.put("client_id", attempt.clientId);
        fields.put("code", code);
        fields.put("redirect_uri", attempt.redirectUri);
        fields.put("code_verifier", attempt.verifier);
        Reply reply = token(fields);
        check(reply, "完成网页登录");
        JSONObject tokens = reply.json();
        IdTokenValidator.validate(tokens.getString("id_token"), attempt.clientId, attempt.nonce, now, transport);
        return new Session(tokens, null, attempt.clientId, now);
    }
    Session poll(Device device, long now) throws Exception {
        Reply reply = postJson("/api/accounts/deviceauth/token", new JSONObject()
                .put("device_auth_id", device.id).put("user_code", device.code));
        // These statuses mean pending in the current Codex device protocol.
        if (reply.status == 429) {
            device.intervalSeconds = Math.min(60, device.intervalSeconds + 5);
            return null;
        }
        if (reply.status == 403 || reply.status == 404) return null;
        check(reply, "等待登录授权");
        JSONObject code = reply.json();
        LinkedHashMap<String, String> fields = new LinkedHashMap<>();
        fields.put("grant_type", "authorization_code");
        fields.put("client_id", clientId);
        fields.put("code", code.getString("authorization_code"));
        fields.put("redirect_uri", AUTH + "/deviceauth/callback");
        fields.put("code_verifier", code.getString("code_verifier"));
        Reply tokens = token(fields);
        check(tokens, "完成登录");
        return new Session(tokens.json(), null, clientId, now);
    }
    Session refresh(Session previous, long now) throws Exception {
        if (previous.refresh.isEmpty()) throw new Failure(401, "登录已过期，请重新登录", true);
        LinkedHashMap<String, String> fields = new LinkedHashMap<>();
        fields.put("grant_type", "refresh_token");
        fields.put("client_id", previous.clientId);
        fields.put("refresh_token", previous.refresh);
        Reply reply = token(fields);
        check(reply, "刷新登录");
        return new Session(reply.json(), previous, previous.clientId, now);
    }
    QuotaProvider.Snapshot usage(Session session, long now) throws Exception {
        LinkedHashMap<String, String> headers = new LinkedHashMap<>();
        headers.put("Authorization", "Bearer " + session.access);
        headers.put("ChatGPT-Account-Id", session.accountId);
        Reply reply = transport.send(USAGE, "GET", null, null, headers);
        check(reply, "读取配额");
        JSONObject payload = reply.json();
        if (payload.has("account_id") && !payload.isNull("account_id")
                && !session.accountId.equals(payload.getString("account_id"))) {
            throw new IOException("配额账户与登录账户不一致，请重新登录");
        }
        return parseUsage(payload, session.accountId, now);
    }
    static QuotaProvider.Snapshot parseUsage(JSONObject payload, String accountId, long now) {
        ArrayList<QuotaProvider.Window> windows = new ArrayList<>();
        JSONObject rate = payload.optJSONObject("rate_limit");
        if (rate != null) {
            for (String name : new String[]{"primary_window", "secondary_window"}) {
                JSONObject window = rate.optJSONObject(name);
                if (window == null) continue;
                Double used = window.has("used_percent") && !window.isNull("used_percent")
                        ? window.optDouble("used_percent", Double.NaN) : null;
                int minutes = window.optInt("limit_window_seconds", 0) / 60;
                Long reset = window.has("reset_at") && !window.isNull("reset_at")
                        ? window.optLong("reset_at", 0) : null;
                windows.add(new QuotaProvider.Window(minutes, used, reset));
            }
        }
        return new QuotaProvider.Snapshot(accountId, QuotaProvider.Connection.CONNECTED, now, windows);
    }

    QuotaProvider.DailyUsage dailyUsage(Session session, long now) throws Exception {
        LinkedHashMap<String, String> headers = new LinkedHashMap<>();
        headers.put("Authorization", "Bearer " + session.access);
        headers.put("ChatGPT-Account-Id", session.accountId);
        Reply reply = transport.send(PROFILE, "GET", null, null, headers);
        check(reply, "读取今日用量");
        JSONObject payload = reply.json();
        if (payload.has("account_id") && !payload.isNull("account_id")
                && !session.accountId.equals(payload.getString("account_id"))) {
            throw new IOException("用量账户与登录账户不一致");
        }
        return parseDailyUsage(payload, now);
    }

    static QuotaProvider.DailyUsage parseDailyUsage(JSONObject payload, long now) {
        JSONObject stats = payload.optJSONObject("stats");
        if (stats == null) return null;
        org.json.JSONArray buckets = stats.optJSONArray("daily_usage_buckets");
        if (buckets == null) return null;
        String today = java.time.Instant.ofEpochMilli(now).atOffset(java.time.ZoneOffset.UTC)
                .toLocalDate().toString();
        QuotaProvider.DailyUsage result = null;
        for (int i = 0; i < buckets.length(); i++) {
            JSONObject bucket = buckets.optJSONObject(i);
            if (bucket == null || !today.equals(bucket.optString("start_date", ""))) continue;
            // Reject malformed, negative, fractional and duplicate buckets instead of making up zero.
            Object value = bucket.opt("tokens");
            if (!(value instanceof Number)) return null;
            try {
                long count = new java.math.BigDecimal(value.toString()).longValueExact();
                if (count < 0 || result != null) return null;
                result = new QuotaProvider.DailyUsage(today, count, now);
            } catch (ArithmeticException | NumberFormatException invalid) { return null; }
        }
        return result;
    }
    private Reply postJson(String path, JSONObject body) throws IOException {
        return transport.send(AUTH + path, "POST", "application/json", body.toString(),
                java.util.Collections.emptyMap());
    }
    private Reply token(Map<String, String> fields) throws IOException {
        StringBuilder body = new StringBuilder();
        for (Map.Entry<String, String> field : fields.entrySet()) {
            if (body.length() > 0) body.append('&');
            body.append(URLEncoder.encode(field.getKey(), StandardCharsets.UTF_8))
                    .append('=').append(URLEncoder.encode(field.getValue(), StandardCharsets.UTF_8));
        }
        return transport.send(AUTH + "/oauth/token", "POST",
                "application/x-www-form-urlencoded", body.toString(), java.util.Collections.emptyMap());
    }
    private static void check(Reply reply, String operation) throws Failure {
        if (reply.status >= 200 && reply.status < 300) return;
        boolean expired = reply.status == 401;
        String reason = "";
        try {
            JSONObject json = reply.json();
            String code = json.optString("error", "");
            if (code.equals("invalid_grant") || code.equals("invalid_token")) expired = true;
        } catch (Exception ignored) { /* Never expose a raw HTML/JSON body or tokens. */ }
        if (expired) reason = "登录失效，请重新登录";
        else if (reply.status == 403) reason = "服务拒绝访问，请检查账号权限或网络";
        else if (reply.status == 404) reason = "服务未开放此登录方式或接口已变化";
        else if (reply.status == 429) reason = "请求过于频繁，请稍后重试";
        else reason = "服务返回异常";
        throw new Failure(reply.status, operation + "失败（HTTP " + reply.status + "）：" + reason,
                expired);
    }
    static JSONObject claims(String jwt) {
        try {
            String[] parts = jwt.split("\\.");
            if (parts.length < 2) return new JSONObject();
            return new JSONObject(new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8));
        } catch (Exception ignored) { return new JSONObject(); }
    }
    private static String account(JSONObject claims) {
        JSONObject auth = claims.optJSONObject("https://api.openai.com/auth");
        return auth == null ? "" : auth.optString("chatgpt_account_id", "");
    }
}
