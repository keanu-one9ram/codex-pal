package com.codex.chatgptglyph;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import org.json.JSONObject;
import org.json.JSONArray;
import java.util.ArrayList;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;

/** One serial worker owns auth, refresh-token rotation, encrypted storage and usage fetches. */
final class CodexAccount implements QuotaProvider {
    private static volatile CodexAccount instance;
    static CodexAccount get(Context context) {
        if (instance == null) {
            synchronized (CodexAccount.class) {
                if (instance == null) instance = new CodexAccount(context.getApplicationContext());
            }
        }
        return instance;
    }
    private final Handler worker;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final EncryptedAccountStore store;
    private final CodexProtocol protocol = new CodexProtocol(new CodexHttpTransport(), BuildConfig.CODEX_CLIENT_ID);
    private final AtomicInteger generation = new AtomicInteger();
    private volatile Snapshot snapshot = new NotConnected().read();
    private volatile String message = "尚未登录 ChatGPT 账号";
    private volatile String userCode = "";
    private volatile String email = "";
    private volatile boolean loggedIn;
    private volatile boolean loginPending;
    private volatile boolean refreshing;
    private volatile String browserUrl = "";
    private volatile LoginCallbackServer callbackServer;
    private Runnable listener;
    private CodexProtocol.Session session;
    private CodexProtocol.Device device;
    private long loginDeadline;
    private long lastAttempt = -60_000L;
    private boolean observed;
    private boolean visible;
    private boolean autoRefreshAllowed = true;

    private CodexAccount(Context context) {
        store = new EncryptedAccountStore(context);
        HandlerThread thread = new HandlerThread("CodexAccount");
        thread.start();
        worker = new Handler(thread.getLooper());
        worker.post(this::load);
    }

    @Override public Snapshot read() { return snapshot; }
    String message() { return message; }
    String userCode() { return userCode; }
    String email() { return email; }
    boolean loggedIn() { return loggedIn; }
    boolean loginPending() { return loginPending; }
    boolean refreshing() { return refreshing; }
    boolean configured() { return !BuildConfig.CODEX_CLIENT_ID.isEmpty(); }
    String browserUrl() { return browserUrl; }
    void setListener(Runnable callback) {
        main.post(() -> { listener = callback; notifyChanged(); });
    }
    private void notifyChanged() {
        main.post(() -> { if (listener != null) listener.run(); });
    }

    void setObserved(boolean enabled) {
        worker.post(() -> {
            boolean becameObserved = enabled && !observed;
            observed = enabled;
            if (becameObserved) fetch(false);
            schedule();
        });
    }
    void setVisible(boolean enabled) {
        worker.post(() -> { visible = enabled; if (enabled) fetch(false); schedule(); });
    }
    void refreshNow() { worker.post(() -> fetch(true)); }

    void startBrowserLogin() {
        if (!configured() || loginPending || loggedIn) return;
        int epoch = generation.incrementAndGet();
        loginPending = true;
        message = "正在准备官方网页登录…";
        notifyChanged();
        worker.post(() -> {
            try {
                LoginCallbackServer server = new LoginCallbackServer(BuildConfig.CODEX_CLIENT_ID, BuildConfig.APPLICATION_ID);
                synchronized (generation) {
                    if (epoch != generation.get()) { server.close(); return; }
                    callbackServer = server;
                    browserUrl = server.attempt().url();
                    message = "请在官方网页完成登录和授权，完成后将自动读取配额";
                }
                server.listen(new LoginCallbackServer.Callback() {
                    @Override public void received(String code) {
                        worker.post(() -> completeBrowserLogin(epoch, server.attempt(), code));
                    }
                    @Override public void failed(String value) {
                        worker.post(() -> { if (epoch == generation.get()) endLogin(value); });
                    }
                });
                notifyChanged();
            } catch (Exception error) {
                if (epoch == generation.get()) endLogin(error instanceof java.net.BindException
                        ? "登录回调端口被占用，请关闭其他登录窗口，或使用备用验证码登录"
                        : errorMessage(error));
            }
        });
    }
    private void completeBrowserLogin(int epoch, BrowserAuthorization attempt, String code) {
        if (epoch != generation.get() || !loginPending) return;
        message = "授权已收到，正在安全连接账号…";
        notifyChanged();
        try {
            CodexProtocol.Session result = protocol.browserExchange(attempt, code, System.currentTimeMillis());
            acceptSession(epoch, result);
        } catch (Exception error) {
            if (epoch == generation.get()) endLogin(errorMessage(error));
        }
    }
    void startLogin() {
        if (!configured() || loginPending || loggedIn) return;
        int epoch = generation.incrementAndGet();
        loginPending = true;
        message = "正在获取登录验证码…";
        notifyChanged();
        worker.post(() -> {
            try {
                CodexProtocol.Device requested = protocol.start();
                if (epoch != generation.get()) return;
                device = requested;
                userCode = device.code;
                loginDeadline = SystemClock.elapsedRealtime() + 15 * 60_000L;
                message = "请在官方页面输入验证码并授权，然后返回此 App";
                notifyChanged();
                worker.postDelayed(() -> poll(epoch), device.intervalSeconds * 1000L);
            } catch (Exception error) {
                if (epoch != generation.get()) return;
                endLogin(errorMessage(error));
            }
        });
    }
    private void poll(int epoch) {
        if (epoch != generation.get() || !loginPending || device == null) return;
        if (SystemClock.elapsedRealtime() >= loginDeadline) {
            endLogin("验证码已过期，请重新登录");
            return;
        }
        try {
            CodexProtocol.Session result = protocol.poll(device, System.currentTimeMillis());
            if (epoch != generation.get()) return;
            if (result == null) {
                worker.postDelayed(() -> poll(epoch), device.intervalSeconds * 1000L);
                return;
            }
            acceptSession(epoch, result);
        } catch (Exception error) {
            if (epoch == generation.get()) endLogin(errorMessage(error));
        }
    }
    private void acceptSession(int epoch, CodexProtocol.Session result) throws Exception {
        synchronized (generation) {
            if (epoch != generation.get()) return;
            session = result;
            snapshot = new NotConnected().read();
            try { save(); }
            catch (Exception error) { session = null; throw error; }
            loggedIn = true;
            email = result.email;
            autoRefreshAllowed = true;
            endLogin("登录成功，正在读取 Codex 配额…");
        }
        fetch(true);
    }
    private void endLogin(String value) {
        loginPending = false;
        userCode = "";
        device = null;
        browserUrl = "";
        LoginCallbackServer server = callbackServer;
        callbackServer = null;
        if (server != null) server.close();
        message = value;
        notifyChanged();
    }
    void cancelLogin() {
        synchronized (generation) {
            generation.incrementAndGet();
            endLogin("已取消登录");
        }
    }
    void logout() {
        synchronized (generation) {
            generation.incrementAndGet();
            loggedIn = false;
            email = "";
            snapshot = new NotConnected().read();
            endLogin("已退出账号，本机登录凭据已清除");
        }
        worker.post(() -> {
            worker.removeCallbacks(refreshRunnable);
            session = null;
            store.clear();
        });
    }

    private void load() {
        int epoch = generation.get();
        try {
            JSONObject stored = store.load();
            if (stored == null || epoch != generation.get()) return;
            JSONObject tokens = stored.getJSONObject("session");
            session = new CodexProtocol.Session(tokens, null,
                    tokens.getString("client_id"), System.currentTimeMillis());
            JSONObject cached = stored.optJSONObject("quota");
            if (cached != null) {
                ArrayList<Window> windows = new ArrayList<>();
                JSONArray list = cached.getJSONArray("windows");
                for (int i = 0; i < list.length(); i++) {
                    JSONObject window = list.getJSONObject(i);
                    windows.add(new Window(window.getInt("minutes"),
                            window.isNull("used") ? null : window.getDouble("used"),
                            window.isNull("reset") ? null : window.getLong("reset")));
                }
                snapshot = new Snapshot(session.accountId, Connection.CONNECTED,
                        cached.getLong("fetched"), windows, readDailyCache(cached.optJSONObject("daily")));
            }
            loggedIn = true;
            email = session.email;
            message = "已登录，等待刷新配额";
        } catch (Exception error) {
            session = null;
            snapshot = new NotConnected().read();
            message = "无法解密已保存的登录，请重新登录";
        }
        notifyChanged();
    }
    private void save() throws Exception {
        if (session == null) return;
        JSONArray windows = new JSONArray();
        for (Window window : snapshot.windows) {
            windows.put(new JSONObject().put("minutes", window.durationMinutes)
                    .put("used", window.usedPercent == null ? JSONObject.NULL : window.usedPercent)
                    .put("reset", window.resetsAtSeconds == null ? JSONObject.NULL : window.resetsAtSeconds));
        }
        JSONObject payload = new JSONObject().put("session", session.stored());
        if (snapshot.connection == Connection.CONNECTED) {
            JSONObject quota = new JSONObject().put("fetched", snapshot.fetchedAtMillis)
                    .put("windows", windows);
            if (snapshot.dailyUsage != null) {
                quota.put("daily", new JSONObject().put("date", snapshot.dailyUsage.date)
                        .put("tokens", snapshot.dailyUsage.tokens)
                        .put("fetched", snapshot.dailyUsage.fetchedAtMillis));
            }
            payload.put("quota", quota);
        }
        store.save(payload);
    }

    private static DailyUsage readDailyCache(JSONObject cached) {
        if (cached == null) return null;
        try {
            return new DailyUsage(cached.getString("date"), cached.getLong("tokens"),
                    cached.getLong("fetched"));
        } catch (Exception invalid) { return null; }
    }
    private void fetch(boolean force) {
        if (session == null || !loggedIn || loginPending || refreshing) return;
        if (!force && (!autoRefreshAllowed || SystemClock.elapsedRealtime() - lastAttempt < 60_000L)) return;
        int epoch = generation.get();
        lastAttempt = SystemClock.elapsedRealtime();
        refreshing = true;
        notifyChanged();
        try {
            if (System.currentTimeMillis() >= session.expiresAt - 60_000L) rotate(epoch);
            if (epoch != generation.get()) return;
            Snapshot result;
            try {
                result = protocol.usage(session, System.currentTimeMillis());
            } catch (CodexProtocol.Failure failure) {
                if (!failure.loginRequired) throw failure;
                rotate(epoch);
                if (epoch != generation.get()) return;
                result = protocol.usage(session, System.currentTimeMillis());
            }
            DailyUsage daily = snapshot.dailyUsage;
            boolean dailyUnavailable = false;
            try {
                daily = protocol.dailyUsage(session, System.currentTimeMillis());
                dailyUnavailable = daily == null;
            } catch (Exception unavailable) {
                // A profile failure is independent of quota/auth. Preserve only a still-fresh cache.
                dailyUnavailable = true;
            }
            result = new Snapshot(result.accountId, result.connection, result.fetchedAtMillis,
                    result.windows, daily);
            synchronized (generation) {
                if (epoch != generation.get()) return;
                snapshot = result;
                save();
                message = result.windows.isEmpty() ? "已登录，但服务没有返回周期配额" : "配额已更新";
                if (dailyUnavailable) message += "；今日 token 用量暂不可用";
                autoRefreshAllowed = true;
            }
        } catch (Exception error) {
            if (epoch != generation.get()) return;
            message = errorMessage(error);
            if (error instanceof CodexProtocol.Failure && ((CodexProtocol.Failure) error).loginRequired) {
                loggedIn = false;
                session = null;
                snapshot = new Snapshot(null, Connection.EXPIRED, 0, Collections.emptyList());
                store.clear();
            } else if (error instanceof CodexProtocol.Failure) {
                int status = ((CodexProtocol.Failure) error).status;
                if (status == 403 || status == 404) autoRefreshAllowed = false;
            }
            // Network errors retain the last good snapshot; freshness rules hide stale values.
        } finally {
            refreshing = false;
            notifyChanged();
            schedule();
        }
    }
    private void rotate(int epoch) throws Exception {
        CodexProtocol.Session renewed = protocol.refresh(session, System.currentTimeMillis());
        synchronized (generation) {
            if (epoch != generation.get()) return;
            if (!renewed.accountId.equals(session.accountId)) {
                throw new CodexProtocol.Failure(401, "账户已变化，请重新登录", true);
            }
            session = renewed;
            save(); // Persist rotation before another request; sign-out can't race this commit.
        }
    }
    private final Runnable refreshRunnable = () -> fetch(false);
    private void schedule() {
        worker.removeCallbacks(refreshRunnable);
        if (session != null && loggedIn && autoRefreshAllowed && (observed || visible)) {
            long delay = Math.max(1_000L, 5 * 60_000L
                    - (SystemClock.elapsedRealtime() - lastAttempt));
            worker.postDelayed(refreshRunnable, delay);
        }
    }
    private static String errorMessage(Exception error) {
        if (error instanceof CodexProtocol.Failure) return error.getMessage();
        if (error instanceof java.net.SocketTimeoutException) return "连接超时，请检查手机网络后重试";
        if (error instanceof java.net.UnknownHostException) return "无法连接官方服务，请检查手机网络";
        if (error instanceof javax.net.ssl.SSLException) return "安全连接失败，请检查网络和系统时间";
        return "登录或配额读取失败，请检查网络后重试；若持续失败，请重新登录";
    }
}
