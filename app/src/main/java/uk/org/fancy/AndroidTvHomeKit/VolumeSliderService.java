package uk.org.fancy.AndroidTvHomeKit;

import io.github.hapjava.HomekitCharacteristicChangeCallback;
import io.github.hapjava.Service;
import io.github.hapjava.characteristics.Characteristic;
import io.github.hapjava.characteristics.EventableCharacteristic;
import io.github.hapjava.characteristics.FloatCharacteristic;
import io.github.hapjava.impl.characteristics.common.Name;
import io.github.hapjava.impl.characteristics.common.PowerStateCharacteristic;
import uk.org.fancy.AndroidTvHomeKit.characteristics.ConfiguredName;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;

public final class VolumeSliderService implements Service {
    private final List<Characteristic> characteristics;
    private HomekitCharacteristicChangeCallback muteListener;
    private volatile String configuredName;

    public VolumeSliderService(String name, TelevisionSpeaker speaker) {
        configuredName = name;
        characteristics = Collections.unmodifiableList(Arrays.asList(
            new Name(name),
            new ConfiguredName(() -> CompletableFuture.completedFuture(configuredName),
                value -> configuredName = value, callback -> {}, () -> {}),
            new PowerStateCharacteristic(
                () -> speaker.getMute().thenApply(muted -> !muted),
                speaker::setSliderEnabled,
                callback -> {
                    if (muteListener != null) speaker.removeMuteListener(muteListener);
                    muteListener = callback;
                    speaker.addMuteListener(callback);
                },
                () -> {
                    if (muteListener != null) speaker.removeMuteListener(muteListener);
                    muteListener = null;
                }),
            new VolumeLevel(speaker)
        ));
    }

    @Override
    public String getId() {
        return "tv:volume-slider";
    }

    @Override
    public String getType() {
        // Apple Home renders this standard Fan service as a percentage slider outside Lights.
        return "00000040-0000-1000-8000-0026BB765291";
    }

    @Override
    public List<Characteristic> getCharacteristics() {
        return characteristics;
    }

    private static final class VolumeLevel extends FloatCharacteristic implements EventableCharacteristic {
        private final TelevisionSpeaker speaker;
        private HomekitCharacteristicChangeCallback listener;

        VolumeLevel(TelevisionSpeaker speaker) {
            super("00000029-0000-1000-8000-0026BB765291", true, true, "Volume", 0, 100, 1, "percentage");
            this.speaker = speaker;
        }

        @Override
        protected CompletableFuture<Double> getDoubleValue() {
            return speaker.getVolume().thenApply(Integer::doubleValue);
        }

        @Override
        protected void setValue(Double value) {
            speaker.setSliderVolume((int) Math.round(value));
        }

        @Override
        public void subscribe(HomekitCharacteristicChangeCallback callback) {
            unsubscribe();
            listener = callback;
            speaker.addVolumeListener(callback);
        }

        @Override
        public void unsubscribe() {
            if (listener != null) speaker.removeVolumeListener(listener);
            listener = null;
        }
    }
}
