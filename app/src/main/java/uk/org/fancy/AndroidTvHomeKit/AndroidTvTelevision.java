package uk.org.fancy.AndroidTvHomeKit;

import android.os.Build;
import android.os.PowerManager;
import android.content.Intent;
import android.provider.Settings;
import android.view.KeyEvent;
import io.github.hapjava.HomekitCharacteristicChangeCallback;
import io.github.hapjava.Service;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public final class AndroidTvTelevision implements TelevisionInterface.TelevisionSpeakerInterface,
        TelevisionInterface.RemoteInterface, TelevisionInterface.AdditionalServices,
        PowerStateInterface, PollThread.PollInterface {
    private final HomeKitService service;
    private final PowerManager power;
    private final String name;
    private final AndroidTvInputSources inputs;
    private final TelevisionSpeaker speaker;
    final LocalAdbNavigation adbNavigation;
    private volatile HomekitCharacteristicChangeCallback powerCallback;
    private volatile boolean lastPowerState;

    public AndroidTvTelevision(HomeKitService service) {
        this.service = service;
        power = service.getSystemService(PowerManager.class);
        String deviceName = Settings.Global.getString(service.getContentResolver(), Settings.Global.DEVICE_NAME);
        name = deviceName == null || deviceName.trim().isEmpty() ? Build.MODEL : deviceName.trim();
        inputs = new AndroidTvInputSources(service);
        TelevisionSpeaker localSpeaker = new TelevisionSpeaker(service);
        speaker = localSpeaker.supportsAndroidVolume() ? localSpeaker : null;
        adbNavigation = new LocalAdbNavigation(service);
    }

    public static boolean isTcl() {
        return Build.MANUFACTURER.toLowerCase(Locale.ROOT).contains("tcl")
            || Build.BRAND.toLowerCase(Locale.ROOT).contains("tcl");
    }

    @Override public String getName() { return name; }
    @Override public String getManufacturer() { return Build.MANUFACTURER; }
    @Override public String getModel() { return Build.MODEL; }
    @Override public String getSerialNumber() { return null; }
    @Override public String getFirmwareRevision() { return Build.DISPLAY; }
    @Override public PowerStateInterface getPowerStateManager() { return this; }
    @Override public InputSourceManagerInterface getInputSourceManager() { return inputs; }
    @Override public TelevisionSpeaker getSpeaker() { return speaker; }

    @Override
    public List<Service> getAdditionalServices() {
        if (speaker == null) return Collections.emptyList();
        return Collections.singletonList(new VolumeDimmerService(service.getString(R.string.tv_volume), speaker));
    }

    @Override
    public boolean getPowerState() {
        return power != null && power.isInteractive();
    }

    @Override
    public void setPowerState(boolean on) {
        if (getPowerState() == on) return;
        if (on) {
            service.startActivity(new Intent(service, WakeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } else if (!HomeKitControlService.turnScreenOff()) {
            throw new UnsupportedOperationException("Enable HomeKit TV power control in Android accessibility settings");
        }
    }

    @Override
    public void sendRemoteKey(RemoteKey key) {
        if (key == null) return;
        int code;
        switch (key) {
            case ARROW_UP: code = KeyEvent.KEYCODE_DPAD_UP; break;
            case ARROW_DOWN: code = KeyEvent.KEYCODE_DPAD_DOWN; break;
            case ARROW_LEFT: code = KeyEvent.KEYCODE_DPAD_LEFT; break;
            case ARROW_RIGHT: code = KeyEvent.KEYCODE_DPAD_RIGHT; break;
            case SELECT: code = KeyEvent.KEYCODE_DPAD_CENTER; break;
            case BACK: case EXIT: code = KeyEvent.KEYCODE_BACK; break;
            case INFORMATION: code = KeyEvent.KEYCODE_HOME; break;
            case PLAY_PAUSE: code = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE; break;
            case FAST_FORWARD: code = KeyEvent.KEYCODE_MEDIA_FAST_FORWARD; break;
            case REWIND: code = KeyEvent.KEYCODE_MEDIA_REWIND; break;
            case NEXT_TRACK: code = KeyEvent.KEYCODE_MEDIA_NEXT; break;
            case PREVIOUS_TRACK: code = KeyEvent.KEYCODE_MEDIA_PREVIOUS; break;
            default: return;
        }
        if (!adbNavigation.sendDirectionalKey(code)) HomeKitControlService.sendKey(code);
    }

    @Override
    public void onSubscribe(HomekitCharacteristicChangeCallback callback) {
        lastPowerState = getPowerState();
        powerCallback = callback;
        service.pollThread.add(this);
    }

    @Override
    public void onUnsubscribe() {
        service.pollThread.remove(this);
        powerCallback = null;
    }

    @Override
    public void poll() {
        boolean currentPowerState = getPowerState();
        if (currentPowerState == lastPowerState) return;
        lastPowerState = currentPowerState;
        HomekitCharacteristicChangeCallback callback = powerCallback;
        if (callback != null) callback.changed();
    }
}
