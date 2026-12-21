package uk.org.fancy.AndroidTvHomeKit;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;
import dadb.AdbKeyPair;
import dadb.AdbShellResponse;
import dadb.AdbShellStream;
import dadb.Dadb;
import java.io.File;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class LocalAdbNavigation {
    private static final String TAG = "HomeKit:AdbNavigation";
    private static final String ENABLED = "enabled";
    private static final String DEVICE_NAME = "HomeKit directional remote";
    // HID Consumer Menu Pick, Up, Down, Left and Right, in report bit order.
    private static final String REGISTER_REMOTE =
            "{\"id\":1,\"command\":\"register\",\"name\":\"" + DEVICE_NAME
            + "\",\"vid\":0,\"pid\":0,\"bus\":\"usb\",\"descriptor\":["
            + "5,12,9,1,161,1,21,0,37,1,25,65,41,69,117,1,149,5,129,2,"
            + "117,3,149,1,129,3,192]}\n";
    private final File keys;
    private final SharedPreferences preferences;
    private final ExecutorService operations = Executors.newSingleThreadExecutor();
    private Dadb connection;
    private AdbShellStream remote;
    private boolean triedVirtualRemote;

    LocalAdbNavigation(Context context) {
        keys = new File(context.getNoBackupFilesDir(), "homekit-adb-navigation");
        preferences = context.getSharedPreferences("homekit_adb_navigation", Context.MODE_PRIVATE);
        if (isEnabled()) {
            operations.execute(() -> {
                if (isEnabled()) startVirtualRemote();
            });
        }
    }

    boolean isEnabled() {
        return preferences.getBoolean(ENABLED, false);
    }

    CompletableFuture<Void> enable() {
        CompletableFuture<Void> result = new CompletableFuture<>();
        operations.execute(() -> {
            try {
                run("true");
                startVirtualRemote();
                preferences.edit().putBoolean(ENABLED, true).apply();
                result.complete(null);
            } catch (Exception error) {
                stop();
                result.completeExceptionally(error);
            }
        });
        return result;
    }

    void disable() {
        preferences.edit().putBoolean(ENABLED, false).apply();
        operations.execute(this::closeConnection);
    }

    boolean sendDirectionalKey(int key) {
        if (!isEnabled()) return false;
        int report;
        switch (key) {
            case KeyEvent.KEYCODE_DPAD_CENTER:
                report = 1;
                break;
            case KeyEvent.KEYCODE_DPAD_UP:
                report = 2;
                break;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                report = 4;
                break;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                report = 8;
                break;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                report = 16;
                break;
            default:
                return false;
        }
        operations.execute(() -> {
            if (!isEnabled()) return;
            try {
                startVirtualRemote();
                if (remote == null) {
                    run("input keyevent " + key);
                } else {
                    remote.write("{\"id\":1,\"command\":\"report\",\"report\":[" + report + "]}\n"
                            + "{\"id\":1,\"command\":\"report\",\"report\":[0]}\n");
                }
            } catch (Exception error) {
                closeConnection();
                Log.w(TAG, "Local ADB navigation disconnected", error);
            }
        });
        return true;
    }

    private void startVirtualRemote() {
        if (triedVirtualRemote) return;
        triedVirtualRemote = true;
        try {
            run("test -x /system/bin/hid");
            remote = connection.openShell("exec /system/bin/hid -");
            remote.write(REGISTER_REMOTE);
            long deadline = SystemClock.elapsedRealtime() + 2_000;
            do {
                for (int id : InputDevice.getDeviceIds()) {
                    InputDevice device = InputDevice.getDevice(id);
                    if (device != null && DEVICE_NAME.equals(device.getName())) {
                        Log.i(TAG, "Virtual directional remote ready");
                        return;
                    }
                }
                SystemClock.sleep(25);
            } while (SystemClock.elapsedRealtime() < deadline);
            Log.i(TAG, "Virtual directional remote unavailable");
        } catch (Exception error) {
            Log.d(TAG, "Could not start virtual directional remote", error);
        }
        closeVirtualRemote();
    }

    private void run(String command) throws IOException {
        if (connection == null) connection = openLocalConnection(keys);
        AdbShellResponse response = connection.shell(command);
        if (response.getExitCode() != 0) throw new IOException("Local ADB command failed");
    }

    static Dadb openLocalConnection(File keys) throws IOException {
        File privateKey = new File(keys, "adbkey");
        File publicKey = new File(keys, "adbkey.pub");
        if (!privateKey.isFile() || !publicKey.isFile()) AdbKeyPair.generate(privateKey, publicKey);
        return Dadb.create("127.0.0.1", 5555, AdbKeyPair.read(privateKey, publicKey), 2_000, 30_000);
    }

    void close() {
        operations.execute(this::closeConnection);
        operations.shutdown();
    }

    private void stop() {
        preferences.edit().putBoolean(ENABLED, false).apply();
        closeConnection();
    }

    private void closeConnection() {
        closeVirtualRemote();
        triedVirtualRemote = false;
        if (connection == null) return;
        try {
            connection.close();
        } catch (Exception error) {
            Log.d(TAG, "Could not close local ADB", error);
        } finally {
            connection = null;
        }
    }

    private void closeVirtualRemote() {
        if (remote == null) return;
        try {
            remote.close();
        } catch (Exception error) {
            Log.d(TAG, "Could not close virtual directional remote", error);
        } finally {
            remote = null;
        }
    }
}
