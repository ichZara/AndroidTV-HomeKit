package uk.org.fancy.AndroidTvHomeKit.Philips.Ambilight;

import uk.org.fancy.AndroidTvHomeKit.PollThread;
import uk.org.fancy.AndroidTvHomeKit.characteristics.ConfiguredName;
import uk.org.fancy.AndroidTvHomeKit.Philips.Television;
import uk.org.fancy.AndroidTvHomeKit.Philips.xtv.XTvAmbilightHttp;
import uk.org.fancy.AndroidTvHomeKit.Philips.xtv.XTvAmbilightSettings;
import java.util.concurrent.CompletableFuture;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import java.util.function.Supplier;
import io.github.hapjava.HomekitCharacteristicChangeCallback;
import io.github.hapjava.characteristics.Characteristic;
import io.github.hapjava.impl.characteristics.common.Name;
import io.github.hapjava.impl.characteristics.common.PowerStateCharacteristic;
import io.github.hapjava.impl.characteristics.lightbulb.BrightnessCharacteristic;
import io.github.hapjava.impl.characteristics.lightbulb.HueCharacteristic;
import io.github.hapjava.impl.characteristics.lightbulb.SaturationCharacteristic;

public class Service implements io.github.hapjava.Service, PollThread.PollInterface {
    private static final String TAG = "HomeKit:Ambilight.Service";
    private final Television television;
    private final XTvAmbilightHttp xtvambilight;
    private final XTvAmbilightSettings settings;
    private final PowerManager powerManager;
    private volatile boolean knownPowerState;
    private volatile String configuredName = "Ambilight";
    private volatile HomekitCharacteristicChangeCallback nameCallback;
    private CompletableFuture<Boolean> powerRead;
    private long powerReadAt;
    private CompletableFuture<?> pendingWrite = CompletableFuture.completedFuture(null);
    private volatile XTvAmbilightHttp.Configuration lastEnabledConfiguration =
        new XTvAmbilightHttp.Configuration(XTvAmbilightHttp.VideoAlgorithm.STANDARD);
    private volatile XTvAmbilightHttp.VideoAlgorithm lastVideoAlgorithm = XTvAmbilightHttp.VideoAlgorithm.STANDARD;
    private CompletableFuture<XTvAmbilightHttp.Configuration> lastConfigurationFuture = null;
    private long lastConfigurationTimestamp = 0;
    private XTvAmbilightHttp.Colour lastColour = new XTvAmbilightHttp.Colour(0, 0, 120);
    private XTvAmbilightHttp.Colour lastColourDelta = new XTvAmbilightHttp.Colour(0, 0, 0);
    private int lastColourSpeed = 0;
    private int lastColourSyncState = ColourSync.VIDEO_STANDARD;
    private HomekitCharacteristicChangeCallback powerStateCallback;
    private boolean lastPowerState = false;
    private HomekitCharacteristicChangeCallback colourSyncCallback;
    private HomekitCharacteristicChangeCallback brightnessCallback;
    private int lastBrightness = 0;
    private HomekitCharacteristicChangeCallback hueCallback;
    private double lastHue = 0;
    private HomekitCharacteristicChangeCallback saturationCallback;
    private double lastSaturation = 0;
    private HomekitCharacteristicChangeCallback variationCallback;
    private HomekitCharacteristicChangeCallback variationSpeedCallback;

    public Service(Television television) {
        this.television = television;
        xtvambilight = television.xtvhttp.ambilight;
        settings = new XTvAmbilightSettings(television.xtvhttp);
        powerManager = television.service.getSystemService(PowerManager.class);
    }
  
    public String getType() {
        return "00000043-0000-1000-8000-0026BB765291"; // Lightbulb
    }

    public List<Characteristic> getCharacteristics() {
        List<Characteristic> characteristics = new LinkedList<>();

        characteristics.add(new Name("Ambilight"));
        characteristics.add(new ConfiguredName(
            () -> CompletableFuture.completedFuture(configuredName),
            value -> {
                configuredName = value;
                HomekitCharacteristicChangeCallback listener = nameCallback;
                if (listener != null) listener.changed();
            },
            listener -> nameCallback = listener,
            () -> nameCallback = null
        ));

        Characteristic power = new PowerStateCharacteristic(
            () -> getPowerState(), v -> setPowerState(v),
            c -> {powerStateCallback = c; onSubscribe();},
            () -> {powerStateCallback = null; onUnsubscribe();}
        );
        characteristics.add(power);

        Characteristic colourSync = new ColourSync(
            () -> getColourSync(), v -> setColourSync(v),
            c -> {colourSyncCallback = c; onSubscribe();},
            () -> {colourSyncCallback = null; onUnsubscribe();}
        );
        characteristics.add(colourSync);

        Characteristic brightness = new BrightnessCharacteristic(
            () -> getBrightness(), v -> setBrightness(v),
            c -> {brightnessCallback = c; onSubscribe();},
            () -> {brightnessCallback = null; onUnsubscribe();}
        );
        characteristics.add(brightness);

        Characteristic hue = new HueCharacteristic(
            () -> getHue(), v -> setHue(v),
            c -> {hueCallback = c; onSubscribe();},
            () -> {hueCallback = null; onUnsubscribe();}
        );
        characteristics.add(hue);

        Characteristic saturation = new SaturationCharacteristic(
            () -> getSaturation(), v -> setSaturation(v),
            c -> {saturationCallback = c; onSubscribe();},
            () -> {saturationCallback = null; onUnsubscribe();}
        );
        characteristics.add(saturation);

        Characteristic variation = new Variation(
            () -> getVariation(), v -> setVariation(v),
            c -> {variationCallback = c; onSubscribe();},
            () -> {variationCallback = null; onUnsubscribe();}
        );
        characteristics.add(variation);

        Characteristic variationSpeed = new VariationSpeed(
            () -> getVariationSpeed(), v -> setVariationSpeed(v),
            c -> {variationSpeedCallback = c; onSubscribe();},
            () -> {variationSpeedCallback = null; onUnsubscribe();}
        );
        characteristics.add(variationSpeed);

        return Collections.unmodifiableList(characteristics);
    }

    public List<io.github.hapjava.Service> getLinkedServices() {
        return Collections.emptyList();
    }

    private synchronized CompletableFuture<XTvAmbilightHttp.Configuration> getConfiguration() {
        if (!television.xtvhttp.hasCredentials()) {
            return CompletableFuture.completedFuture(lastEnabledConfiguration);
        }
        long now = SystemClock.elapsedRealtime();
        if (now - lastConfigurationTimestamp < 2000 && lastConfigurationFuture != null) {
            return lastConfigurationFuture;
        }

        lastConfigurationTimestamp = now;
        return lastConfigurationFuture = xtvambilight.getConfiguration().thenApply(configuration -> {
            if (configuration.style == XTvAmbilightHttp.Style.UNKNOWN) return lastEnabledConfiguration;
            rememberConfiguration(configuration);
            return configuration;
        }).exceptionally(error -> lastEnabledConfiguration);
    }

    private void rememberConfiguration(XTvAmbilightHttp.Configuration configuration) {
        if (configuration.style != XTvAmbilightHttp.Style.OFF) {
            lastEnabledConfiguration = configuration;
        }
        if (configuration.style == XTvAmbilightHttp.Style.FOLLOW_VIDEO && configuration.videoAlgorithm != null) {
            lastVideoAlgorithm = configuration.videoAlgorithm;
        }
        if (configuration.style == XTvAmbilightHttp.Style.FOLLOW_COLOUR && configuration.isExpert) {
            if (configuration.manualColour != null) lastColour = configuration.manualColour;
            if (configuration.manualColourDelta != null) lastColourDelta = configuration.manualColourDelta;
            lastColourSpeed = configuration.speed;
        }
    }

    private synchronized void write(Supplier<CompletableFuture<?>> operation) {
        pendingWrite = pendingWrite.handle((result, error) -> null)
            .thenCompose(ignored -> operation.get())
            .whenComplete((result, error) -> {
                synchronized (this) {
                    powerRead = null;
                    lastConfigurationFuture = null;
                }
                if (error != null) Log.w(TAG, "Ambilight command failed", error);
            });
    }

    private CompletableFuture<?> applyConfiguration(XTvAmbilightHttp.Configuration configuration) {
        return xtvambilight.setConfiguration(configuration).thenRun(() -> rememberConfiguration(configuration));
    }

    private void setConfiguration(XTvAmbilightHttp.Configuration configuration) {
        write(() -> applyConfiguration(configuration));
    }

    private void setConfiguration(XTvAmbilightHttp.Colour colour, XTvAmbilightHttp.Colour delta, int speed) {
        setConfiguration(new XTvAmbilightHttp.Configuration(colour, delta, speed));
    }

    public synchronized CompletableFuture<Boolean> getPowerState() {
        if (!television.xtvhttp.hasCredentials()) return CompletableFuture.completedFuture(false);

        long now = SystemClock.elapsedRealtime();
        if (powerRead != null && now - powerReadAt < 1000) return powerRead;
        powerReadAt = now;
        CompletableFuture<Boolean> nativePower = isTvInteractive() ? settings.getPower() : CompletableFuture.completedFuture(null);
        powerRead = nativePower.exceptionally(error -> null)
            .thenCompose(on -> {
                if (on != null) return CompletableFuture.completedFuture(on);
                return xtvambilight.getEnabledState().thenApply(state -> state == XTvAmbilightHttp.EnabledState.ON);
            })
            .thenApply(on -> knownPowerState = on)
            .exceptionally(error -> knownPowerState);
        return powerRead;
    }

    public void setPowerState(boolean on) {
        Log.i(TAG, "Set Ambilight power " + on);
        write(() -> sendPowerState(on));
    }

    private boolean isTvInteractive() {
        return powerManager == null || powerManager.isInteractive();
    }

    private CompletableFuture<?> sendPowerState(boolean on) {
        CompletableFuture<Boolean> nativePower = isTvInteractive() ? settings.setPower(on) : CompletableFuture.completedFuture(false);
        return nativePower.exceptionally(error -> false)
            .thenCompose(applied -> applied ? CompletableFuture.completedFuture(null) : sendLegacyPowerState(on))
            .thenRun(() -> knownPowerState = on);
    }

    private CompletableFuture<?> sendLegacyPowerState(boolean on) {
        XTvAmbilightHttp.EnabledState target = on ? XTvAmbilightHttp.EnabledState.ON : XTvAmbilightHttp.EnabledState.OFF;
        return xtvambilight.setEnabledState(target)
            .handle((result, error) -> error == null
                ? CompletableFuture.completedFuture(result)
                : xtvambilight.setConfiguration(on ? lastEnabledConfiguration
                    : new XTvAmbilightHttp.Configuration(XTvAmbilightHttp.Style.OFF)))
            .thenCompose(result -> result);
    }

    public void followVideo() {
        XTvAmbilightHttp.Configuration configuration = new XTvAmbilightHttp.Configuration(lastVideoAlgorithm);
        write(() -> xtvambilight.setMode(XTvAmbilightHttp.Mode.INTERNAL)
            .thenCompose(ignored -> applyConfiguration(configuration))
            .thenCompose(ignored -> sendPowerState(true)));
    }

    public CompletableFuture<Integer> getColourSync() {
        return getConfiguration().thenApply(configuration -> {
            if (configuration.style == XTvAmbilightHttp.Style.FOLLOW_VIDEO && configuration.videoAlgorithm != null) {
                switch (configuration.videoAlgorithm) {
                    case STANDARD: return ColourSync.VIDEO_STANDARD;
                    case NATURAL: return ColourSync.VIDEO_NATURAL;
                    case IMMERSIVE: return ColourSync.VIDEO_IMMERSIVE;
                    case VIVID: return ColourSync.VIDEO_VIVID;
                    case GAME: return ColourSync.VIDEO_GAME;
                    case COMFORT: return ColourSync.VIDEO_COMFORT;
                    case RELAX: return ColourSync.VIDEO_RELAX;
                }
            }

            if (configuration.style == XTvAmbilightHttp.Style.FOLLOW_AUDIO && configuration.audioAlgorithm != null) {
                switch (configuration.audioAlgorithm) {
                    case ENERGY_ADAPTIVE_BRIGHTNESS: return ColourSync.AUDIO_ENERGY_ADAPTIVE_BRIGHTNESS;
                    case ENERGY_ADAPTIVE_COLORS: return ColourSync.AUDIO_ENERGY_ADAPTIVE_COLORS;
                    case VU_METER: return ColourSync.AUDIO_VU_METER;
                    case SPECTRUM_ANALYSER: return ColourSync.AUDIO_SPECTRUM_ANALYSER;
                    case KNIGHT_RIDER_ALTERNATING: return ColourSync.AUDIO_KNIGHT_RIDER_ALTERNATING;
                    case RANDOM_PIXEL_FLASH: return ColourSync.AUDIO_RANDOM_PIXEL_FLASH;
                    case MODE_RANDOM: return ColourSync.AUDIO_RANDOM;
                }
            }

            if (configuration.style == XTvAmbilightHttp.Style.FOLLOW_COLOUR && !configuration.isExpert && configuration.colour != null) {
                switch (configuration.colour) {
                    case HOT_LAVA: return ColourSync.COLOUR_HOT_LAVA;
                    case DEEP_WATER: return ColourSync.COLOUR_DEEP_WATER;
                    case FRESH_NATURE: return ColourSync.COLOUR_FRESH_NATURE;
                    case ISF: return ColourSync.COLOUR_ISF;
                    case PTA_LOUNGE: return ColourSync.COLOUR_PTA_LOUNGE;
                }
            }

            if (configuration.style == XTvAmbilightHttp.Style.FOLLOW_COLOUR && configuration.isExpert) {
                return ColourSync.OFF;
            }
            
            return lastColourSyncState;
        }).thenApply(syncstate -> {
            return lastColourSyncState = syncstate;
        });
    }

    public void setColourSync(int syncstate) {
        XTvAmbilightHttp.Configuration configuration;

        switch (syncstate) {
            default:
                return;
            case ColourSync.OFF:
                Log.i(TAG, "Disabling colour sync");
                configuration = new XTvAmbilightHttp.Configuration(lastColour, lastColourDelta, lastColourSpeed); break;

            case ColourSync.VIDEO_STANDARD:
                configuration = new XTvAmbilightHttp.Configuration(XTvAmbilightHttp.VideoAlgorithm.STANDARD); break;
            case ColourSync.VIDEO_NATURAL:
                configuration = new XTvAmbilightHttp.Configuration(XTvAmbilightHttp.VideoAlgorithm.NATURAL); break;
            case ColourSync.VIDEO_IMMERSIVE:
                configuration = new XTvAmbilightHttp.Configuration(XTvAmbilightHttp.VideoAlgorithm.IMMERSIVE); break;
            case ColourSync.VIDEO_VIVID:
                configuration = new XTvAmbilightHttp.Configuration(XTvAmbilightHttp.VideoAlgorithm.VIVID); break;
            case ColourSync.VIDEO_GAME:
                configuration = new XTvAmbilightHttp.Configuration(XTvAmbilightHttp.VideoAlgorithm.GAME); break;
            case ColourSync.VIDEO_COMFORT:
                configuration = new XTvAmbilightHttp.Configuration(XTvAmbilightHttp.VideoAlgorithm.COMFORT); break;
            case ColourSync.VIDEO_RELAX:
                configuration = new XTvAmbilightHttp.Configuration(XTvAmbilightHttp.VideoAlgorithm.RELAX); break;

            case ColourSync.AUDIO_ENERGY_ADAPTIVE_BRIGHTNESS: configuration =
                new XTvAmbilightHttp.Configuration(XTvAmbilightHttp.AudioAlgorithm.ENERGY_ADAPTIVE_BRIGHTNESS); break;
            case ColourSync.AUDIO_ENERGY_ADAPTIVE_COLORS: configuration =
                new XTvAmbilightHttp.Configuration(XTvAmbilightHttp.AudioAlgorithm.ENERGY_ADAPTIVE_COLORS); break;
            case ColourSync.AUDIO_VU_METER:
                configuration = new XTvAmbilightHttp.Configuration(XTvAmbilightHttp.AudioAlgorithm.VU_METER); break;
            case ColourSync.AUDIO_SPECTRUM_ANALYSER: configuration =
                new XTvAmbilightHttp.Configuration(XTvAmbilightHttp.AudioAlgorithm.SPECTRUM_ANALYSER); break;
            case ColourSync.AUDIO_KNIGHT_RIDER_ALTERNATING: configuration =
                new XTvAmbilightHttp.Configuration(XTvAmbilightHttp.AudioAlgorithm.KNIGHT_RIDER_ALTERNATING); break;
            case ColourSync.AUDIO_RANDOM_PIXEL_FLASH: configuration =
                new XTvAmbilightHttp.Configuration(XTvAmbilightHttp.AudioAlgorithm.RANDOM_PIXEL_FLASH); break;
            case ColourSync.AUDIO_RANDOM:
                configuration = new XTvAmbilightHttp.Configuration(XTvAmbilightHttp.AudioAlgorithm.MODE_RANDOM); break;

            case ColourSync.COLOUR_HOT_LAVA:
                configuration = new XTvAmbilightHttp.Configuration(XTvAmbilightHttp.ColourPreset.HOT_LAVA); break;
            case ColourSync.COLOUR_DEEP_WATER:
                configuration = new XTvAmbilightHttp.Configuration(XTvAmbilightHttp.ColourPreset.DEEP_WATER); break;
            case ColourSync.COLOUR_FRESH_NATURE:
                configuration = new XTvAmbilightHttp.Configuration(XTvAmbilightHttp.ColourPreset.FRESH_NATURE); break;
            case ColourSync.COLOUR_ISF:
                configuration = new XTvAmbilightHttp.Configuration(XTvAmbilightHttp.ColourPreset.ISF); break;
            case ColourSync.COLOUR_PTA_LOUNGE:
                configuration = new XTvAmbilightHttp.Configuration(XTvAmbilightHttp.ColourPreset.PTA_LOUNGE); break;
        }

        setConfiguration(configuration);
        if (colourSyncCallback != null) colourSyncCallback.changed();
    }

    public int range(int value, int frommin, int frommax, int tomin, int tomax) {
        return range(value - frommin, frommax, tomax) + tomin;
    }
    public int range(int value, int frommax, int tomax) {
        return (value * tomax) / frommax;
    }

    public CompletableFuture<Integer> getBrightness() {
        if (!television.xtvhttp.hasCredentials()) return CompletableFuture.completedFuture(0);
        return settings.getBrightness().exceptionally(error -> null)
            .thenCompose(brightness -> brightness != null
                ? CompletableFuture.completedFuture(brightness)
                : getConfiguration().thenApply(configuration -> Math.min(100, range(lastColour.brightness, 120, 100))));
    }

    public void setBrightness(int brightness) {
        Log.i(TAG, "Setting Ambilight brightness " + brightness);
        write(() -> settings.setBrightness(brightness).exceptionally(error -> false)
            .thenCompose(applied -> {
                if (applied) return CompletableFuture.completedFuture(null);
                XTvAmbilightHttp.Colour colour = new XTvAmbilightHttp.Colour(
                    lastColour.hue, lastColour.saturation, range(brightness, 100, 120));
                return applyConfiguration(new XTvAmbilightHttp.Configuration(colour, lastColourDelta, lastColourSpeed));
            }).thenCompose(result -> {
                if (brightness == 0) return CompletableFuture.completedFuture(null);
                return getPowerState().thenCompose(on -> on
                    ? CompletableFuture.completedFuture(null)
                    : sendPowerState(true));
            }));
    }

    public CompletableFuture<Double> getHue() {
        return getConfiguration().thenApply(configuration -> {
            return (double) range(lastColour.hue, 255, 360);
        });
    }

    public void setHue(double hue) {
        Log.i(TAG, "Setting Ambilight hue " + Double.toString(hue));
        lastColour = new XTvAmbilightHttp.Colour(range((int) hue, 360, 255), lastColour.saturation, lastColour.brightness);
        setConfiguration(lastColour, lastColourDelta, lastColourSpeed);

        if (hueCallback != null) hueCallback.changed();
    }

    public CompletableFuture<Double> getSaturation() {
        return getConfiguration().thenApply(configuration -> {
            return (double) range(lastColour.saturation, 255, 100);
        });
    }

    public void setSaturation(double saturation) {
        Log.i(TAG, "Setting Ambilight saturation " + Double.toString(saturation));
        lastColour = new XTvAmbilightHttp.Colour(lastColour.hue, range((int) saturation, 100, 255), lastColour.brightness);
        setConfiguration(lastColour, lastColourDelta, lastColourSpeed);

        if (saturationCallback != null) saturationCallback.changed();
    }

    public CompletableFuture<Integer> getVariation() {
        return getConfiguration().thenApply(configuration -> {
            return (lastColourDelta.hue + lastColourDelta.saturation + lastColourDelta.brightness) / 3;
        });
    }

    public void setVariation(int variation) {
        Log.i(TAG, "Setting Ambilight colour variation " + Integer.toString(variation));
        lastColourDelta = new XTvAmbilightHttp.Colour(variation, variation, variation);
        setConfiguration(lastColour, lastColourDelta, lastColourSpeed);

        if (variationCallback != null) variationCallback.changed();
    }

    public CompletableFuture<Integer> getVariationSpeed() {
        return getConfiguration().thenApply(configuration -> {
            return lastColourSpeed;
        });
    }

    public void setVariationSpeed(int variation) {
        Log.i(TAG, "Setting Ambilight colour variation speed " + Integer.toString(variation));
        lastColourSpeed = variation;
        setConfiguration(lastColour, lastColourDelta, lastColourSpeed);

        if (variationSpeedCallback != null) variationSpeedCallback.changed();
    }

    private void onSubscribe() {
        getConfiguration();
        television.service.pollThread.add(this);
    }

    private void onUnsubscribe() {
        if (powerStateCallback != null ||
            colourSyncCallback != null ||
            brightnessCallback != null ||
            hueCallback != null ||
            saturationCallback != null ||
            variationCallback != null ||
            variationSpeedCallback != null
        ) return;

        television.service.pollThread.remove(this);
    }

    public void poll() throws Exception {
        int lastColourSync = lastColourSyncState;
        int lastVariation = (lastColourDelta.hue + lastColourDelta.saturation + lastColourDelta.brightness) / 3;
        int lastVariationSpeed = lastColourSpeed;

        if (powerStateCallback != null) {
            boolean powerState = getPowerState().get();

            if (powerState != lastPowerState) {
                powerStateCallback.changed();
                lastPowerState = powerState;
            }
        }

        if (colourSyncCallback != null) {
            int colourSync = getColourSync().get();

            if (colourSync != lastColourSync) colourSyncCallback.changed();
        }

        if (brightnessCallback != null) {
            int brightness = getBrightness().get();

            if (brightness != lastBrightness) {
                brightnessCallback.changed();
                lastBrightness = brightness;
            }
        }

        if (hueCallback != null) {
            double hue = getHue().get();

            if (hue != lastHue) {
                hueCallback.changed();
                lastHue = hue;
            }
        }

        if (saturationCallback != null) {
            double saturation = getSaturation().get();

            if (saturation != lastSaturation) {
                saturationCallback.changed();
                lastSaturation = saturation;
            }
        }

        if (variationCallback != null) {
            int variation = getVariation().get();

            if (variation != lastVariation) variationCallback.changed();
        }

        if (variationSpeedCallback != null) {
            int variationSpeed = getVariationSpeed().get();

            if (variationSpeed != lastVariationSpeed) variationSpeedCallback.changed();
        }
    }
}
