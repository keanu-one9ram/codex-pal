package com.codex.chatgptglyph;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;

/** Foreground sensor access only while the selected Toy requests idle-text rotation. */
public final class GlyphOrientationService extends Service implements SensorEventListener {
    private static final int NOTIFICATION_ID = 7401;
    private static final String CHANNEL = "glyph_text_rotation";
    private final HandlerThread thread = new HandlerThread("GlyphTextDirection");
    private Handler handler;
    private SensorManager sensors;
    private Sensor gravity;
    private Sensor tilt;
    private PowerManager.WakeLock settleLock;
    private SharedPreferences preferences;
    private MatrixOrientation orientation;
    private boolean listening;
    private boolean stopping;
    private boolean foregroundReady;
    private int events;
    private long lastDiagnostic;

    @Override public void onCreate() {
        super.onCreate();
        preferences = getSharedPreferences("status", MODE_PRIVATE);
        orientation = new MatrixOrientation(preferences.getInt("text_rotation_quarter", 0));
        sensors = getSystemService(SensorManager.class);
        gravity = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY, true);
        if (gravity == null) gravity = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY);
        if (gravity == null) gravity = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER, true);
        if (gravity == null) gravity = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        // Select by the standard string type, without hidden API constants or vendor IDs.
        for (Sensor sensor : sensors.getSensorList(Sensor.TYPE_ALL)) {
            if (sensor.isWakeUpSensor() && "android.sensor.tilt_detector".equals(sensor.getStringType())) {
                tilt = sensor;
                break;
            }
        }
        PowerManager power = getSystemService(PowerManager.class);
        settleLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ChatGPTGlyph:DirectionSettle");
        settleLock.setReferenceCounted(false);
        thread.start();
        handler = new Handler(thread.getLooper());
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(CHANNEL,
                getString(R.string.rotate_title), NotificationManager.IMPORTANCE_LOW));
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pending = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_hammer).setContentTitle(getString(R.string.rotate_title))
                .setContentText(getString(R.string.rotate_info))
                .setContentIntent(pending).setOngoing(true).setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_SERVICE).build();
        try {
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, notification,
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else startForeground(NOTIFICATION_ID, notification);
            foregroundReady = true;
        } catch (RuntimeException denied) {
            preferences.edit().putString("rotation_status", "无法启动方向服务，请打开 App 重试").apply();
            stopSelf();
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        boolean valid = preferences.getBoolean("feature_enabled", true)
                && preferences.getBoolean("text_auto_rotate", true)
                && preferences.getBoolean("toy_selected", false);
        if (!foregroundReady || !valid || intent == null) { stopSelf(); return START_NOT_STICKY; }
        boolean wanted = intent.getBooleanExtra("sensing", false);
        handler.post(() -> setListening(wanted));
        return START_NOT_STICKY;
    }

    private void setListening(boolean wanted) {
        if (stopping || listening == wanted) return;
        if (!wanted) {
            sensors.unregisterListener(this);
            listening = false;
            orientation.resetSamples();
            if (settleLock.isHeld()) settleLock.release();
            preferences.edit().putBoolean("rotation_listening", false)
                    .putString("rotation_status", "活动图案期间暂停").apply();
            return;
        }
        if (gravity == null || !sensors.registerListener(this, gravity, 200_000, handler)) {
            preferences.edit().putString("rotation_status", "方向传感器不可用").apply();
            return;
        }
        listening = true;
        boolean wakeTilt = tilt != null && sensors.registerListener(this, tilt,
                SensorManager.SENSOR_DELAY_NORMAL, handler);
        if (!gravity.isWakeUpSensor()) settleLock.acquire(2000);
        preferences.edit().putBoolean("rotation_listening", true)
                .putBoolean("rotation_wake_sensor", gravity.isWakeUpSensor() || wakeTilt)
                .putString("rotation_status", gravity.isWakeUpSensor() ? "熄屏方向监听中"
                        : wakeTilt ? "倾斜唤醒辅助监听中" : "仅在处理器唤醒时更新方向")
                .putString("rotation_sensor", gravity.getName()).apply();
    }

    @Override public void onSensorChanged(SensorEvent event) {
        if (!listening || stopping) return;
        if (event.sensor == tilt) {
            // Only a short settling burst after a real movement, never a permanent wake lock.
            if (!gravity.isWakeUpSensor()) settleLock.acquire(2000);
            return;
        }
        if (event.values.length < 3) return;
        long age = SystemClock.elapsedRealtimeNanos() - event.timestamp;
        if (age < 0 || age > 2_000_000_000L) return; // Ignore buffered pre-suspend orientation.
        boolean changed = orientation.sample(event.values[0], event.values[1], event.values[2],
                event.timestamp / 1_000_000L);
        events++;
        long now = SystemClock.elapsedRealtime();
        if (changed || now - lastDiagnostic >= 1000) {
            lastDiagnostic = now;
            preferences.edit().putInt("rotation_sensor_events", events)
                    .putLong("rotation_sensor_at_elapsed", now)
                    .putBoolean("rotation_screen_off", !getSystemService(PowerManager.class).isInteractive())
                    .apply();
        }
        if (changed) GlyphMatrixController.get(this).setTextRotation(orientation.quarter());
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }
    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        handler.post(() -> {
            stopping = true;
            sensors.unregisterListener(this);
            if (settleLock.isHeld()) settleLock.release();
            listening = false;
            preferences.edit().putBoolean("rotation_listening", false)
                    .putString("rotation_status", "已停止").apply();
            thread.quitSafely();
        });
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }
}
