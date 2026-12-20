package uk.org.fancy.AndroidTvHomeKit;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArraySet;
import android.media.AudioManager;
import android.util.Log;
import uk.org.fancy.AndroidTvHomeKit.Philips.Television;
import uk.org.fancy.AndroidTvHomeKit.Philips.xtv.XTvHttp;
import io.github.hapjava.HomekitCharacteristicChangeCallback;

public class TelevisionSpeaker implements TelevisionSpeakerInterface,
        TelevisionSpeakerInterface.RelativeVolumeInterface,
        TelevisionSpeakerInterface.AbsoluteVolumeInterface {
    private static final String TAG = "HomeKit:TelevisionSpeaker";
    private final Television television;
    private final HomeKitService service;
    private final AudioManager audioManager;
    private CompletableFuture<Object> volumeWrite = CompletableFuture.completedFuture(null);

    private final CopyOnWriteArraySet<HomekitCharacteristicChangeCallback> muteListeners = new CopyOnWriteArraySet<>();
    private final CopyOnWriteArraySet<HomekitCharacteristicChangeCallback> volumeListeners = new CopyOnWriteArraySet<>();
    private HomekitCharacteristicChangeCallback muteCallback;
    private boolean lastMuteState = false;
    private PollThread.PollInterface pollMute = new PollThread.PollInterface() {
        public void poll() throws Exception {
            boolean muteState = lastMuteState;
            boolean mute = getMute().get();

            if (mute != muteState) {
                Log.i(TAG, "Mute state changed; now " + mute);
                for (HomekitCharacteristicChangeCallback listener : muteListeners) listener.changed();
                lastMuteState = mute;
            }
        }
    };

    private HomekitCharacteristicChangeCallback volumeCallback = null;
    private int lastVolume = 0;
    private volatile int lastAudibleVolume = 5;
    private PollThread.PollInterface pollVolume = new PollThread.PollInterface() {
        public void poll() throws Exception {
            int oldVolume = lastVolume;
            int volume = getVolume().get();

            if (volume != oldVolume) {
                Log.i(TAG, "Volume changed; now " + volume);
                for (HomekitCharacteristicChangeCallback listener : volumeListeners) listener.changed();
                lastVolume = volume;
            }
        }
    };

    public TelevisionSpeaker(Television television) {
        this(television.service, television);
    }

    public TelevisionSpeaker(HomeKitService service) {
        this(service, null);
    }

    private TelevisionSpeaker(HomeKitService service, Television television) {
        this.service = service;
        this.television = television;
        audioManager = service.getSystemService(AudioManager.class);
    }

    public boolean supportsAndroidVolume() {
        return audioManager != null && !audioManager.isVolumeFixed()
            && audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) > 0;
    }

    private boolean hasPhilipsAudio() {
        return television != null && television.xtvhttp.hasCredentials();
    }

    public CompletableFuture<Boolean> getMute() {
        if (hasPhilipsAudio()) {
            return television.xtvhttp.getMute().exceptionally(error -> getLocalMute());
        }
        return CompletableFuture.completedFuture(getLocalMute());
    }

    private boolean getLocalMute() {
        return audioManager != null ? audioManager.isStreamMute(AudioManager.STREAM_MUSIC) : lastMuteState;
    }

    public synchronized void setMute(boolean mute) {
        if (!hasPhilipsAudio()) {
            setLocalMute(mute);
            return;
        }
        volumeWrite = volumeWrite.handle((result, error) -> null)
            .thenCompose(ignored -> television.xtvhttp.setMute(mute))
            .exceptionally(error -> {
                setLocalMute(mute);
                return null;
            });
    }

    private void setLocalMute(boolean mute) {
        adjustLocalVolume(mute ? AudioManager.ADJUST_MUTE : AudioManager.ADJUST_UNMUTE);
    }

    public void onMuteSubscribe(HomekitCharacteristicChangeCallback callback) {
        onMuteUnsubscribe();
        muteCallback = callback;
        addMuteListener(callback);
    }

    public void onMuteUnsubscribe() {
        if (muteCallback != null) removeMuteListener(muteCallback);
        muteCallback = null;
    }

    public synchronized void addMuteListener(HomekitCharacteristicChangeCallback listener) {
        muteListeners.add(listener);
        service.pollThread.add(pollMute);
    }

    public synchronized void removeMuteListener(HomekitCharacteristicChangeCallback listener) {
        muteListeners.remove(listener);
        if (muteListeners.isEmpty()) service.pollThread.remove(pollMute);
    }

    public VolumeControlType getVolumeControlType() {
        return VolumeControlType.RELATIVE_WITH_CURRENT;
    }

    public void incrementVolume() {
        adjustVolume(XTvHttp.RemoteKey.VOLUME_UP, AudioManager.ADJUST_RAISE);
    }

    public void decrementVolume() {
        adjustVolume(XTvHttp.RemoteKey.VOLUME_DOWN, AudioManager.ADJUST_LOWER);
    }

    private synchronized void adjustVolume(String key, int direction) {
        if (!hasPhilipsAudio()) {
            adjustLocalVolume(direction);
            return;
        }
        volumeWrite = volumeWrite.handle((result, error) -> null)
            .thenCompose(ignored -> television.xtvhttp.getAudioSettings())
            .thenCompose(audio -> {
                if (audio.MAXIMUM_VOLUME <= audio.MINIMUM_VOLUME) return television.keypress(key);
                int change = direction == AudioManager.ADJUST_RAISE ? 1 : -1;
                int target = Math.min(audio.MAXIMUM_VOLUME, Math.max(audio.MINIMUM_VOLUME, audio.volume + change));
                Log.i(TAG, "Adjust TV volume to " + target);
                return television.xtvhttp.setAudioSettings(false, target);
            })
            .exceptionally(error -> {
                Log.w(TAG, "Philips volume command failed, trying Android audio", error);
                adjustLocalVolume(direction);
                return null;
            });
    }

    private void adjustLocalVolume(int direction) {
        if (audioManager != null && !audioManager.isVolumeFixed()) {
            audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI);
        }
    }

    public CompletableFuture<Integer> getVolume() {
        CompletableFuture<Integer> result = hasPhilipsAudio()
            ? television.xtvhttp.getAudioSettings().thenApply(audio -> {
                int range = audio.MAXIMUM_VOLUME - audio.MINIMUM_VOLUME;
                return range > 0
                    ? Math.max(0, Math.min(100, Math.round((audio.volume - audio.MINIMUM_VOLUME) * 100f / range)))
                    : getLocalVolume();
            }).exceptionally(error -> getLocalVolume())
            : CompletableFuture.completedFuture(getLocalVolume());
        return result.thenApply(volume -> {
            if (volume > 0) lastAudibleVolume = volume;
            return volume;
        });
    }

    private int getLocalVolume() {
        if (audioManager == null) return lastVolume;
        int max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        return max > 0 ? Math.round(audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) * 100f / max) : lastVolume;
    }

    public void setVolume(int volume) {
        setAbsoluteVolume(volume, null);
    }

    public void setDimmerVolume(int volume) {
        setAbsoluteVolume(volume, volume == 0);
    }

    public void setDimmerEnabled(boolean enabled) {
        if (enabled) setAbsoluteVolume(lastAudibleVolume, false);
        else setMute(true);
    }

    private synchronized void setAbsoluteVolume(int volume, Boolean muted) {
        if (volume > 0) lastAudibleVolume = volume;
        if (!hasPhilipsAudio()) {
            setLocalVolume(volume);
            if (muted != null) setLocalMute(muted);
            return;
        }
        volumeWrite = volumeWrite.handle((result, error) -> null)
            .thenCompose(ignored -> television.xtvhttp.getAudioSettings())
            .thenCompose(audio -> {
                int target = audio.MINIMUM_VOLUME + Math.round((audio.MAXIMUM_VOLUME - audio.MINIMUM_VOLUME) * volume / 100f);
                Log.i(TAG, "Set TV volume to " + target);
                return television.xtvhttp.setAudioSettings(muted != null ? muted : audio.mute, target);
            }).exceptionally(error -> {
                setLocalVolume(volume);
                if (muted != null) setLocalMute(muted);
                return null;
            });
    }

    private void setLocalVolume(int volume) {
        if (audioManager != null && !audioManager.isVolumeFixed()) {
            int max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(max * volume / 100f), AudioManager.FLAG_SHOW_UI);
        }
    }

    public void onVolumeSubscribe(HomekitCharacteristicChangeCallback callback) {
        onVolumeUnsubscribe();
        volumeCallback = callback;
        addVolumeListener(callback);
    }

    public void onVolumeUnsubscribe() {
        if (volumeCallback != null) removeVolumeListener(volumeCallback);
        volumeCallback = null;
    }

    public synchronized void addVolumeListener(HomekitCharacteristicChangeCallback listener) {
        volumeListeners.add(listener);
        service.pollThread.add(pollVolume);
    }

    public synchronized void removeVolumeListener(HomekitCharacteristicChangeCallback listener) {
        volumeListeners.remove(listener);
        if (volumeListeners.isEmpty()) service.pollThread.remove(pollVolume);
    }
}
