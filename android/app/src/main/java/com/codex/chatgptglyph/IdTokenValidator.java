package com.codex.chatgptglyph;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.spec.RSAPublicKeySpec;
import java.util.Base64;
import java.util.Collections;

final class IdTokenValidator {
    static void validate(String token, String client, String nonce, long now,
                         CodexProtocol.Transport transport) throws Exception {
        String[] parts = token.split("\\.", -1);
        if (parts.length != 3) throw new IOException("登录身份令牌格式无效");
        JSONObject header = decode(parts[0]);
        if (!"RS256".equals(header.optString("alg"))) throw new IOException("不支持的身份签名");
        String kid = header.getString("kid");
        CodexProtocol.Reply reply = transport.send(CodexProtocol.AUTH + "/.well-known/jwks.json",
                "GET", null, null, Collections.emptyMap());
        if (reply.status != 200) throw new IOException("无法验证官方登录签名，请重试");
        JSONArray keys = reply.json().getJSONArray("keys");
        boolean verified = false;
        for (int i = 0; i < keys.length(); i++) {
            JSONObject key = keys.getJSONObject(i);
            if (!kid.equals(key.optString("kid")) || !"RSA".equals(key.optString("kty"))) continue;
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initVerify(KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(
                    new BigInteger(1, Base64.getUrlDecoder().decode(key.getString("n"))),
                    new BigInteger(1, Base64.getUrlDecoder().decode(key.getString("e"))))));
            signature.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
            verified = signature.verify(Base64.getUrlDecoder().decode(parts[2]));
            if (verified) break;
        }
        if (!verified) throw new IOException("官方登录签名校验失败");
        JSONObject claims = decode(parts[1]);
        boolean audience = client.equals(claims.optString("aud"));
        JSONArray list = claims.optJSONArray("aud");
        if (list != null) for (int i = 0; i < list.length(); i++) audience |= client.equals(list.getString(i));
        if (!CodexProtocol.AUTH.equals(claims.optString("iss")) || !audience
                || claims.optLong("exp", 0) <= now / 1000
                || claims.optLong("iat", 0) > now / 1000 + 60
                || claims.optString("sub").isEmpty()
                || !MessageDigest.isEqual(nonce.getBytes(StandardCharsets.UTF_8),
                    claims.optString("nonce").getBytes(StandardCharsets.UTF_8)))
            throw new IOException("登录身份校验失败，请重新登录");
        if (list != null && list.length() > 1 && !client.equals(claims.optString("azp")))
            throw new IOException("登录客户端校验失败");
    }
    private static JSONObject decode(String value) throws Exception {
        return new JSONObject(new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8));
    }
}
