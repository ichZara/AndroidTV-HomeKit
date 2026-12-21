package uk.org.fancy.AndroidTvHomeKit.Philips;

import java.util.concurrent.TimeUnit;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Log;
import uk.org.fancy.AndroidTvHomeKit.PowerStateInterface;
import uk.org.fancy.AndroidTvHomeKit.PollThread;
import uk.org.fancy.AndroidTvHomeKit.WakeActivity;
import uk.org.fancy.AndroidTvHomeKit.Philips.xtv.XTvHttp;
import io.github.hapjava.HomekitCharacteristicChangeCallback;

public class PowerState implements PowerStateInterface, PollThread.PollInterface {
    private static final String TAG = "HomeKit:PowerState";
    private final Television television;
    private final PowerManager powerManager;
    private final Handler mainThread = new Handler(Looper.getMainLooper());
    private volatile HomekitCharacteristicChangeCallback callback;
    private volatile boolean lastPowerState;
    private long commandId;

    public PowerState(Television _television) {
        television = _television;
        powerManager = television.service.getSystemService(PowerManager.class);
    }

    public boolean getPowerState() {
        if (isAsleep()) return false;
        try {
            if (!television.xtvhttp.hasCredentials()) return powerManager != null;
            XTvHttp.PowerState state = television.xtvhttp.getPowerState().get(3, TimeUnit.SECONDS);
            return state == XTvHttp.PowerState.ON;
        } catch (Exception e) {
            return powerManager != null && powerManager.isInteractive();
        }
    }

    private boolean isAsleep() {
        return powerManager != null && !powerManager.isInteractive();
    }

    public synchronized void setPowerState(boolean on) {
        long request = ++commandId;
        boolean waking = on && isAsleep();
        long inputRevision = television.getInputSourceManager().getSelectionRevision();
        Log.i(TAG, "Set power state " + on);

        television.xtvhttp.setPowerState(on ? XTvHttp.PowerState.ON : XTvHttp.PowerState.STANDBY)
            .whenComplete((ignored, error) -> {
                if (error != null) Log.w(TAG, "Philips did not accept the power command", error);
                if (waking) {
                    mainThread.postDelayed(() -> wakeIfAsleep(request, inputRevision), error == null ? 750 : 0);
                }
            });
    }

    private synchronized void wakeIfAsleep(long request, long inputRevision) {
        if (request != commandId) return;
        if (!isAsleep()) {
            television.getInputSourceManager().selectHomeAfterWake(inputRevision);
            return;
        }
        if (Settings.canDrawOverlays(television.service)) {
            Log.i(TAG, "Requesting Android screen wake");
            television.launchAndroidActivity(new Intent(television.service, WakeActivity.class));
        }
        mainThread.postDelayed(() -> finishWake(request, inputRevision), 2_000);
    }

    private synchronized void finishWake(long request, long inputRevision) {
        if (request != commandId) return;
        if (!isAsleep()) {
            television.getInputSourceManager().selectHomeAfterWake(inputRevision);
            return;
        }
        Log.w(TAG, "TV is still asleep after the wake request");
        HomekitCharacteristicChangeCallback listener = callback;
        if (listener != null) listener.changed();
    }

    public void onSubscribe(HomekitCharacteristicChangeCallback _callback) {
        callback = _callback;
        lastPowerState = getPowerState();
        television.service.pollThread.add(this);
    }

    public void onUnsubscribe() {
        television.service.pollThread.remove(this);
        callback = null;
    }

    public void poll() {
        boolean powerState = getPowerState();

        if (powerState != lastPowerState) {
            Log.i(TAG, "Power state changed to " + powerState);
            if (callback != null) callback.changed();
            lastPowerState = powerState;
        }
    }
}
