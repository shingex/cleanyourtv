package com.gathin.tvhome;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcel;
import android.os.ResultReceiver;
import android.widget.Toast;

/** Optional companion: controls Wi-Fi locally, even when network ADB is unavailable. */
final class CastRecovery {
    private static Intent service(Context context) {
        return new Intent().setComponent(new ComponentName(context.getPackageName() + ".castrecovery",
                "com.gathin.tvhome.castrecovery.RecoveryService"));
    }

    static boolean available(Context context) {
        PackageManager pm = context.getPackageManager();
        return pm.checkSignatures(context.getPackageName(), context.getPackageName() + ".castrecovery")
                == PackageManager.SIGNATURE_MATCH
                && pm.resolveService(service(context), 0) != null;
    }

    static void start(Context context) {
        Context app = context.getApplicationContext();
        ResultReceiver callback = new ResultReceiver(new Handler(Looper.getMainLooper())) {
            @Override protected void onReceiveResult(int code, android.os.Bundle data) {
                int message;
                switch (code) {
                    case 0: message = R.string.cast_recovery_done; break;
                    case 1: message = R.string.cast_recovery_timeout; break;
                    case 2: message = R.string.cast_recovery_wifi_required; break;
                    default: message = R.string.cast_recovery_failed;
                }
                Toast.makeText(app, message, Toast.LENGTH_LONG).show();
            }
        };
        // Send the framework ResultReceiver binder, not the anonymous subclass name: the helper
        // has a different class loader and cannot unmarshal a launcher-only Parcelable class.
        Parcel parcel = Parcel.obtain();
        callback.writeToParcel(parcel, 0);
        parcel.setDataPosition(0);
        ResultReceiver remoteCallback = ResultReceiver.CREATOR.createFromParcel(parcel);
        parcel.recycle();
        try {
            app.startForegroundService(service(app).putExtra("result", remoteCallback));
            Toast.makeText(app, R.string.cast_recovery_started, Toast.LENGTH_LONG).show();
        } catch (SecurityException | IllegalStateException e) {
            Toast.makeText(app, R.string.cast_recovery_failed, Toast.LENGTH_LONG).show();
        }
    }

    private CastRecovery() {}
}
