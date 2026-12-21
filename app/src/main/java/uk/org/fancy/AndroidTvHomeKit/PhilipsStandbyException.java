package uk.org.fancy.AndroidTvHomeKit;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.PowerManager;
import android.util.Log;
import dadb.AdbShellResponse;
import dadb.Dadb;
import java.io.File;
import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

final class PhilipsStandbyException {
    private static final String TAG = "HomeKit:PhilipsStandby";
    private static final String AUTHORIZED = "authorized";
    private static final String SETUP_OFFERED = "setup_offered";
    private final Context context;
    private final PowerManager powerManager;
    private final SharedPreferences preferences;

    PhilipsStandbyException(Context context) {
        this.context = context.getApplicationContext();
        powerManager = context.getSystemService(PowerManager.class);
        preferences = context.getSharedPreferences("homekit_philips_standby", Context.MODE_PRIVATE);
    }

    static boolean isAvailable(Context context) {
        if (Build.VERSION.SDK_INT < 34) return false;
        String vendor = (Build.BRAND + " " + Build.MANUFACTURER).toLowerCase(Locale.ROOT);
        if (!vendor.contains("philips") && !vendor.contains("tpv")) return false;
        PowerManager power = context.getSystemService(PowerManager.class);
        return power != null && power.isLowPowerStandbyEnabled();
    }

    void restoreIfAuthorized() {
        if (Build.VERSION.SDK_INT < 34 || !preferences.getBoolean(AUTHORIZED, false)
                || powerManager.isExemptFromLowPowerStandby()) return;
        enable().exceptionally(error -> {
            Log.w(TAG, "Could not restore the standby exception", error);
            return null;
        });
    }

    boolean shouldOfferSetup() {
        if (Build.VERSION.SDK_INT < 34 || powerManager.isExemptFromLowPowerStandby()
                || preferences.getBoolean(AUTHORIZED, false) || preferences.getBoolean(SETUP_OFFERED, false)) {
            return false;
        }
        preferences.edit().putBoolean(SETUP_OFFERED, true).apply();
        return true;
    }

    CompletableFuture<Void> enable() {
        return CompletableFuture.runAsync(() -> {
            try {
                apply();
            } catch (Exception error) {
                throw new CompletionException(error);
            }
        });
    }

    private synchronized void apply() throws Exception {
        if (Build.VERSION.SDK_INT < 34 || !isAvailable(context)) {
            throw new IOException("Philips low power standby is unavailable");
        }
        String apkPath = context.getApplicationInfo().sourceDir;
        if (!apkPath.matches("/[A-Za-z0-9_./+=~\\-]+")) throw new IOException("Unexpected APK path");
        File keys = new File(context.getNoBackupFilesDir(), "homekit-adb-standby");
        try (Dadb connection = LocalAdbNavigation.openLocalConnection(keys)) {
            // The shell process loads only the policy command from the installed APK.
            AdbShellResponse response = connection.shell("CLASSPATH=" + apkPath
                + " /system/bin/app_process /system/bin " + PhilipsStandbyPolicy.class.getName());
            if (response.getExitCode() != 0 || !powerManager.isExemptFromLowPowerStandby()) {
                throw new IOException("Android did not confirm the standby exception: " + response.getErrorOutput());
            }
        }
        preferences.edit().putBoolean(AUTHORIZED, true).apply();
        Log.i(TAG, "HomeKit TV standby exception verified");
    }
}
