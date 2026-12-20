package uk.org.fancy.AndroidTvHomeKit;

import android.os.Handler;
import android.os.Looper;
import io.github.hapjava.HomekitCharacteristicChangeCallback;
import io.github.hapjava.Service;
import io.github.hapjava.characteristics.Characteristic;
import io.github.hapjava.impl.characteristics.common.Name;
import io.github.hapjava.impl.characteristics.common.PowerStateCharacteristic;
import uk.org.fancy.AndroidTvHomeKit.characteristics.ConfiguredName;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;

public final class ActionSwitchService implements Service {
    private final String id;
    private final List<Characteristic> characteristics;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private volatile HomekitCharacteristicChangeCallback callback;
    private volatile String configuredName;
    private volatile HomekitCharacteristicChangeCallback nameCallback;

    public ActionSwitchService(String id, String name, Runnable action) {
        this.id = id;
        configuredName = name;
        characteristics = Collections.unmodifiableList(Arrays.asList(
            new Name(name),
            new ConfiguredName(
                () -> CompletableFuture.completedFuture(configuredName),
                value -> {
                    configuredName = value;
                    HomekitCharacteristicChangeCallback listener = nameCallback;
                    if (listener != null) listener.changed();
                },
                listener -> nameCallback = listener,
                () -> nameCallback = null
            ),
            new PowerStateCharacteristic(
                () -> CompletableFuture.completedFuture(false),
                on -> {
                    if (!on) return;
                    try {
                        action.run();
                    } finally {
                        handler.postDelayed(() -> {
                            HomekitCharacteristicChangeCallback listener = callback;
                            if (listener != null) listener.changed();
                        }, 300);
                    }
                },
                listener -> callback = listener,
                () -> callback = null
            )
        ));
    }

    @Override
    public String getId() {
        return id;
    }

    @Override
    public String getType() {
        return "00000049-0000-1000-8000-0026BB765291";
    }

    @Override
    public List<Characteristic> getCharacteristics() {
        return characteristics;
    }
}
