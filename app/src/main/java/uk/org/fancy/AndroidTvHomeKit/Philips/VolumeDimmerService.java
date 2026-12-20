package uk.org.fancy.AndroidTvHomeKit.Philips;

import io.github.hapjava.HomekitCharacteristicChangeCallback;
import io.github.hapjava.Service;
import io.github.hapjava.characteristics.Characteristic;
import io.github.hapjava.impl.characteristics.common.Name;
import io.github.hapjava.impl.characteristics.common.PowerStateCharacteristic;
import io.github.hapjava.impl.characteristics.lightbulb.BrightnessCharacteristic;
import uk.org.fancy.AndroidTvHomeKit.characteristics.ConfiguredName;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;

public final class VolumeDimmerService implements Service {
    private final List<Characteristic> characteristics;
    private HomekitCharacteristicChangeCallback muteListener;
    private HomekitCharacteristicChangeCallback volumeListener;
    private volatile String configuredName;

    public VolumeDimmerService(String name, TelevisionSpeaker speaker) {
        configuredName = name;
        characteristics = Collections.unmodifiableList(Arrays.asList(
            new Name(name),
            new ConfiguredName(() -> CompletableFuture.completedFuture(configuredName),
                value -> configuredName = value, callback -> {}, () -> {}),
            new PowerStateCharacteristic(
                () -> speaker.getMute().thenApply(muted -> !muted),
                speaker::setDimmerEnabled,
                callback -> {
                    if (muteListener != null) speaker.removeMuteListener(muteListener);
                    muteListener = callback;
                    speaker.addMuteListener(callback);
                },
                () -> {
                    if (muteListener != null) speaker.removeMuteListener(muteListener);
                    muteListener = null;
                }),
            new BrightnessCharacteristic(
                speaker::getVolume,
                speaker::setDimmerVolume,
                callback -> {
                    if (volumeListener != null) speaker.removeVolumeListener(volumeListener);
                    volumeListener = callback;
                    speaker.addVolumeListener(callback);
                },
                () -> {
                    if (volumeListener != null) speaker.removeVolumeListener(volumeListener);
                    volumeListener = null;
                })
        ));
    }

    @Override
    public String getId() {
        return "tv:volume";
    }

    @Override
    public String getType() {
        return "00000043-0000-1000-8000-0026BB765291";
    }

    @Override
    public List<Characteristic> getCharacteristics() {
        return characteristics;
    }
}
