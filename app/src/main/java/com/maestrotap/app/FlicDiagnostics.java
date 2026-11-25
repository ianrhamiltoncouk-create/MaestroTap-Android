package com.maestrotap.app;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Small persistent, bounded log so Flic failures survive a reboot. */
public final class FlicDiagnostics {
    private static final String TAG = "FlicDiagnostics";
    private static final String FILE_NAME = "flic_diagnostics.log";
    private static final long MAX_BYTES = 128 * 1024;

    private FlicDiagnostics() { }

    public static synchronized void record(Context context, String event) {
        String timestamp = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(new Date());
        String line = timestamp + " " + event + "\n";
        Log.i(TAG, event);
        try {
            File file = new File(context.getFilesDir(), FILE_NAME);
            if (file.length() > MAX_BYTES) {
                File old = new File(context.getFilesDir(), FILE_NAME + ".old");
                if (old.exists() && !old.delete()) Log.w(TAG, "Could not delete old diagnostics");
                if (!file.renameTo(old)) Log.w(TAG, "Could not rotate diagnostics");
            }
            try (FileOutputStream output = new FileOutputStream(file, true)) {
                output.write(line.getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception e) {
            Log.e(TAG, "Could not persist diagnostics", e);
        }
    }
}
