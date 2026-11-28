package com.gathin.tvhome.castrecovery;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ResultReceiver;
import android.os.SystemClock;
import android.util.Log;

/** A local, signature-protected Wi-Fi reconnect. No ADB, root, boot receiver or wake trigger. */
public final class RecoveryService extends Service {
    private static final String TAG = "CastRecovery";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private WifiManager wifi;
    private SharedPreferences state;
    private ResultReceiver result;
    private boolean running;
    private long deadline;

    @Override public void onCreate() {
        super.onCreate();
        wifi = getApplicationContext().getSystemService(WifiManager.class);
        state = getSharedPreferences("recovery", MODE_PRIVATE);
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("recovery", getString(R.string.app_name),
                        NotificationManager.IMPORTANCE_LOW));
        startForeground(1, new Notification.Builder(this, "recovery")
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle(getString(R.string.recovering))
                .setContentText(getString(R.string.reconnecting))
                .setOngoing(true).build());
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (running) return START_REDELIVER_INTENT;
        running = true;
        result = intent == null ? null : intent.getParcelableExtra("result");
        // If Android killed us during the short offline interval, finish re-enabling Wi-Fi.
        if (state.getBoolean("restore_wifi", false)) {
            enableWifi();
            return START_REDELIVER_INTENT;
        }
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        NetworkCapabilities caps = cm.getNetworkCapabilities(cm.getActiveNetwork());
        if (wifi == null || !wifi.isWifiEnabled() || caps == null
                || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            complete(2); // Never turn on Wi-Fi the user had disabled, or disrupt Ethernet.
            return START_NOT_STICKY;
        }
        // Persist before requesting disable: service redelivery must know Wi-Fi needs restoring.
        state.edit().putBoolean("restore_wifi", true).commit();
        Log.i(TAG, "User requested Wi-Fi reconnect");
        try {
            if (!wifi.setWifiEnabled(false)) {
                complete(3);
                return START_NOT_STICKY;
            }
            deadline = SystemClock.elapsedRealtime() + 10000;
            waitForDisabled();
        } catch (SecurityException e) {
            Log.w(TAG, "Wi-Fi control denied", e);
            complete(3);
        }
        return START_REDELIVER_INTENT;
    }

    private void waitForDisabled() {
        if (wifi.getWifiState() == WifiManager.WIFI_STATE_DISABLED) {
            handler.postDelayed(this::enableWifi, 3000);
        } else if (SystemClock.elapsedRealtime() >= deadline) {
            enableWifi();
        } else {
            handler.postDelayed(this::waitForDisabled, 250);
        }
    }

    private void enableWifi() {
        Log.i(TAG, "Re-enabling Wi-Fi");
        try {
            if (!wifi.setWifiEnabled(true)) {
                complete(3);
                return;
            }
            deadline = SystemClock.elapsedRealtime() + 30000;
            waitForConnection();
        } catch (SecurityException e) {
            Log.w(TAG, "Wi-Fi enable denied", e);
            complete(3);
        }
    }

    private void waitForConnection() {
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        NetworkCapabilities caps = cm.getNetworkCapabilities(cm.getActiveNetwork());
        if (wifi.getWifiState() == WifiManager.WIFI_STATE_ENABLED
                && caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                && wifi.getConnectionInfo().getIpAddress() != 0) {
            complete(0);
        } else if (SystemClock.elapsedRealtime() >= deadline) {
            complete(1);
        } else {
            handler.postDelayed(this::waitForConnection, 500);
        }
    }

    private void complete(int code) {
        Log.i(TAG, "Wi-Fi reconnect result=" + code);
        state.edit().remove("restore_wifi").commit();
        handler.removeCallbacksAndMessages(null);
        if (result != null) result.send(code, null);
        stopForeground(true);
        stopSelf();
    }

    @Override public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        // Also handle service teardown while waiting for the disabled state.
        if (state.getBoolean("restore_wifi", false) && wifi != null) {
            try { wifi.setWifiEnabled(true); }
            catch (SecurityException e) { Log.w(TAG, "Wi-Fi restore denied", e); }
        }
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
