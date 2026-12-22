package com.codex.chatgptglyph;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Account quota only; no dependency on rendering or a particular auth transport. */
interface QuotaProvider {
    Snapshot read();

    enum Connection { NOT_CONNECTED, CONNECTED, EXPIRED, ERROR }

    /** Service daily bucket, matched by UTC date; never inferred from quota changes. */
    final class DailyUsage {
        final String date;
        final long tokens;
        final long fetchedAtMillis;

        DailyUsage(String date, long tokens, long fetchedAtMillis) {
            this.date = date;
            this.tokens = tokens;
            this.fetchedAtMillis = fetchedAtMillis;
        }

        Long today(long now) {
            if (tokens < 0 || fetchedAtMillis <= 0 || now < fetchedAtMillis
                    || now - fetchedAtMillis >= Snapshot.MAX_AGE_MS) return null;
            String today = java.time.Instant.ofEpochMilli(now).atOffset(java.time.ZoneOffset.UTC)
                    .toLocalDate().toString();
            return today.equals(date) ? tokens : null;
        }
    }

    final class Window {
        final int durationMinutes;
        final Double usedPercent;
        final Long resetsAtSeconds;

        Window(int durationMinutes, Double usedPercent, Long resetsAtSeconds) {
            this.durationMinutes = durationMinutes;
            this.usedPercent = usedPercent;
            this.resetsAtSeconds = resetsAtSeconds;
        }

        Integer remaining(long nowMillis, long fetchedAtMillis) {
            if (usedPercent == null || !Double.isFinite(usedPercent)
                    || durationMinutes <= 0 || fetchedAtMillis <= 0
                    || nowMillis < fetchedAtMillis
                    || nowMillis - fetchedAtMillis >= Snapshot.MAX_AGE_MS
                    || (resetsAtSeconds != null && nowMillis / 1000 >= resetsAtSeconds)) {
                return null;
            }
            return (int) Math.round(Math.max(0, Math.min(100, 100 - usedPercent)));
        }
    }

    final class Snapshot {
        static final long MAX_AGE_MS = 15 * 60_000L;
        final String accountId;
        final Connection connection;
        final long fetchedAtMillis;
        final List<Window> windows;
        final DailyUsage dailyUsage;

        Snapshot(String accountId, Connection connection, long fetchedAtMillis,
                 List<Window> windows) {
            this(accountId, connection, fetchedAtMillis, windows, null);
        }

        Snapshot(String accountId, Connection connection, long fetchedAtMillis,
                 List<Window> windows, DailyUsage dailyUsage) {
            this.accountId = accountId;
            this.connection = connection;
            this.fetchedAtMillis = fetchedAtMillis;
            this.dailyUsage = dailyUsage;
            ArrayList<Window> sorted = new ArrayList<>();
            for (Window window : windows) {
                if (window != null) sorted.add(window);
            }
            sorted.sort(Comparator.comparingInt(w -> w.durationMinutes));
            this.windows = java.util.Collections.unmodifiableList(
                    new ArrayList<>(sorted.subList(0, Math.min(2, sorted.size()))));
        }

        Integer remaining(int index, long nowMillis) {
            if (connection != Connection.CONNECTED || index >= windows.size()) return null;
            return windows.get(index).remaining(nowMillis, fetchedAtMillis);
        }

        Long todayTokens(long now) {
            return connection == Connection.CONNECTED && dailyUsage != null ? dailyUsage.today(now) : null;
        }

        long expiresAtMillis(long nowMillis) {
            long expiry = fetchedAtMillis + MAX_AGE_MS;
            for (Window window : windows) {
                if (window.resetsAtSeconds != null
                        && window.resetsAtSeconds > nowMillis / 1000) {
                    expiry = Math.min(expiry, window.resetsAtSeconds * 1000L);
                }
            }
            return expiry;
        }
    }

    /** Safe state for signed-out accounts and development previews. */
    final class NotConnected implements QuotaProvider {
        @Override public Snapshot read() {
            return new Snapshot(null, Connection.NOT_CONNECTED, 0,
                    java.util.Collections.emptyList());
        }
    }
}
