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
import android.os.IBinder;
import android.util.Log;
import android.widget.Toast;

import androidx.core.app.NotificationCompat;

import java.util.List;

import io.flic.flic2libandroid.BatteryLevel;
import io.flic.flic2libandroid.Flic2Button;
import io.flic.flic2libandroid.Flic2ButtonListener;
import io.flic.flic2libandroid.Flic2Manager;

public class Flic2SampleService extends Service {
    private static final int SERVICE_NOTIFICATION_ID = 123;
    private final String NOTIFICATION_CHANNEL_ID = "Notification_Channel_Flic2SampleService";
    private final CharSequence NOTIFICATION_CHANNEL_NAME = "Flic2Sample";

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
            Notification notification = new NotificationCompat.Builder(this.getApplicationContext(), NOTIFICATION_CHANNEL_ID)
                    .setContentTitle("ButtonActionMapper")
                    .setContentText("Flic2 is active")
                    .setSmallIcon(R.mipmap.ic_launcher)
                    .setContentIntent(contentIntent)
                    .setOngoing(true)
                    .build();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(SERVICE_NOTIFICATION_ID, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            } else {
                startForeground(SERVICE_NOTIFICATION_ID, notification);
            }
        } catch (Exception e) {
            Log.e("Flic2SampleService", "Error in onCreate: ", e);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Log.d("Flic2SampleService", "onStartCommand");
        try {
            Flic2Manager manager = Flic2Manager.getInstance();
            if (manager != null) {
                List<Flic2Button> buttons = manager.getButtons();
                Log.d("Flic2SampleService", "Found " + buttons.size() + " buttons");
                for (Flic2Button button : buttons) {
                    button.removeListener(buttonListener); // Avoid duplicates
                    button.addListener(buttonListener);
                    if (button.getConnectionState() == Flic2Button.CONNECTION_STATE_DISCONNECTED) {
                        button.connect();
                    }
                }
            }
        } catch (Exception e) {
            Log.e("Flic2SampleService", "Error in onStartCommand: ", e);
        }
        return START_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        super.onTaskRemoved(rootIntent);
        Log.d("Flic2SampleService", "onTaskRemoved: Stopping service");
        stopSelf();
    }

    private final Flic2ButtonListener buttonListener = new Flic2ButtonListener() {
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
            // The Application class's onCreate has already been called at this point, which is what we want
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
    }

    public static class UpdateReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            // The Application class's onCreate has already been called at this point, which is what we want
        }
    }
}
