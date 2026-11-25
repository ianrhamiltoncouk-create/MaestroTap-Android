package com.maestrotap.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import java.util.List;

import io.flic.flic2libandroid.BatteryLevel;
import io.flic.flic2libandroid.Flic2Button;
import io.flic.flic2libandroid.Flic2ButtonListener;
import io.flic.flic2libandroid.Flic2Manager;

public class Flic2SampleService extends Service {
    public static final String ACTION_REFRESH_FLIC = "com.maestrotap.app.action.REFRESH_FLIC";
    public static final String ACTION_REFRESH_FLIC_BUTTON = "com.maestrotap.app.action.REFRESH_FLIC_BUTTON";
    public static final String EXTRA_FLIC_ADDRESS = "flic_address";
    private static final int SERVICE_NOTIFICATION_ID = 123;
    private final String NOTIFICATION_CHANNEL_ID = "Notification_Channel_Flic2SampleService";
    private final CharSequence NOTIFICATION_CHANNEL_NAME = "Flic2Sample";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private static final int MAX_AUTOMATIC_RECONNECT_ATTEMPTS = 3;
    private static final long RECONNECT_WATCHDOG_DELAY_MS = 10_000L;
    private boolean manualRefreshInProgress;
    private boolean startupReconnectPerformed;
    private int automaticReconnectAttempts;

    @Override
    public void onCreate() {
        super.onCreate();

        try {
            Intent notificationIntent = new Intent(this, MainActivity.class);
            PendingIntent contentIntent = PendingIntent.getActivity(this, 0, notificationIntent, PendingIntent.FLAG_CANCEL_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                NotificationChannel mChannel = new NotificationChannel(NOTIFICATION_CHANNEL_ID, NOTIFICATION_CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW);
                NotificationManager notificationManager = (NotificationManager) this.getSystemService(Context.NOTIFICATION_SERVICE);
                notificationManager.createNotificationChannel(mChannel);
            }
            Notification notification = buildNotification("Flic service starting; no button ready yet");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(SERVICE_NOTIFICATION_ID, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            } else {
                startForeground(SERVICE_NOTIFICATION_ID, notification);
            }
        } catch (Exception e) {
            Log.e("Flic2SampleService", "Error in onCreate: ", e);
        }
        FlicDiagnostics.record(this, "service created; phoneBattery=" + getPhoneBatteryPercent() + "%");
    }

    private Notification buildNotification(String status) {
        Intent notificationIntent = new Intent(this, MainActivity.class);
        PendingIntent contentIntent = PendingIntent.getActivity(this, 0, notificationIntent,
                PendingIntent.FLAG_CANCEL_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(getApplicationContext(), NOTIFICATION_CHANNEL_ID)
                .setContentTitle("MaestroTap Flic controls")
                .setContentText(status)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentIntent(contentIntent)
                .setOngoing(true)
                .build();
    }

    private void updateNotification() {
        Flic2Manager manager = Flic2Manager.getInstance();
        int total = manager == null ? 0 : manager.getButtons().size();
        int ready = 0;
        if (manager != null) for (Flic2Button b : manager.getButtons()) {
            if (b.getConnectionState() == Flic2Button.CONNECTION_STATE_CONNECTED_READY) ready++;
        }
        String text = total == 0 ? "No paired Flic buttons" : ready + " of " + total + " Flic buttons connected";
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(SERVICE_NOTIFICATION_ID, buildNotification(text));
    }

    private int getPhoneBatteryPercent() {
        android.content.Intent battery = registerReceiver(null, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (battery == null) return -1;
        int level = battery.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1);
        int scale = battery.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100);
        return scale > 0 ? level * 100 / scale : -1;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) intent = new Intent();
        Log.d("Flic2SampleService", "onStartCommand");
        try {
            Flic2Manager manager = Flic2Manager.getInstance();
            if (manager != null) {
                List<Flic2Button> buttons = manager.getButtons();
                boolean isRefresh = ACTION_REFRESH_FLIC.equals(intent.getAction());
                boolean isSingleRefresh = ACTION_REFRESH_FLIC_BUTTON.equals(intent.getAction());
                boolean isStartupReconnect = !isRefresh && !isSingleRefresh && !startupReconnectPerformed;
                if (isStartupReconnect) startupReconnectPerformed = true;
                SharedPreferences flicPrefs = getSharedPreferences("flic_actions", Context.MODE_PRIVATE);
                Log.d("Flic2SampleService", "Found " + buttons.size() + " buttons");
                List<Flic2Button> enabledButtons = new java.util.ArrayList<>();
                for (Flic2Button button : buttons) {
                    button.removeListener(buttonListener); // Avoid duplicates
                    button.addListener(buttonListener);
                    boolean disabled = flicPrefs.getBoolean("disabled_" + button.getBdAddr(), false);
                    if (disabled) {
                        button.disconnectOrAbortPendingConnection();
                    } else {
                        enabledButtons.add(button);
                    }
                    if (!disabled && !isRefresh && !isSingleRefresh && !isStartupReconnect
                            && button.getConnectionState() == Flic2Button.CONNECTION_STATE_DISCONNECTED) {
                        button.connect();
                    }
                }
                if (isRefresh) {
                    automaticReconnectAttempts = 0;
                    refreshConnections(enabledButtons, "manual refresh");
                } else if (isSingleRefresh) {
                    String address = intent.getStringExtra(EXTRA_FLIC_ADDRESS);
                    Flic2Button selected = null;
                    for (Flic2Button button : enabledButtons) {
                        if (button.getBdAddr().equals(address)) {
                            selected = button;
                            break;
                        }
                    }
                    if (selected != null) {
                        refreshConnections(java.util.Collections.singletonList(selected), "individual refresh");
                    } else {
                        FlicDiagnostics.record(this, "individual refresh ignored: button unavailable or disabled");
                    }
                } else if (isStartupReconnect && !enabledButtons.isEmpty()) {
                    // A restored SDK button can remain in CONNECTING indefinitely
                    // on some Android 9 Bluetooth stacks. Preserve buttons that
                    // are already ready, and reset only the stalled connections.
                    List<Flic2Button> stalledButtons = new java.util.ArrayList<>();
                    for (Flic2Button button : enabledButtons) {
                        if (button.getConnectionState() != Flic2Button.CONNECTION_STATE_CONNECTED_READY) {
                            stalledButtons.add(button);
                        }
                    }
                    if (!stalledButtons.isEmpty()) {
                        refreshConnections(stalledButtons, "automatic startup reconnect");
                    }
                }
                updateNotification();
            }
        } catch (Exception e) {
            Log.e("Flic2SampleService", "Error in onStartCommand: ", e);
        }
        return START_STICKY;
    }

    private void refreshConnections(List<Flic2Button> buttons, String reason) {
        if (manualRefreshInProgress) {
            FlicDiagnostics.record(this, "refresh ignored: already in progress");
            return;
        }
        manualRefreshInProgress = true;
        FlicDiagnostics.record(this, reason + " started for " + buttons.size() + " button(s)");
        for (Flic2Button button : buttons) button.disconnectOrAbortPendingConnection();
        handler.postDelayed(() -> {
            connectSequentially(new java.util.ArrayList<>(buttons), 0, reason);
        }, 2000);
    }

    private void connectSequentially(List<Flic2Button> buttons, int index, String reason) {
        if (index >= buttons.size()) {
            manualRefreshInProgress = false;
            FlicDiagnostics.record(this, reason + " finished requesting " + buttons.size() + " connection(s)");
            updateNotification();
            scheduleReconnectWatchdog(reason);
            return;
        }

        Flic2Button button = buttons.get(index);
        try {
            button.connect();
            FlicDiagnostics.record(this, reason + " connection " + (index + 1) + "/" + buttons.size()
                    + " requested for " + describe(button));
        } catch (Exception e) {
            Log.e("Flic2SampleService", "Could not request staged Flic connection", e);
        }

        // Huawei's Android 9 GATT stack becomes unreliable when several client
        // registrations and service discoveries start together. Give each Flic
        // enough time to reach READY before registering the next client.
        handler.postDelayed(() -> connectSequentially(buttons, index + 1, reason), 4000);
    }

    private void scheduleReconnectWatchdog(String previousReason) {
        handler.postDelayed(() -> {
            if (manualRefreshInProgress) return;

            Flic2Manager manager = Flic2Manager.getInstance();
            if (manager == null) return;

            SharedPreferences prefs = getSharedPreferences("flic_actions", Context.MODE_PRIVATE);
            List<Flic2Button> stalled = new java.util.ArrayList<>();
            for (Flic2Button button : manager.getButtons()) {
                boolean disabled = prefs.getBoolean("disabled_" + button.getBdAddr(), false);
                if (!disabled && button.getConnectionState() != Flic2Button.CONNECTION_STATE_CONNECTED_READY) {
                    stalled.add(button);
                }
            }

            if (stalled.isEmpty()) {
                automaticReconnectAttempts = 0;
                FlicDiagnostics.record(this, previousReason + " verified: all enabled buttons ready");
                return;
            }

            if (automaticReconnectAttempts >= MAX_AUTOMATIC_RECONNECT_ATTEMPTS) {
                FlicDiagnostics.record(this, "automatic reconnect paused after "
                        + automaticReconnectAttempts + " retries; " + stalled.size() + " button(s) still not ready");
                updateNotification();
                return;
            }

            automaticReconnectAttempts++;
            refreshConnections(stalled, "automatic retry " + automaticReconnectAttempts);
        }, RECONNECT_WATCHDOG_DELAY_MS);
    }

    private void scheduleReconnectAfterUnexpectedDisconnect(Flic2Button button) {
        handler.postDelayed(() -> {
            if (manualRefreshInProgress ||
                    button.getConnectionState() == Flic2Button.CONNECTION_STATE_CONNECTED_READY) return;

            SharedPreferences prefs = getSharedPreferences("flic_actions", Context.MODE_PRIVATE);
            if (prefs.getBoolean("disabled_" + button.getBdAddr(), false)) return;
            if (automaticReconnectAttempts >= MAX_AUTOMATIC_RECONNECT_ATTEMPTS) return;

            automaticReconnectAttempts++;
            refreshConnections(
                    java.util.Collections.singletonList(button),
                    "disconnect recovery " + automaticReconnectAttempts
            );
        }, 3_000L);
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        super.onTaskRemoved(rootIntent);
        FlicDiagnostics.record(this, "app task removed; keeping Flic service active");
    }

    private final Flic2ButtonListener buttonListener = new Flic2ButtonListener() {
        @Override
        public void onConnect(Flic2Button button) {
            FlicDiagnostics.record(Flic2SampleService.this, "connected " + describe(button));
            updateNotification();
        }

        @Override
        public void onReady(Flic2Button button, long timestamp) {
            FlicDiagnostics.record(Flic2SampleService.this, "ready " + describe(button));
            warnIfBatteryLow(button, button.getLastKnownBatteryLevel());
            updateNotification();
        }

        @Override
        public void onDisconnect(Flic2Button button) {
            FlicDiagnostics.record(Flic2SampleService.this, "disconnected " + describe(button));
            updateNotification();
            scheduleReconnectAfterUnexpectedDisconnect(button);
        }

        @Override
        public void onFailure(Flic2Button button, int errorCode, int subCode) {
            FlicDiagnostics.record(Flic2SampleService.this, "failure " + describe(button)
                    + " error=" + errorCode + " subCode=" + subCode);
        }

        @Override
        public void onBatteryLevelUpdated(Flic2Button button, BatteryLevel level) {
            FlicDiagnostics.record(Flic2SampleService.this, "battery " + describe(button)
                    + " percent=" + level.getEstimatedPercentage() + " voltage=" + level.getVoltage());
            warnIfBatteryLow(button, level);
        }
        @Override
        public void onButtonSingleOrDoubleClickOrHold(
                Flic2Button button,
                boolean wasQueued,
                boolean lastQueued,
                long timestamp,
                boolean isSingleClick,
                boolean isDoubleClick,
                boolean isHold
        ) {
            if (isSingleClick) {
                executeActionForEvent(button, "SINGLE_CLICK");
            } else if (isDoubleClick) {
                executeActionForEvent(button, "DOUBLE_CLICK");
            } else if (isHold) {
                executeActionForEvent(button, "HOLD");
            }
        }

        private void executeActionForEvent(Flic2Button button, String eventName) {
            SharedPreferences prefs = getSharedPreferences("flic_actions", Context.MODE_PRIVATE);
            
            // Check if this specific button is globally disabled within the app
            String disabledKey = "disabled_" + button.getBdAddr();
            if (prefs.getBoolean(disabledKey, false)) {
                Log.d("Flic2SampleService", "Ignoring event for disabled button: " + button.getName());
                return;
            }

            String key = button.getBdAddr() + "_" + eventName;
            String actionName = prefs.getString(key, "NONE");
            Log.d("Flic2SampleService", "Button event: " + eventName + ", Action: " + actionName);
            FlicAction action = FlicAction.valueOf(actionName);

            switch (action) {
                case VOLUME_UP:
                    adjustVolume(AudioManager.ADJUST_RAISE);
                    break;
                case VOLUME_DOWN:
                    adjustVolume(AudioManager.ADJUST_LOWER);
                    break;
                case STOP:
                    Intent stopIntent = new Intent(Flic2SampleService.this, MusicService.class);
                    stopIntent.setAction(MusicService.ACTION_STOP);
                    androidx.core.content.ContextCompat.startForegroundService(Flic2SampleService.this, stopIntent);
                    break;
                case PLAY_PAUSE:
                    Intent playPauseIntent = new Intent(Flic2SampleService.this, MusicService.class);
                    playPauseIntent.setAction(MusicService.ACTION_PLAY_PAUSE);
                    androidx.core.content.ContextCompat.startForegroundService(Flic2SampleService.this, playPauseIntent);
                    break;
                case SKIP_FORWARD:
                    Intent nextIntent = new Intent(Flic2SampleService.this, MusicService.class);
                    nextIntent.setAction(MusicService.ACTION_NEXT);
                    androidx.core.content.ContextCompat.startForegroundService(Flic2SampleService.this, nextIntent);
                    break;
                case SKIP_BACKWARD:
                    Intent prevIntent = new Intent(Flic2SampleService.this, MusicService.class);
                    prevIntent.setAction(MusicService.ACTION_PREV);
                    androidx.core.content.ContextCompat.startForegroundService(Flic2SampleService.this, prevIntent);
                    break;
                case NONE:
                default:
                    break;
            }
        }
    };

    private String describe(Flic2Button button) {
        return button.getName() + " [" + button.getBdAddr() + "] state=" + button.getConnectionState();
    }

    private void warnIfBatteryLow(Flic2Button button, BatteryLevel level) {
        if (level != null && level.getEstimatedPercentage() <= 20) {
            FlicDiagnostics.record(this, "LOW FLIC BATTERY " + button.getName() + " percent=" + level.getEstimatedPercentage());
            Toast.makeText(this, "Low Flic battery: " + button.getName() + " (" + level.getEstimatedPercentage() + "%)", Toast.LENGTH_LONG).show();
        }
    }

    private void adjustVolume(int direction) {
        AudioManager audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI);
    }

    @Override
    public IBinder onBind(Intent intent) {
        throw new UnsupportedOperationException("Not implemented");
    }

    public static class BootUpReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            Flic2Manager manager = Flic2Manager.getInstance();
            if (manager != null && !manager.getButtons().isEmpty()) {
                FlicDiagnostics.record(context, "boot completed; starting Flic service");
                ContextCompat.startForegroundService(context, new Intent(context, Flic2SampleService.class));
            }
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        Flic2Manager manager = Flic2Manager.getInstance();
        if (manager != null) {
            for (Flic2Button button : manager.getButtons()) {
                button.removeListener(buttonListener);
            }
        }
        handler.removeCallbacksAndMessages(null);
        FlicDiagnostics.record(this, "service destroyed");
    }

    public static class UpdateReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            // The Application class's onCreate has already been called at this point, which is what we want
        }
    }
}
