package com.maestrotap.app;

import android.app.Application;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import androidx.core.content.ContextCompat;
import io.flic.flic2libandroid.Flic2Manager;

public class Flic2SampleApplication extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        Flic2Manager.initAndGetInstance(getApplicationContext(), new Handler(Looper.getMainLooper()));
    }
}
