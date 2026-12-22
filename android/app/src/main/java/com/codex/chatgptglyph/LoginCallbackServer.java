package com.codex.chatgptglyph;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;

/** Loopback only; bounded headers, deadline, no credential logs, no external redirects. */
final class LoginCallbackServer implements AutoCloseable {
    interface Callback { void received(String code); void failed(String message); }
    private final ServerSocket server;
    private final BrowserAuthorization attempt;
    private volatile boolean closed;

    private final String packageName;
    LoginCallbackServer(String clientId, String packageName) throws IOException {
        this.packageName = packageName;
        server = new ServerSocket(1455, 8, InetAddress.getByName("127.0.0.1"));
        server.setSoTimeout(1000);
        attempt = new BrowserAuthorization(clientId, "http://localhost:1455/auth/callback");
    }
    BrowserAuthorization attempt() { return attempt; }

    void listen(Callback callback) {
        Thread thread = new Thread(() -> {
            long deadline = System.nanoTime() + 15L * 60 * 1_000_000_000;
            try {
                while (!closed && System.nanoTime() < deadline) {
                    try (Socket socket = server.accept()) {
                        socket.setSoTimeout(3000);
                        String request = headers(socket);
                        String[] line = request.split("\r\n", 2)[0].split(" ");
                        if (line.length != 3 || !line[0].equals("GET")) {
                            reply(socket, 400, "无效请求"); continue;
                        }
                        String code;
                        try { code = attempt.callback(line[1]); }
                        catch (BrowserAuthorization.Denied denied) {
                            reply(socket, 200, "已取消授权，请返回 App 重试。");
                            callback.failed(denied.getMessage()); return;
                        } catch (IOException invalid) {
                            reply(socket, 400, "回调校验未通过，请从 App 重新登录。"); continue;
                        }
                        // Finish on the serial account worker; browser never receives tokens.
                        callback.received(code);
                        reply(socket, 200, "授权已收到，正在完成登录。若未自动返回，请点击下方按钮。");
                        return;
                    } catch (SocketTimeoutException ignored) {
                        // Accept/read timeout doesn't extend the attempt's absolute deadline.
                    } catch (IOException malformed) {
                        if (closed) return;
                    }
                }
                if (!closed) callback.failed("网页登录已超时，请重新登录");
            } finally { close(); }
        }, "ChatGPTLoginCallback");
        thread.start();
    }

    private static String headers(Socket socket) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        long deadline = System.nanoTime() + 3_000_000_000L;
        int tail = 0;
        while (bytes.size() < 16_384) {
            if (System.nanoTime() >= deadline) throw new IOException("Request timed out");
            int value = socket.getInputStream().read();
            if (value < 0) throw new IOException("Incomplete request");
            bytes.write(value);
            tail = (tail << 8) | value;
            if (tail == 0x0d0a0d0a) return bytes.toString(StandardCharsets.US_ASCII.name());
        }
        throw new IOException("Request too large");
    }

    private void reply(Socket socket, int status, String message) throws IOException {
        String link = "intent://login-complete#Intent;scheme=chatgptglyph;package=" + packageName + ";end";
        String html = "<!doctype html><html lang=zh><meta charset=utf-8>"
                + "<meta name=viewport content='width=device-width,initial-scale=1'>"
                + "<title>AgentPal</title><body style='font:18px sans-serif;padding:32px'>"
                + "<h2>AgentPal</h2><p>" + message + "</p><p><a href='" + link
                + "'>返回 AgentPal / Return to AgentPal</a></p>"
                + (status == 200 ? "<script>location.replace('" + link + "')</script>" : "")
                + "</body></html>";
        byte[] body = html.getBytes(StandardCharsets.UTF_8);
        String head = "HTTP/1.1 " + status + (status == 200 ? " OK" : " Bad Request")
                + "\r\nContent-Type: text/html; charset=utf-8\r\nCache-Control: no-store\r\n"
                + "Referrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff\r\n"
                + "Content-Security-Policy: default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; frame-ancestors 'none'\r\n"
                + "Connection: close\r\nContent-Length: " + body.length + "\r\n\r\n";
        socket.getOutputStream().write(head.getBytes(StandardCharsets.US_ASCII));
        socket.getOutputStream().write(body);
        socket.getOutputStream().flush();
    }

    @Override public void close() {
        closed = true;
        try { server.close(); } catch (IOException ignored) { }
    }
}
